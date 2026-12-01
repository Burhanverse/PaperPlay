package io.max.paperplay.core.sync

import io.max.paperplay.core.backup.Fs
import io.max.paperplay.core.telegram.TdClient
import io.max.paperplay.core.telegram.TdError
import io.max.paperplay.core.telegram.documentContent
import io.max.paperplay.core.telegram.request
import io.max.paperplay.core.telegram.sendAndWait
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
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

/** A document in the sync channel. */
data class SyncDoc(val messageId: Long, val fileName: String, val size: Long)

/** Why the sync channel cannot be used now. */
class SyncUnavailable(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { NotLoggedIn, NoChannel, Offline }
}

/** Where sync files live. The engine only ever sees this, so it is tested with an in-memory fake. */
interface SyncTransport {
    /** Every document in the sync channel, newest first. */
    suspend fun list(): List<SyncDoc>
    suspend fun read(doc: SyncDoc): ByteArray
    /** Posts [bytes] as [fileName] and returns its message id once Telegram has confirmed it. */
    suspend fun send(fileName: String, bytes: ByteArray): Long
    suspend fun delete(messageIds: List<Long>)
    /** Fires when a new document arrives in the channel. */
    val arrivals: Flow<Unit>
}

/** Marks the sync channel in its description, so a second device finds it in the account's chat list. */
const val SYNC_CHANNEL_TITLE = "PaperPlay Sync"
const val SYNC_CHANNEL_MARKER = "paperplay-sync v1"

/** A channel named like the sync channel. Such a chat is never offered for indexing, even before this device has chosen it. */
fun looksLikeSyncChannel(title: String?, isChannel: Boolean) = isChannel && title == SYNC_CHANNEL_TITLE

/**
 * The sync channel through the owner's own account: bots cannot list a chat's history or create a channel. Flood waits are waited out
 * (up to three times). [client] is null while the account is not logged in; [chatId] is null until a channel is chosen.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TdSyncTransport(
    private val client: suspend () -> TdClient?,
    private val chatId: () -> Long?,
    private val tmpDir: String,
    clientFlow: Flow<TdClient?> = emptyFlow(),
) : SyncTransport {
    private suspend fun c() = client() ?: throw SyncUnavailable(SyncUnavailable.Reason.NotLoggedIn, "Log in to your Telegram account first.")
    private fun chat() = chatId() ?: throw SyncUnavailable(SyncUnavailable.Reason.NoChannel, "Choose or create the sync channel first.")

    override val arrivals: Flow<Unit> = clientFlow.flatMapLatest { c -> c?.updates ?: flowOf() }
        .filter { u -> u.s("@type") == "updateNewMessage" && (u["message"] as? JsonObject)?.l("chat_id") == chatId() }
        .map { }

    override suspend fun list(): List<SyncDoc> {
        val c = c()
        val chat = chat()
        val out = ArrayList<SyncDoc>()
        var from = 0L
        // A channel holds one file per device (a few parts at most) and what was not cleaned up yet; ten pages is far beyond that.
        repeat(10) {
            val page = try {
                call(c, request("searchChatMessages") {
                    put("chat_id", chat); put("query", ""); put("from_message_id", from); put("offset", 0); put("limit", 100)
                    put("filter", buildJsonObject { put("@type", "searchMessagesFilterDocument") })
                })
            } catch (e: TdError) {
                // The channel was deleted or the account left it.
                if (e.code == 400 || e.code == 403) throw SyncUnavailable(SyncUnavailable.Reason.NoChannel, "The sync channel is gone. Create or choose it again.")
                throw e
            }
            val messages = (page["messages"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            for (m in messages) {
                val doc = (m["content"] as? JsonObject)?.takeIf { it.s("@type") == "messageDocument" }?.get("document") as? JsonObject ?: continue
                val name = doc.s("file_name") ?: continue
                val size = ((doc["document"] as? JsonObject)?.l("size")) ?: 0L
                out += SyncDoc(m.l("id") ?: continue, name, size)
            }
            from = page.l("next_from_message_id") ?: 0L
            if (messages.isEmpty() || from == 0L) return out
        }
        return out
    }

    override suspend fun read(doc: SyncDoc): ByteArray {
        val c = c()
        val chat = chat()
        val msg = call(c, request("getMessage") { put("chat_id", chat); put("message_id", doc.messageId) })
        val file = ((msg["content"] as? JsonObject)?.get("document") as? JsonObject)?.get("document") as? JsonObject
            ?: throw SyncFileError(SyncFileError.Kind.Damaged, "The post holds no file.")
        val id = file.l("id") ?: throw SyncFileError(SyncFileError.Kind.Damaged, "The post holds no file.")
        val got = call(c, request("downloadFile") { put("file_id", id); put("priority", 1); put("offset", 0); put("limit", 0); put("synchronous", true) }, 10.minutes)
        val path = (got["local"] as? JsonObject)?.s("path")?.takeIf { it.isNotEmpty() } ?: throw SyncUnavailable(SyncUnavailable.Reason.Offline, "The file could not be downloaded.")
        try {
            val len = io.max.paperplay.core.app.fileLength(path)
            return io.max.paperplay.core.app.readRange(path, 0, len.toInt())
        } finally {
            // Sync files are read once; keeping them would grow the account's storage with every change.
            runCatching { call(c, request("deleteFile") { put("file_id", id) }) }
        }
    }

    override suspend fun send(fileName: String, bytes: ByteArray): Long {
        val c = c()
        val chat = chat()
        val dir = "$tmpDir/tgsync_${io.max.paperplay.core.library.newUuid()}"
        Fs.mkdirs(dir)
        val path = "$dir/$fileName"
        try {
            Fs.write(path, bytes)
            val newApi = c.newApi()
            val sent = c.sendAndWait(10.minutes) {
                call(c, request("sendMessage") {
                    put("chat_id", chat)
                    put("options", buildJsonObject { put("@type", "messageSendOptions"); put("disable_notification", true) })
                    put("input_message_content", documentContent(buildJsonObject { put("@type", "inputFileLocal"); put("path", path) }, newApi))
                })
            }
            return sent.l("id") ?: throw TdError(0, "Telegram did not confirm the file")
        } finally {
            runCatching { Fs.deleteRecursively(dir) }
        }
    }

    override suspend fun delete(messageIds: List<Long>) {
        if (messageIds.isEmpty()) return
        val c = c()
        call(c, request("deleteMessages") {
            put("chat_id", chat()); put("revoke", true)
            put("message_ids", buildJsonArray { messageIds.forEach { add(JsonPrimitive(it)) } })
        })
    }

    companion object {
        /** The account's channel marked as the sync channel, or null. Lists the main chat list (loads it first). */
        suspend fun find(c: TdClient): Long? {
            // The server search first: a channel made on another device minutes ago, or one that was archived, is often not in this
            // device's local chat list yet, which is all getChats reads.
            fun idsOf(o: JsonObject?) = (o?.get("chat_ids") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.longOrNull }
            val server = idsOf(runCatching { call(c, request("searchChatsOnServer") { put("query", SYNC_CHANNEL_TITLE); put("limit", 50) }) }.getOrNull())
            val local = idsOf(runCatching { call(c, request("searchChats") { put("query", SYNC_CHANNEL_TITLE); put("limit", 50) }) }.getOrNull())
            try {
                call(c, request("loadChats") { put("limit", 500) })
            } catch (e: TdError) {
                if (e.code != 404) throw e // 404: all chats are loaded already
            }
            val listed = idsOf(call(c, request("getChats") { put("limit", 500) }))
            for (chatId in (server + local + listed).distinct()) {
                // A chat that cannot be read (left, deleted) is skipped, not fatal.
                val chat = runCatching { call(c, request("getChat") { put("chat_id", chatId) }) }.getOrNull() ?: continue
                val type = chat["type"] as? JsonObject ?: continue
                if (type.s("@type") != "chatTypeSupergroup" || !looksLikeSyncChannel(chat.s("title"), type.s("is_channel") == "true")) continue
                val sg = type.l("supergroup_id") ?: continue
                val info = runCatching { call(c, request("getSupergroupFullInfo") { put("supergroup_id", sg) }) }.getOrNull() ?: continue
                if (info.s("description")?.contains(SYNC_CHANNEL_MARKER) == true) return chatId
            }
            return null
        }

        /** Creates the private sync channel and returns its chat id. */
        suspend fun create(c: TdClient): Long {
            val chat = call(c, request("createNewSupergroupChat") {
                put("title", SYNC_CHANNEL_TITLE); put("is_forum", false); put("is_channel", true)
                put("description", "$SYNC_CHANNEL_MARKER. PaperPlay keeps its library sync files here (encrypted). Do not post here.")
                put("message_auto_delete_time", 0); put("for_import", false)
            })
            return chat.l("id") ?: throw TdError(0, "Telegram did not create the channel")
        }

        private suspend fun call(c: TdClient, req: JsonObject, timeout: Duration = 60.seconds): JsonObject {
            var tries = 0
            while (true) {
                try {
                    return c.call(req, timeout)
                } catch (e: TdError) {
                    val wait = e.retryAfter
                    if (wait == null || ++tries >= 3 || wait > 300) throw e
                    delay((wait + 1) * 1000L)
                }
            }
        }

        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
        private fun JsonArray?.orEmpty() = this ?: JsonArray(emptyList())
    }

    private suspend fun call(c: TdClient, req: JsonObject, timeout: Duration = 60.seconds) = Companion.call(c, req, timeout)
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonArray?.orEmpty() = this ?: JsonArray(emptyList())
}
