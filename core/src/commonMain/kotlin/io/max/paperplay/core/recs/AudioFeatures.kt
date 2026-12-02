package io.max.paperplay.core.recs

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.max.paperplay.player.AudioAnalysis
import io.max.paperplay.player.BitPerfectStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * How each song sounds, measured from its file by the Rust engine (layout in `engine/src/features.rs`), kept in its own table so
 * the Flutter-shared schema stays as it is. A song is measured when its download completes, and cached songs are worked through
 * in the background, one at a time.
 */
class AudioFeatureStore(
    private val driver: SqlDriver,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    /** False while heavy work should wait (on the phone: not charging). */
    private val canRun: () -> Boolean = { true },
    /** Local path of a cached song's complete file, or null when it is not on this device. */
    private val pathOf: suspend (uniqueId: String) -> String? = { null },
    private val pauseCheckMs: Long = 60_000L,
    private val betweenSongsMs: Long = 500L,
    private val featureVersionOverride: Int? = null,
    private val analyzer: (String) -> FloatArray? = AudioAnalysis::analyze,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) {
    private val version = featureVersionOverride ?: AudioAnalysis.version
    private val lock = Mutex()
    private var backfill: Job? = null

    /** Layout version of vectors stored by this platform; 0 when analysis is not supported. */
    val featureVersion: Int get() = version

    /** Optional callback invoked off the main thread whenever a new feature vector is persisted. */
    @kotlin.concurrent.Volatile
    var onMeasured: ((uid: String, vector: FloatArray) -> Unit)? = null

    init {
        driver.execute(
            null,
            "CREATE TABLE IF NOT EXISTS audio_features (unique_id TEXT NOT NULL PRIMARY KEY, version INTEGER NOT NULL, v TEXT, measured_at INTEGER NOT NULL)",
            0,
        )
    }

    /** False on platforms that cannot measure (the desktop for now). */
    val supported: Boolean get() = version > 0

    fun count(): Long = driver.executeQuery(null, "SELECT COUNT(*) FROM audio_features WHERE v IS NOT NULL", { c ->
        QueryResult.Value(if (c.next().value) c.getLong(0) ?: 0L else 0L)
    }, 0).value

    /** Every measured vector by song id. */
    fun all(): Map<String, FloatArray> = driver.executeQuery(null, "SELECT unique_id, v FROM audio_features WHERE v IS NOT NULL", { c ->
        val out = HashMap<String, FloatArray>()
        while (c.next().value) {
            val id = c.getString(0) ?: continue
            decode(c.getString(1))?.let { out[id] = it }
        }
        QueryResult.Value(out)
    }, 0).value

    /** The newest layout version stored, or null when nothing is measured. */
    private fun newestStored(): Int? = driver.executeQuery(null, "SELECT MAX(version) FROM audio_features WHERE v IS NOT NULL", { c ->
        QueryResult.Value(if (c.next().value) c.getLong(0)?.toInt() else null)
    }, 0).value

    /**
     * Measured vectors matching the current [featureVersion]. Where this device cannot measure ([featureVersion] 0, the desktop), the
     * vectors of the newest stored version: sync may have brought vectors of two layouts, and they must not be mixed.
     */
    fun allForCurrentVersion(): Map<String, FloatArray> {
        val use = if (version > 0) version else newestStored() ?: return emptyMap()
        return driver.executeQuery(null, "SELECT unique_id, v FROM audio_features WHERE v IS NOT NULL AND version = ?", { c ->
            val out = HashMap<String, FloatArray>()
            while (c.next().value) {
                val id = c.getString(0) ?: continue
                decode(c.getString(1))?.let { out[id] = it }
            }
            QueryResult.Value(out)
        }, 1) { bindLong(0, use.toLong()) }.value
    }

    private fun measured(uid: String): Boolean = driver.executeQuery(null, "SELECT 1 FROM audio_features WHERE unique_id = ? AND version = ?", { c ->
        QueryResult.Value(c.next().value)
    }, 2) { bindString(0, uid); bindLong(1, version.toLong()) }.value

    // ---- Telegram sync ----

    /** Changes whenever a vector is stored or replaced; cheap, so an unchanged store is never read in full for sync. */
    fun syncStamp(): String = driver.executeQuery(null, "SELECT COUNT(*), MAX(measured_at), MAX(version) FROM audio_features WHERE v IS NOT NULL", { c ->
        QueryResult.Value(if (c.next().value) "${c.getLong(0)}|${c.getLong(1)}|${c.getLong(2)}" else "")
    }, 0).value

    /** Every stored vector of [forVersion] with when it was measured. */
    fun rows(forVersion: Int): List<FeatureRow> = driver.executeQuery(null, "SELECT unique_id, v, measured_at FROM audio_features WHERE v IS NOT NULL AND version = ?", { c ->
        val out = ArrayList<FeatureRow>()
        while (c.next().value) {
            val id = c.getString(0) ?: continue
            val v = decode(c.getString(1)) ?: continue
            out += FeatureRow(id, forVersion, v, c.getLong(2) ?: 0L)
        }
        QueryResult.Value(out)
    }, 1) { bindLong(0, forVersion.toLong()) }.value

    /** (version, measured at) of every stored vector; a song stamped "could not measure" has none. */
    private fun stored(): Map<String, Pair<Int, Long>> = driver.executeQuery(null, "SELECT unique_id, version, measured_at FROM audio_features WHERE v IS NOT NULL", { c ->
        val out = HashMap<String, Pair<Int, Long>>()
        while (c.next().value) out[c.getString(0) ?: continue] = (c.getLong(1) ?: 0L).toInt() to (c.getLong(2) ?: 0L)
        QueryResult.Value(out)
    }, 0).value

    /**
     * Stores the vectors of another device that [featureUpdates] lets in, for songs in [have], and returns them. The caller runs it in
     * one library transaction.
     */
    fun takeSynced(remote: List<FeatureRow>, have: Set<String>): List<FeatureRow> {
        val due = featureUpdates(stored(), remote, have, version)
        for (r in due) {
            driver.execute(null, "INSERT OR REPLACE INTO audio_features (unique_id, version, v, measured_at) VALUES (?, ?, ?, ?)", 4) {
                bindString(0, r.uid); bindLong(1, r.version.toLong()); bindString(2, encode(r.vector)); bindLong(3, r.measuredAt)
            }
        }
        return due
    }

    /** Measures [uid] from the complete file at [path] unless it is already measured. A file that cannot be measured is stamped too. */
    fun onDownloaded(uid: String, path: String) {
        // Measuring decodes the whole song again; on battery it waits for the backfill, which runs while charging.
        if (!supported || !canRun()) return
        scope.launch(Dispatchers.Default) { measure(uid, path) }
    }

    private suspend fun measure(uid: String, path: String) = lock.withLock {
        if (!canRun() || measured(uid)) return@withLock
        val v = runCatching { analyzer(path) }.getOrNull()
        io.max.paperplay.player.PlayLog.log("recs", if (v == null) "measure $uid: no result" else "measure $uid: ${v[14].toInt()} bpm, key ${v[17].toInt()} ${if (v[18] > 0.5f) "major" else "minor"}, ${v[0].toInt()} dB")
        driver.execute(null, "INSERT OR REPLACE INTO audio_features (unique_id, version, v, measured_at) VALUES (?, ?, ?, ?)", 4) {
            bindString(0, uid); bindLong(1, version.toLong()); bindString(2, v?.let(::encode)); bindLong(3, clock())
        }
        if (v != null) onMeasured?.invoke(uid, v)
    }

    /** Works through cached songs not measured yet, pausing mid-run while background work should wait. Safe to call again. */
    fun startBackfill(cachedIds: () -> List<String>) {
        if (!supported || backfill?.isActive == true) return
        backfill = scope.launch(Dispatchers.Default) {
            for (uid in cachedIds()) {
                if (!isActive) break
                while (isActive && !canRun()) sleeper(pauseCheckMs)
                if (!isActive) break
                if (measured(uid)) continue
                val path = runCatching { pathOf(uid) }.getOrNull() ?: continue
                while (isActive && !canRun()) sleeper(pauseCheckMs)
                if (!isActive) break
                measure(uid, path)
                sleeper(betweenSongsMs)
            }
        }
    }

    companion object {
        fun encode(v: FloatArray): String = v.joinToString(",")
        fun decode(s: String?): FloatArray? = s?.split(',')?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()?.takeIf { it.isNotEmpty() }
    }
}

/** One measured vector: its song, layout version, values and when it was measured. */
class FeatureRow(val uid: String, val version: Int, val vector: FloatArray, val measuredAt: Long) {
    override fun equals(other: Any?) = other is FeatureRow && uid == other.uid && version == other.version && measuredAt == other.measuredAt &&
        vector.contentEquals(other.vector)
    override fun hashCode() = uid.hashCode() * 31 + measuredAt.hashCode()
    override fun toString() = "FeatureRow($uid, v$version, ${vector.size} values, at $measuredAt)"
}

/**
 * The vectors of [remote] to store here ([local]: version and measuring time of the vectors stored). Only songs this device has
 * ([have]). A device that measures ([myVersion] above 0) takes only its own layout, and a vector of another layout stored here counts
 * as none. A device that cannot measure (0) takes any layout, a newer layout over an older one. A measured vector wins over none, and
 * between two of the same layout the later measurement wins; a tie keeps what is here.
 */
fun featureUpdates(local: Map<String, Pair<Int, Long>>, remote: List<FeatureRow>, have: Set<String>, myVersion: Int): List<FeatureRow> =
    remote.groupBy { it.uid }.mapNotNull { (_, rs) -> rs.maxWithOrNull(compareBy({ it.version }, { it.measuredAt })) }.filter { r ->
        if (r.uid !in have || r.vector.isEmpty() || r.version <= 0) return@filter false
        if (myVersion > 0 && r.version != myVersion) return@filter false
        val l = local[r.uid] ?: return@filter true
        when {
            myVersion > 0 && l.first != myVersion -> true
            r.version != l.first -> r.version > l.first
            else -> r.measuredAt > l.second
        }
    }

/**
 * Pure gating decision for [AudioFeatureStore] backfill: requires [canRunHeavy] (charging on phone)
 * AND pauses whenever bit-perfect or USB exclusive playback is active so DSP/decoder work never competes with USB audio.
 */
fun shouldRunAudioFeatureBackfill(
    canRunHeavy: Boolean,
    bitPerfectStatus: BitPerfectStatus,
    usbExclusivePlaying: Boolean,
): Boolean {
    if (!canRunHeavy) return false
    if (usbExclusivePlaying) return false
    if (bitPerfectStatus is BitPerfectStatus.Active || bitPerfectStatus is BitPerfectStatus.DirectWithEq) return false
    return true
}
