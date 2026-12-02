package io.max.paperplay.core.sync

import io.max.paperplay.core.app.Settings
import io.max.paperplay.core.backup.Fs
import io.max.paperplay.core.app.MESSAGE_ID_STEP
import io.max.paperplay.core.telegram.TdClient
import io.max.paperplay.core.telegram.TdError
import io.max.paperplay.core.telegram.documentContent
import io.max.paperplay.core.telegram.request
import io.max.paperplay.core.telegram.sendAndWait
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.filter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A message as the probe sees it: its id, and the sync document it holds, if any. */
internal data class ProbedMessage(val id: Long, val doc: SyncDoc?)

/**
 * Finds the sync documents of a channel without listing it (bots cannot): the ids known from last time, then the ids above [high]
 * in windows until one window holds no message at all. Returns the documents and the new highest id.
 */
internal suspend fun probeSyncDocs(
    known: List<Long>, high: Long, window: Int = 50, fetch: suspend (List<Long>) -> List<ProbedMessage>,
): Pair<List<SyncDoc>, Long> {
    val docs = LinkedHashMap<Long, SyncDoc>()
    var top = high
    if (known.isNotEmpty()) for (m in fetch(known)) { m.doc?.let { docs[m.id] = it }; top = maxOf(top, m.id) }
    var from = top
    while (true) {
        val ids = (1..window).map { from + it * MESSAGE_ID_STEP }
        val found = fetch(ids)
        if (found.isEmpty()) break
        for (m in found) { m.doc?.let { docs[m.id] = it }; top = maxOf(top, m.id) }
        from = ids.last()
    }
    return docs.values.sortedByDescending { it.messageId } to top
}

/**
 * The sync channel through the main bot, for owners who do not log in their own account. The owner makes a private channel and adds
 * the bot as an admin that may post, edit and delete. Bots cannot list a chat or hear of their own posts, so:
 * - each device keeps ONE message per file part and replaces its content in place (editMessageMedia), so the channel's ids stay put;
 * - files are found by asking for known ids and the ids above the highest one seen ([probeSyncDocs]); on first use the bot posts a
 *   short note to learn the newest id, deletes it, and reads the 1,000 ids below it;
 * - new files are noticed every [tickMs] while [active] (app in front, or charging on Wi-Fi), on start, on return and on Sync now.
 */
class BotSyncTransport(
    private val client: () -> TdClient?,
    private val chatId: () -> Long?,
    private val tmpDir: String,
    private val settings: Settings,
    private val active: () -> Boolean = { true },
    private val tickMs: Long = 15 * 60_000L,
) : SyncTransport {
    private fun c() = client() ?: throw SyncUnavailable(SyncUnavailable.Reason.NotLoggedIn, "The bot is not connected yet.")
    private fun chat() = chatId() ?: throw SyncUnavailable(SyncUnavailable.Reason.NoChannel, "Set the sync channel first.")
    private var last: List<SyncDoc> = emptyList()
    private var opened: Long? = null

    /** TDLib knows a channel only once it is loaded; a bot that never got an update from it is told "chat not found" until then. */
    private suspend fun open(c: TdClient, chat: Long) {
        if (opened == chat) return
        runCatching { openChannel(c, chat) }.onSuccess { opened = chat }
    }

    override val arrivals: Flow<Unit> = flow { while (true) { delay(tickMs); if (active()) emit(Unit) } }

    override suspend fun list(): List<SyncDoc> {
        val c = c()
        val chat = chat()
        var high = settings.get(TgSyncKeys.BOT_HIGH)?.toLongOrNull() ?: 0L
        val known = settings.get(TgSyncKeys.BOT_KNOWN).orEmpty().split(',').mapNotNull { it.toLongOrNull() }
        open(c, chat)
        val fetch: suspend (List<Long>) -> List<ProbedMessage> = { ids -> fetch(c, chat, ids) }
        val docs = if (high == 0L) {
            // First use here: learn the newest id by posting a note, then read the ids below it.
            val note = c.sendAndWait(2.minutes) {
                call(c, request("sendMessage") {
                    put("chat_id", chat)
                    put("options", buildJsonObject { put("@type", "messageSendOptions"); put("disable_notification", true) })
                    put("input_message_content", buildJsonObject {
                        put("@type", "inputMessageText")
                        put("text", buildJsonObject { put("@type", "formattedText"); put("text", "PaperPlay sync check") })
                    })
                })
            }
            val top = (note["id"] as? JsonPrimitive)?.longOrNull ?: throw TdError(0, "Telegram did not confirm the post")
            runCatching { call(c, request("deleteMessages") { put("chat_id", chat); put("revoke", true); put("message_ids", buildJsonArray { add(JsonPrimitive(top)) }) }) }
            val below = (1L..1000L).map { top - it * MESSAGE_ID_STEP }.filter { it > 0 }
            val found = below.chunked(100).flatMap { fetch(it) }
            high = top
            found.mapNotNull { it.doc }.sortedByDescending { it.messageId }
        } else {
            val (d, top) = probeSyncDocs(known, high, fetch = fetch)
            high = top
            d
        }
        settings.put(TgSyncKeys.BOT_HIGH, high.toString())
        settings.put(TgSyncKeys.BOT_KNOWN, docs.joinToString(",") { it.messageId.toString() })
        last = docs
        return docs
    }

    override suspend fun read(doc: SyncDoc): ByteArray = TdSyncTransport(client, chatId, tmpDir).read(doc)

    override suspend fun send(fileName: String, bytes: ByteArray): Long {
        val c = c()
        val chat = chat()
        open(c, chat)
        val mine = TelegramSync.parseName(SyncDoc(0, fileName, 0))
        // This device's message for the same part is reused: its content is replaced, so no id is freed and the probe never meets a gap.
        val reuse = mine?.let { m ->
            last.firstOrNull { d -> TelegramSync.parseName(d)?.let { it.kind == m.kind && it.device == m.device && it.part == m.part && it.parts == m.parts } == true }
        }
        val dir = "$tmpDir/tgsync_${io.max.paperplay.core.library.newUuid()}"
        Fs.mkdirs(dir)
        val path = "$dir/$fileName"
        try {
            Fs.write(path, bytes)
            val content = documentContent(buildJsonObject { put("@type", "inputFileLocal"); put("path", path) }, c.newApi())
            // Returns once the edit is done on the server; a failed edit leaves the old file in place.
            val edited = reuse != null && try {
                call(c, request("editMessageMedia") { put("chat_id", chat); put("message_id", reuse.messageId); put("input_message_content", content) }, 10.minutes)
                true
            } catch (e: TdError) {
                io.max.paperplay.player.PlayLog.log("sync", "bot could not replace message ${reuse.messageId}: ${e.message}; posting anew")
                false
            }
            val id = if (edited) {
                reuse!!.messageId
            } else {
                // A file TDLib failed to send once is refused again from the same path ("InputFile is not specified" on every
                // later send, owner's PC and phone 2 Dec), so a new post goes up from a fresh copy.
                val freshPath = if (reuse != null) "$dir/new/$fileName".also { Fs.mkdirs("$dir/new"); Fs.write(it, bytes) } else path
                val freshContent = if (reuse != null) documentContent(buildJsonObject { put("@type", "inputFileLocal"); put("path", freshPath) }, c.newApi()) else content
                val sent = c.sendAndWait(10.minutes) {
                    call(c, request("sendMessage") {
                        put("chat_id", chat)
                        put("options", buildJsonObject { put("@type", "messageSendOptions"); put("disable_notification", true) })
                        put("input_message_content", freshContent)
                    })
                }
                val newId = (sent["id"] as? JsonPrimitive)?.longOrNull ?: throw TdError(0, "Telegram did not confirm the file")
                // The old copy goes, so the channel keeps one file per part.
                if (reuse != null) runCatching { delete(listOf(reuse.messageId)) }
                newId
            }
            val high = settings.get(TgSyncKeys.BOT_HIGH)?.toLongOrNull() ?: 0L
            if (id > high && high > 0) settings.put(TgSyncKeys.BOT_HIGH, id.toString())
            last = listOf(SyncDoc(id, fileName, bytes.size.toLong())) + last.filter { it.messageId != id }
            return id
        } finally {
            runCatching { Fs.deleteRecursively(dir) }
        }
    }

    override suspend fun delete(messageIds: List<Long>) = TdSyncTransport(client, chatId, tmpDir).delete(messageIds)

    private suspend fun fetch(c: TdClient, chat: Long, ids: List<Long>): List<ProbedMessage> {
        if (ids.isEmpty()) return emptyList()
        val res = call(c, request("getMessages") { put("chat_id", chat); put("message_ids", JsonArray(ids.map(::JsonPrimitive))) })
        return (res["messages"] as? JsonArray).orEmpty().mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val id = (m["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val content = m["content"] as? JsonObject
            val doc = if ((content?.get("@type") as? JsonPrimitive)?.contentOrNull == "messageDocument") {
                val d = content["document"] as? JsonObject
                val name = (d?.get("file_name") as? JsonPrimitive)?.contentOrNull
                val size = ((d?.get("document") as? JsonObject)?.get("size") as? JsonPrimitive)?.longOrNull ?: 0L
                name?.let { SyncDoc(id, it, size) }
            } else null
            ProbedMessage(id, doc)
        }
    }

    private suspend fun call(c: TdClient, req: JsonObject, timeout: Duration = 60.seconds): JsonObject {
        var tries = 0
        while (true) {
            try {
                return c.call(req, timeout)
            } catch (e: TdError) {
                val wait = e.retryAfter
                // A bot that is not an admin of the channel, or a channel that is gone. Other refusals keep their own message.
                if (e.code == 403 || (e.code == 400 && NO_CHANNEL.containsMatchIn(e.message.orEmpty()))) throw SyncUnavailable(SyncUnavailable.Reason.NoChannel, "The bot cannot use the sync channel: add it as an admin that may post, edit and delete messages. (${e.message})")
                if (wait == null || ++tries >= 3 || wait > 300) throw e
                delay((wait + 1) * 1000L)
            }
        }
    }

    private fun JsonArray?.orEmpty() = this ?: JsonArray(emptyList())

    companion object {
        private val NO_CHANNEL = Regex("CHANNEL|CHAT_|Chat not found|rights|not enough|ADMIN", RegexOption.IGNORE_CASE)

        /**
         * The channel as a chat: getChat, and when TDLib does not know it yet, the channel loaded by its id (bots may) and its chat made.
         * Throws when the bot cannot reach it.
         */
        suspend fun openChannel(c: TdClient, id: Long): JsonObject {
            runCatching { c.call(request("getChat") { put("chat_id", id) }) }.onSuccess { return it }
            val supergroup = -id - 1_000_000_000_000L
            c.call(request("getSupergroup") { put("supergroup_id", supergroup) })
            return c.call(request("createSupergroupChat") { put("supergroup_id", supergroup); put("force", false) })
        }

        /** A channel id typed or pasted: `-1001234567890`, `1234567890`, or a post link `https://t.me/c/1234567890/5`. */
        fun parseChannel(input: String): Long? {
            val t = input.trim()
            Regex("""t\.me/c/(\d+)""").find(t)?.let { return "-100${it.groupValues[1]}".toLongOrNull() }
            t.toLongOrNull()?.let { return if (it > 0) "-100$it".toLongOrNull() else it }
            return null
        }
    }
}

/** Uses the account or the bot, as chosen on the Sync page, per call; the engine sees one transport. */
class ModeTransport(private val account: SyncTransport, private val bot: SyncTransport, private val botMode: () -> Boolean) : SyncTransport {
    private fun t() = if (botMode()) bot else account
    override suspend fun list() = t().list()
    override suspend fun read(doc: SyncDoc) = t().read(doc)
    override suspend fun send(fileName: String, bytes: ByteArray) = t().send(fileName, bytes)
    override suspend fun delete(messageIds: List<Long>) = t().delete(messageIds)
    override val arrivals: Flow<Unit> = merge(account.arrivals.filter { !botMode() }, bot.arrivals.filter { botMode() })
}
