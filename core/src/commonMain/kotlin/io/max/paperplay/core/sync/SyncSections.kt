package io.max.paperplay.core.sync

import io.max.paperplay.core.app.LibraryRepository
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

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
