package io.max.paperplay.core.recs

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.max.paperplay.core.db.LibraryDatabase
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.Properties
import java.util.TimeZone
import kotlin.math.roundToInt

/** Aggregate hold-out evaluation output for a read-only `library.sqlite` copy. */
data class HoldoutCliReport(
    val dbPath: String,
    val songCount: Int,
    val vectorCount: Int,
    val eventCount: Int,
    val holdout: MixHoldoutResult,
    val fullBuildPath: String,
    val silhouetteByK: Map<Int, Double>,
)

/**
 * Runs [MixHoldoutEvaluator.evaluateHoldout] on a read-only copy of `library.sqlite`
 * (`play_events` + `audio_features` + `songs` + `playlists`) without ever writing to the database.
 */
object MixHoldoutCli {
    fun evaluateSqliteReadOnly(dbPath: String): HoldoutCliReport {
        val file = File(dbPath)
        require(file.exists() && file.isFile) { "Database file not found: $dbPath" }
        val props = Properties().apply {
            setProperty("open_mode", "1") // SQLITE_OPEN_READONLY
        }
        val driver: SqlDriver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", props)
        return try {
            val db = LibraryDatabase(driver)
            val songs = db.songsQueries.allSongs().executeAsList()
            val vectors = if (hasTable(driver, "audio_features")) readAudioFeatures(driver) else emptyMap()
            val events = if (hasTable(driver, "play_events")) readPlayEvents(driver) else emptyList()
            val lists = buildList {
                val favs = songs.filter { it.favorite }.mapTo(HashSet()) { it.unique_id }
                if (favs.isNotEmpty()) add(TasteList("Favorites", favs))
                if (hasTable(driver, "playlists") && hasTable(driver, "playlist_songs")) {
                    for (p in db.playlistsQueries.livePlaylists().executeAsList()) {
                        val ids = db.playlistsQueries.playlistSongs(p.id).executeAsList().mapTo(HashSet()) { it.unique_id }
                        if (ids.isNotEmpty()) add(TasteList(p.name, ids))
                    }
                }
            }
            val nowMs = events.maxOfOrNull { it.at } ?: System.currentTimeMillis()
            val now = momentOf(nowMs)
            val holdout = runBlocking { MixHoldoutEvaluator.evaluateHoldout(songs, vectors, events, lists, now) }
            val fullRes = runBlocking { RecMixes.buildWithReport(songs, vectors, events, lists, now) }
            HoldoutCliReport(
                dbPath = file.absolutePath,
                songCount = songs.size,
                vectorCount = vectors.size,
                eventCount = events.size,
                holdout = holdout,
                fullBuildPath = fullRes.path,
                silhouetteByK = fullRes.report.silhouetteByK,
            )
        } finally {
            driver.close()
        }
    }

    fun formatReport(r: HoldoutCliReport): String = buildString {
        appendLine("=== PaperPlay Daily Mixes Offline Hold-Out (80/20 chronological split) ===")
        appendLine("Database : ${r.dbPath} (read-only)")
        appendLine("Library  : ${r.songCount} songs, ${r.vectorCount} audio vectors, ${r.eventCount} play events")
        appendLine("Split    : train=${r.holdout.trainEvents} events, test=${r.holdout.testEvents} events (${r.holdout.heardThroughInTestCount} distinct songs heard through in test)")
        appendLine("Build    : path=${r.fullBuildPath}, silByK=${r.silhouetteByK.entries.sortedBy { it.key }.joinToString(",") { (k, v) -> "$k:${fmtPct(v * 100.0).removeSuffix("%")}" }}")
        appendLine()
        appendLine(String.format(Locale.US, "%-18s | %s", "Strategy", "Test Hit Rate"))
        appendLine("-------------------+--------------")
        appendLine(String.format(Locale.US, "%-18s | %s", "New Daily Mixes", fmtPct(r.holdout.newHitRate * 100.0)))
        appendLine(String.format(Locale.US, "%-18s | %s", "Old (Legacy)", fmtPct(r.holdout.legacyHitRate * 100.0)))
        appendLine(String.format(Locale.US, "%-18s | %s", "Random Baseline", fmtPct(r.holdout.randomHitRate * 100.0)))
        if (r.holdout.perMixNewHitRates.isNotEmpty()) {
            appendLine()
            appendLine("Per-mix New hit rates:")
            for ((id, rate) in r.holdout.perMixNewHitRates) {
                appendLine(String.format(Locale.US, "  %-14s : %s", id, fmtPct(rate * 100.0)))
            }
        }
    }

    private fun fmtPct(pct: Double): String = "${(pct * 100.0).roundToInt() / 100.0}%"

    private fun hasTable(driver: SqlDriver, table: String): Boolean = driver.executeQuery(
        null,
        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
        { c -> QueryResult.Value(c.next().value) },
        1,
    ) { bindString(0, table) }.value

    private fun readAudioFeatures(driver: SqlDriver): Map<String, FloatArray> = driver.executeQuery(
        null,
        "SELECT unique_id, v FROM audio_features WHERE v IS NOT NULL",
        { c ->
            val out = HashMap<String, FloatArray>()
            while (c.next().value) {
                val id = c.getString(0) ?: continue
                AudioFeatureStore.decode(c.getString(1))?.let { out[id] = it }
            }
            QueryResult.Value(out)
        },
        0,
    ).value

    private fun readPlayEvents(driver: SqlDriver): List<PlayEvent> = driver.executeQuery(
        null,
        "SELECT uid, at, hour, heard_ms, dur_ms, prev_uid FROM play_events ORDER BY at, id",
        { c ->
            val out = ArrayList<PlayEvent>()
            while (c.next().value) {
                out += PlayEvent(c.getString(0)!!, c.getLong(1)!!, c.getLong(2)!!.toInt(), c.getLong(3)!!, c.getLong(4)!!, c.getString(5))
            }
            QueryResult.Value(out)
        },
        0,
    ).value

    private fun momentOf(epochMs: Long): Moment {
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply { timeInMillis = epochMs }
        return Moment(
            epochMs = epochMs,
            year = cal.get(Calendar.YEAR),
            month = cal.get(Calendar.MONTH) + 1,
            day = cal.get(Calendar.DAY_OF_MONTH),
            hour = cal.get(Calendar.HOUR_OF_DAY),
        )
    }
}

fun main(args: Array<String>) {
    val path = args.firstOrNull()?.takeIf { it.isNotBlank() }
    if (path == null) {
        System.err.println("Usage: ./gradlew :core:mixHoldout --args=\"/path/to/library-copy.sqlite\" --no-daemon")
        kotlin.system.exitProcess(2)
    }
    val report = MixHoldoutCli.evaluateSqliteReadOnly(path)
    println(MixHoldoutCli.formatReport(report))
}
