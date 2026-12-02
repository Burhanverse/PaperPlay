package io.max.paperplay.core.sync

import io.max.paperplay.core.app.LibraryRepository
import io.max.paperplay.core.recs.AudioFeatureStore
import io.max.paperplay.core.recs.FeatureRow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Insertion ordered by key, so a JSON object built from it has the same bytes whatever order the map was filled in. */
internal fun <V> Map<String, V>.sortedByKey(): Map<String, V> = entries.sortedBy { it.key }.associate { it.key to it.value }

// ---- listening time ---------------------------------------------------------------------------------------------------------------

/** Time listened to one song on one day, on the device [origin] (its `device_id`). */
data class ListenRow(val origin: String, val day: String, val key: String, val ms: Long, val plays: Long)

/** Wire form of the listening rows: `{"v":1,"o":{origin:{day:[[song,ms,plays],...]}}}`, sorted so the same rows give the same bytes. */
object ListenCodec {
    const val VERSION = 1

    fun encode(rows: List<ListenRow>): JsonObject = JsonObject(
        mapOf(
            "v" to JsonPrimitive(VERSION),
            "o" to JsonObject(
                rows.groupBy { it.origin }.sortedByKey().mapValues { (_, byOrigin) ->
                    JsonObject(
                        byOrigin.groupBy { it.day }.sortedByKey().mapValues { (_, byDay) ->
                            JsonArray(byDay.sortedBy { it.key }.map { JsonArray(listOf(JsonPrimitive(it.key), JsonPrimitive(it.ms), JsonPrimitive(it.plays))) })
                        },
                    )
                },
            ),
        ),
    )

    /** Throws IllegalArgumentException on a damaged file. A newer layout is read as nothing. */
    fun decode(o: JsonObject): List<ListenRow> {
        val v = (o["v"] as? JsonPrimitive)?.intOrNull ?: throw IllegalArgumentException("no version")
        if (v > VERSION) return emptyList()
        val origins = o["o"] as? JsonObject ?: throw IllegalArgumentException("no rows")
        val out = ArrayList<ListenRow>()
        for ((origin, days) in origins) {
            for ((day, rows) in days as? JsonObject ?: throw IllegalArgumentException("bad origin")) {
                for (r in rows as? JsonArray ?: throw IllegalArgumentException("bad day")) {
                    val a = r as? JsonArray ?: throw IllegalArgumentException("bad row")
                    fun p(i: Int) = a.getOrNull(i) as? JsonPrimitive ?: throw IllegalArgumentException("bad row")
                    out += ListenRow(
                        origin, day, p(0).contentOrNull ?: throw IllegalArgumentException("bad row"),
                        p(1).longOrNull ?: throw IllegalArgumentException("bad row"), p(2).longOrNull ?: throw IllegalArgumentException("bad row"),
                    )
                }
            }
        }
        return out
    }
}

/**
 * The rows of [remote] that add something here, LAN sync's rule: rows are kept apart by the device they were heard on, so adding them up
 * never counts a listen twice, and per device, day and song the larger time and the larger play count win. This device's own rows
 * ([self]) and rows from before devices had ids ("self") are never taken.
 */
fun listenUpdates(local: Map<Triple<String, String, String>, Pair<Long, Long>>, remote: List<ListenRow>, self: String): List<ListenRow> =
    remote.filter { r ->
        if (r.origin == self || r.origin == "self" || r.origin.isEmpty()) return@filter false
        val l = local[Triple(r.origin, r.day, r.key)] ?: return@filter r.ms > 0 || r.plays > 0
        r.ms > l.first || r.plays > l.second
    }

/**
 * Listening time (Stats, Wrapped, the listening part of recommendations) in its own file: it grows by a few rows a day for years, so it
 * never makes the library file large. Every device's rows travel, also the ones it got from a third device (as on LAN), so a device that
 * joins later gets the whole history even when the device that heard it is gone.
 */
class ListenSection(private val library: LibraryRepository, private val self: () -> String?) : SyncSection {
    override val kind = "listens"

    private val misc get() = library.repo.db.miscQueries

    override fun stamp(): String = misc.listenStamp().executeAsOne().let { "${it.n}|${it.ms.toLong()}|${it.plays.toLong()}" }

    private fun rows(): List<ListenRow> = misc.listenRows(null).executeAsList()
        .filter { it.origin != "self" && it.origin.isNotEmpty() }.map { ListenRow(it.origin, it.day, it.track_key, it.ms, it.plays) }

    override fun build(): JsonObject? = rows().takeIf { it.isNotEmpty() }?.let(ListenCodec::encode)

    override fun apply(data: JsonObject): Int {
        val me = self() ?: return 0
        val remote = ListenCodec.decode(data)
        if (remote.isEmpty()) return 0
        val local = rows().associate { Triple(it.origin, it.day, it.key) to (it.ms to it.plays) }
        val due = listenUpdates(local, remote, me)
        if (due.isNotEmpty()) library.batch(soft = false) { library.repo.mergeListen(due.map { listOf<Any>(it.origin, it.day, it.key, it.ms, it.plays) }, me) }
        return due.size
    }
}

// ---- sound data -------------------------------------------------------------------------------------------------------------------

/**
 * Wire form of measured vectors: `{"v":1,"fv":<layout version>,"rows":[[song,measuredAt,base64 of float32 little endian],...]}`, sorted
 * by song. Raw floats are exact and a third of the text form's size.
 */
object SoundCodec {
    const val VERSION = 1

    @OptIn(ExperimentalEncodingApi::class)
    fun encode(featureVersion: Int, rows: List<FeatureRow>): JsonObject = JsonObject(
        mapOf(
            "v" to JsonPrimitive(VERSION),
            "fv" to JsonPrimitive(featureVersion),
            "rows" to JsonArray(rows.sortedBy { it.uid }.map { JsonArray(listOf(JsonPrimitive(it.uid), JsonPrimitive(it.measuredAt), JsonPrimitive(Base64.encode(pack(it.vector))))) }),
        ),
    )

    /** Throws IllegalArgumentException on a damaged file. A newer wrapper layout is read as nothing. */
    @OptIn(ExperimentalEncodingApi::class)
    fun decode(o: JsonObject): List<FeatureRow> {
        val v = (o["v"] as? JsonPrimitive)?.intOrNull ?: throw IllegalArgumentException("no version")
        if (v > VERSION) return emptyList()
        val fv = (o["fv"] as? JsonPrimitive)?.intOrNull ?: throw IllegalArgumentException("no feature version")
        return (o["rows"] as? JsonArray ?: throw IllegalArgumentException("no rows")).map { e ->
            val a = e as? JsonArray ?: throw IllegalArgumentException("bad row")
            fun p(i: Int) = a.getOrNull(i) as? JsonPrimitive ?: throw IllegalArgumentException("bad row")
            val bytes = Base64.decode(p(2).contentOrNull ?: throw IllegalArgumentException("bad row"))
            if (bytes.size % 4 != 0) throw IllegalArgumentException("bad vector")
            FeatureRow(p(0).contentOrNull ?: throw IllegalArgumentException("bad row"), fv, unpack(bytes), p(1).longOrNull ?: throw IllegalArgumentException("bad row"))
        }
    }

    private fun pack(v: FloatArray): ByteArray = ByteArray(v.size * 4).also { b ->
        for ((i, f) in v.withIndex()) { val bits = f.toRawBits(); for (k in 0 until 4) b[i * 4 + k] = (bits ushr (8 * k)).toByte() }
    }

    private fun unpack(b: ByteArray): FloatArray = FloatArray(b.size / 4) { i ->
        var bits = 0
        for (k in 0 until 4) bits = bits or ((b[i * 4 + k].toInt() and 0xff) shl (8 * k))
        Float.fromBits(bits)
    }
}

/**
 * How songs sound ([AudioFeatureStore]: Smart Shuffle, mixes, "keep playing"), measured on the phone, so the desktop, which cannot measure,
 * gets them. Megabytes for a large library, so it has its own file that goes up at most every 6 hours (Sync now does not wait), only
 * when a vector was added, and over 1 MB on Wi-Fi only. Only a device that measures publishes; vectors of another layout version are
 * never applied on a device that measures ([featureUpdates]).
 */
class SoundSection(
    private val store: AudioFeatureStore,
    private val library: LibraryRepository,
    /** Unique ids of the library's songs. */
    private val songIds: () -> Set<String>,
    /** Vectors arrived: the recommendation index is built again. */
    private val onTaken: () -> Unit = {},
) : SyncSection {
    override val kind = "sound"
    override val minIntervalMs = 6 * 60 * 60_000L

    override fun stamp(): String = store.syncStamp()

    override fun build(): JsonObject? {
        if (!store.supported) return null
        return store.rows(store.featureVersion).takeIf { it.isNotEmpty() }?.let { SoundCodec.encode(store.featureVersion, it) }
    }

    override fun apply(data: JsonObject): Int {
        val remote = SoundCodec.decode(data)
        if (remote.isEmpty()) return 0
        val taken = library.batch(soft = false) { store.takeSynced(remote, songIds()) }
        if (taken.isNotEmpty()) onTaken()
        return taken.size
    }
}
