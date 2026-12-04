package io.max.paperplay.core.sync

import io.max.paperplay.core.account.IndexFile
import io.max.paperplay.core.account.IndexStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** A cover the person chose by hand: the song, when it was chosen, where it came from (may be empty) and the image. */
class CoverRow(val uid: String, val at: Long, val url: String, val bytes: ByteArray)

/**
 * Hand-chosen album covers, in their own file. Automatic covers are not sent: every device finds them again from the file or the web.
 * A cover is taken only for a song this device has, and only when it was chosen later than the one here, so applying twice changes
 * nothing more. A large file waits for Wi-Fi like the other kinds.
 */
class CoversSection(
    private val stamp: () -> String,
    private val rows: () -> List<CoverRow>,
    /** When the cover of this song was chosen here (0 for none); null when the song is not in this library. */
    private val localAt: (String) -> Long?,
    private val save: (uid: String, at: Long, bytes: ByteArray, url: String?) -> Unit,
) : SyncSection {
    override val kind = "covers"
    override val heavy = true
    /** Megabytes: not more often than every six hours (Sync now does not wait). */
    override val minIntervalMs = 6 * 3600_000L

    override fun stamp(): String = stamp.invoke()

    @OptIn(ExperimentalEncodingApi::class)
    override fun build(): JsonObject? {
        val list = rows().filter { it.bytes.isNotEmpty() && it.bytes.size <= MAX_BYTES }.sortedBy { it.uid }
        if (list.isEmpty()) return null
        return JsonObject(
            mapOf(
                "v" to JsonPrimitive(VERSION),
                "rows" to JsonArray(list.map { JsonArray(listOf(JsonPrimitive(it.uid), JsonPrimitive(it.at), JsonPrimitive(it.url), JsonPrimitive(Base64.encode(it.bytes)))) }),
            ),
        )
    }

    @OptIn(ExperimentalEncodingApi::class)
    override fun apply(data: JsonObject): Int {
        val v = (data["v"] as? JsonPrimitive)?.intOrNull ?: throw IllegalArgumentException("no version")
        if (v > VERSION) return 0
        var changed = 0
        for (e in data["rows"] as? JsonArray ?: throw IllegalArgumentException("no rows")) {
            val a = e as? JsonArray ?: throw IllegalArgumentException("bad row")
            fun p(i: Int) = (a.getOrNull(i) as? JsonPrimitive)?.contentOrNull ?: throw IllegalArgumentException("bad row")
            val uid = p(0)
            val at = p(1).toLongOrNull() ?: throw IllegalArgumentException("bad row")
            val bytes = Base64.decode(p(3))
            if (at <= 0 || bytes.isEmpty() || bytes.size > MAX_BYTES) continue
            val mine = localAt(uid) ?: continue
            if (at > mine) { save(uid, at, bytes, p(2).ifEmpty { null }); changed++ }
        }
        return changed
    }

    companion object {
        const val VERSION = 1
        const val MAX_BYTES = 4_000_000
    }
}

/** The chats of the index as JSON (the form [IndexFile.mergeChats] reads), shared with the local network sync. */
internal fun indexChatsJson(store: IndexStore): JsonArray = buildJsonArray {
    for (c in store.chats()) add(buildJsonObject {
        put("id", c.id); put("title", c.title); put("username", c.username); put("link", c.publicLink ?: ""); put("channel", c.isChannel)
        put("newest", c.newestMessageId); put("refreshed", c.lastRefreshAt); put("complete", c.complete); put("count", c.postCount)
    })
}

/**
 * Which chats the person indexes (and which they removed from the index), so a second device reads the same chats. Only the list
 * travels: the posts of each chat are read again on every device, which is far less than sending them. A chat removed on either device
 * is removed on both (the later mark wins), and a chat's reading progress is not taken, so a new chat is read from the start here.
 */
class IndexChatsSection(
    private val index: () -> IndexStore?,
    /** Chats arrived or were removed: the index is shown again. */
    private val onChanged: () -> Unit = {},
) : SyncSection {
    override val kind = "chats"
    override val minIntervalMs = 3600_000L

    override fun stamp(): String? {
        val s = index() ?: return null
        // Which chats exist, not how they are described: each device learns titles and links from Telegram itself.
        val chats = s.chats().map { it.id }.sorted().joinToString(",")
        val removed = s.removedRows().sortedBy { it.first }.joinToString(",") { "${it.first}:${it.second}:${it.third}" }
        return "$chats|$removed"
    }

    override fun build(): JsonObject? {
        val s = index() ?: return null
        val removed = s.removedRows()
        // Only what names a chat: how far it is read changes all the time and is each device's own business.
        val chats = JsonArray(indexChatsJson(s).map { c ->
            val o = c as JsonObject
            JsonObject(o.filterKeys { it in setOf("id", "title", "username", "link", "channel") })
        })
        if (chats.isEmpty() && removed.isEmpty()) return null
        return JsonObject(
            mapOf(
                "v" to JsonPrimitive(VERSION),
                "chats" to chats,
                "removed" to JsonArray(removed.sortedBy { it.first }.map { (id, gone, at) -> JsonArray(listOf(JsonPrimitive(id), JsonPrimitive(gone), JsonPrimitive(at))) }),
            ),
        )
    }

    override fun apply(data: JsonObject): Int {
        val v = (data["v"] as? JsonPrimitive)?.intOrNull ?: throw IllegalArgumentException("no version")
        if (v > VERSION) return 0
        val s = index() ?: return 0
        val removed = (data["removed"] as? JsonArray ?: throw IllegalArgumentException("no removed")).map { e ->
            val r = e as? JsonArray ?: throw IllegalArgumentException("bad mark")
            fun p(i: Int) = (r.getOrNull(i) as? JsonPrimitive)?.contentOrNull ?: throw IllegalArgumentException("bad mark")
            Triple(p(0).toLongOrNull() ?: throw IllegalArgumentException("bad mark"), p(1) == "true", p(2).toLongOrNull() ?: throw IllegalArgumentException("bad mark"))
        }
        val deleted = s.mergeRemoved(removed)
        // Only chats this device lacks are added; one it has keeps its own title, link and reading progress.
        val have = s.chats().map { it.id }.toSet()
        val chats = JsonArray((data["chats"] as? JsonArray ?: throw IllegalArgumentException("no chats")).filterNot { c ->
            ((c as? JsonObject)?.get("id") as? JsonPrimitive)?.longOrNull?.let { it in have || s.isGone(it) } == true
        })
        val (added, _) = IndexFile.mergeChats(chats, s, 0, own = true, progress = false)
        val changed = deleted + added
        if (changed > 0) onChanged()
        return changed
    }

    companion object {
        const val VERSION = 1
    }
}

/**
 * The songs the index has read, so a second device does not read every chat again. It travels through the sync channel like the other
 * kinds (the bot when sync uses the bot), in the same file form as an index file ([IndexFile]). A big index is split over [BUCKETS] files
 * by chat (kinds "indexa" to "indexh"), because one file is held in memory while it is built. A part too big for that is left out
 * without being built, and each device reads those chats itself.
 */
class IndexPostsSection(
    private val bucket: Int,
    private val index: () -> IndexStore?,
    private val now: () -> Long,
    /** Songs arrived: the index is shown again. */
    private val onChanged: () -> Unit = {},
    private val log: (String) -> Unit = {},
) : SyncSection {
    override val kind = "index" + ('a' + bucket)
    override val heavy = true
    /** Megabytes: twice a day at most (Sync now does not wait), and the file waits for Wi-Fi like the other large kinds. */
    override val minIntervalMs = 12 * 3600_000L

    private fun mine(): List<io.max.paperplay.core.account.IndexedChat> =
        index()?.chats()?.filter { Math.floorMod(it.id, BUCKETS.toLong()).toInt() == bucket && it.postCount > 0 }.orEmpty()

    override fun stamp(): String? = mine().takeIf { it.isNotEmpty() }?.sortedBy { it.id }?.joinToString(";") { "${it.id}:${it.postCount}:${it.complete}" }

    override fun build(): JsonObject? {
        val s = index() ?: return null
        val chats = mine()
        if (chats.isEmpty()) return null
        // An estimate from the counts, so a part that is too big is never built just to be found too big.
        if (chats.sumOf { it.postCount.toLong() } * CHARS_PER_POST > MAX_CHARS) {
            log("Telegram sync: part ${bucket + 1} of the index is too big to send; each device reads those chats itself")
            return null
        }
        val text = StringBuilder()
        IndexFile.write(s, LimitedAppendable(text, MAX_CHARS), chats.map { it.id }.toSet(), forSharing = false, now = now())
        if (text.length > MAX_CHARS) return null
        return JsonObject(mapOf("v" to JsonPrimitive(VERSION), "index" to JsonPrimitive(text.toString())))
    }

    override fun apply(data: JsonObject): Int {
        val v = (data["v"] as? JsonPrimitive)?.intOrNull ?: throw IllegalArgumentException("no version")
        if (v > VERSION) return 0
        val s = index() ?: return 0
        val text = (data["index"] as? JsonPrimitive)?.contentOrNull ?: throw IllegalArgumentException("no index")
        // Nothing is deleted and what this device read further wins, so applying the same file twice adds nothing.
        val r = IndexFile.read(text, s, now(), own = false)
        val changed = r.chats + r.posts
        if (changed > 0) onChanged()
        return changed
    }

    private class LimitedAppendable(private val out: StringBuilder, private val max: Int) : Appendable {
        private fun room() = out.length <= max
        override fun append(csq: CharSequence?): Appendable { if (room()) out.append(csq); return this }
        override fun append(csq: CharSequence?, start: Int, end: Int): Appendable { if (room()) out.append(csq, start, end); return this }
        override fun append(c: Char): Appendable { if (room()) out.append(c); return this }
    }

    companion object {
        const val VERSION = 1
        const val BUCKETS = 8
        const val MAX_CHARS = 12_000_000
        private const val CHARS_PER_POST = 170
    }
}
