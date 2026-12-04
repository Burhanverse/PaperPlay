package io.max.paperplay.core.app

import io.max.paperplay.core.library.LibraryChat
import io.max.paperplay.core.library.EnrichState
import io.max.paperplay.core.library.Song
import io.max.paperplay.core.telegram.TdClient
import io.max.paperplay.core.telegram.TdError
import io.max.paperplay.core.telegram.request
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** TDLib message ids are the server id shifted left by 20 bits. */
const val MESSAGE_ID_STEP = 1L shl 20

fun idsFrom(start: Long, count: Int): List<Long> = List(count) { start + it * MESSAGE_ID_STEP }

val audioExtensions = setOf(
    "mp3", "flac", "m4a", "m4b", "mp4", "aac", "ogg", "oga", "opus", "wav", "wma", "alac", "ape", "aiff", "aif",
    "aifc", "wv", "mka", "webm", "dsf", "dff", "mpc", "tta", "tak", "amr", "ac3", "dts", "mp2", "caf", "3gp",
)

private val LEADING_NUMBER = Regex("""^\s*\d{1,3}\s*(?:[.)]|-(?=\s))\s*""") // "01 - ", "1. ", but not the "1-" of "1-800"

private val VERSION_WORD = Regex(
    "(?i)\\b(lo-?fi|remix|edit|version|mix|live|cover|remaster(ed)?|instrumental|acoustic|flip|slowed|reverb|sped up|rework|bootleg|demo|" +
        "ambient|chill|sleep|rainy|reprise|unplugged|extended|radio|club|dub)\\b",
)

private fun cleanName(fileName: String): String {
    val dot = fileName.lastIndexOf('.')
    return (if (dot > 0) fileName.substring(0, dot) else fileName)
        .replace('_', ' ').replaceFirst(LEADING_NUMBER, "").trim()
}

/** The plain split at the first " - ": the old rule, kept to recognise tags that were written with it. */
fun parseFileNameFirst(fileName: String): Pair<String, String> {
    val name = cleanName(fileName)
    val sep = name.indexOf(" - ")
    if (sep < 0) return "" to name
    return name.substring(0, sep).trim() to name.substring(sep + 3).trim()
}

/**
 * Splits `01. Artist - Title.mp3` into (artist, title); artist may be empty. A name like `Song - Lofi - Artist & Artist` (the middle parts
 * are version words such as Lofi, Remix or Cover, the last is not) is read as the song and version first and the artist last.
 */
fun parseFileName(fileName: String): Pair<String, String> {
    val parts = cleanName(fileName).split(" - ").map { it.trim() }
    if (parts.size >= 3 && !VERSION_WORD.containsMatchIn(parts.last()) && parts.subList(1, parts.size - 1).all { VERSION_WORD.containsMatchIn(it) }) {
        return parts.last() to parts.dropLast(1).joinToString(" - ")
    }
    return parseFileNameFirst(fileName)
}

private val ARTIST_SPLIT = Regex("""(?i)\s*(?:,|&|\band\b|\bx\b|\bfeat\.?|\bft\.?|\bwith\b)\s*""")
private val FEAT = Regex("""(?i)\b(?:feat|ft)\.?\s""")
private val PART = Regex("""(?i)^(?:pt|part|vol)\.?\s*\d|^\d+$""")
private val BRACKETS = Regex("""\([^)]*\)|\[[^\]]*]""") // "Song (feat. A & B)" is a song, not a list of artists

/**
 * True for "A, B", "A & B" or "A feat. B": every part is a short name (a "Pt. 2" or a long phrase means a song title), and what sits in
 * brackets is left out ("Song (feat. A & B)" is a song).
 */
private fun looksLikeArtistList(name: String): Boolean {
    val plain = name.replace(BRACKETS, " ")
    if (FEAT.containsMatchIn(plain)) return true
    val parts = plain.split(",", " & ").map { it.trim() }
    return parts.size >= 2 && parts.all { p -> p.isNotEmpty() && p.split(' ').size <= 4 && !PART.containsMatchIn(p) }
}

/** The single names in an artist field: "A, B & C feat. D" gives a, b, c, d. */
private fun artistNames(s: String) = s.replace(BRACKETS, " ").lowercase().split(ARTIST_SPLIT).map { it.trim() }.filter { it.length >= 2 }

/**
 * Songs saved with names split at the first " - " (song as the artist, "Version - Artists" as the title) are split again with the current
 * rule, files named "Song - Artist" that were read as "Artist - Song" are turned round, and those are looked up again for covers and info.
 * Songs edited by hand are left alone. Returns the songs that changed. Running it again changes nothing.
 */
fun repairSplitNames(songs: List<Song>): List<Song> {
    // Names taken only from "A - B" file names cannot say which side is the artist. The library can: an artist is tagged on other songs,
    // and is often a list ("A, B"). How often a name repeats proves nothing: covers share a song name. Files with no evidence either way are
    // left as they are: the online lookup tries both orders and writes the one that matched.
    val fromName = songs.filter { s ->
        val (a, t) = parseFileNameFirst(s.file_name)
        a.isNotEmpty() && s.artist == a && s.title == t
    }.toSet()
    val tagged = HashMap<String, Int>()
    for (s in songs) if (s !in fromName && s.artist != "Unknown artist") for (n in artistNames(s.artist)) tagged.merge(n, 1, Int::plus)
    fun score(name: String) = 3 * artistNames(name).count { (tagged[it] ?: 0) > 0 } + (if (looksLikeArtistList(name)) 2 else 0)
    val songFirst = HashSet<Song>() // file names that read "Song - Artist"
    for (s in fromName) {
        if (s.user_edited || parseFileName(s.file_name) != parseFileNameFirst(s.file_name)) continue
        if (score(s.title) > score(s.artist)) songFirst += s
    }
    return songs.mapNotNull { s ->
        if (s.user_edited) return@mapNotNull null
        val (oldArtist, oldTitle) = parseFileNameFirst(s.file_name)
        val (artist, title) = parseFileName(s.file_name)
        if (!((artist == oldArtist && title == oldTitle) || s.artist != oldArtist || s.title != oldTitle))
            return@mapNotNull s.copy(artist = artist, title = title, enrich_state = EnrichState.PENDING, tags_at = s.tags_at + 1)
        if (s in songFirst) return@mapNotNull s.copy(artist = oldTitle, title = oldArtist, enrich_state = EnrichState.PENDING, tags_at = s.tags_at + 1)
        val (fa, ft) = fixSwappedTags(s.file_name, s.artist, s.title)
        if (fa == s.artist && ft == s.title) null else s.copy(artist = fa, title = ft, enrich_state = EnrichState.PENDING, tags_at = s.tags_at + 1)
    }
}

private fun looseName(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}&,]+"), " ").trim()

/**
 * Some files carry tags in the wrong places: a name like `Song_Lofi_Artists.flac` tagged title = Artists, artist = Song, or title =
 * "Lofi - Artists", artist = Song. Returns (artist, title) corrected when the file name starts with the tagged artist and ends with the
 * tagged title (song first), the name has no " - " and the artist tag looks like a song; otherwise the input unchanged.
 */
fun fixSwappedTags(fileName: String, artist: String, title: String): Pair<String, String> {
    val base = cleanName(fileName)
    if (artist.isEmpty() || title.isEmpty() || base.contains(" - ")) return artist to title
    val name = looseName(base)
    val a = looseName(artist)
    val sep = title.indexOf(" - ")
    val tail = looseName(if (sep > 0) title.substring(sep + 3) else title)
    if (a.length < 3 || tail.length < 3 || !name.startsWith(a) || !name.contains(tail.take(14)) || a == tail) return artist to title
    if (sep > 0) {
        val head = title.substring(0, sep).trim()
        return title.substring(sep + 3).trim() to "$artist ($head)"
    }
    if (VERSION_WORD.containsMatchIn(artist) || artist.contains("(From", ignoreCase = true)) return title to artist
    return artist to title
}

internal fun JsonObject.obj(k: String) = this[k] as? JsonObject
internal fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
internal val JsonObject.type get() = str("@type")

/** The audio or document payload of a message content, if it holds a song. */
private fun audioPayload(content: JsonObject): JsonObject? = when (content.type) {
    "messageAudio" -> content.obj("audio")
    "messageDocument" -> content.obj("document")?.takeIf { doc ->
        val ext = (doc.str("file_name") ?: "").substringAfterLast('.').lowercase()
        (doc.str("mime_type") ?: "").startsWith("audio/") || ext in audioExtensions
    }
    else -> null
}

/** The downloadable `file` object inside a message, or null when it holds no song. */
internal fun fileOfMessage(message: JsonObject): JsonObject? {
    val payload = audioPayload(message.obj("content") ?: return null) ?: return null
    return payload.obj("audio") ?: payload.obj("document")
}

/** The embedded cover thumbnail `file` inside an audio or document message, if any. */
internal fun thumbFileOfMessage(message: JsonObject): JsonObject? {
    val payload = audioPayload(message.obj("content") ?: return null) ?: return null
    val thumb = payload.obj("album_cover_thumbnail") ?: payload.obj("thumbnail") ?: return null
    return thumb.obj("file")
}

private fun topicIdOf(message: JsonObject): Long? =
    message.obj("topic_id")?.long("forum_topic_id")
        ?: message.long("message_thread_id")?.takeIf { it != 0L }

/**
 * Older builds saved `messageForumTopicCreated` under the shifted TDLib `message.id` (`id << 20`)
 * while songs in TDLib 1.8.60+ store the unshifted `forum_topic_id`. When a chat's songs use
 * unshifted topic ids and `forum_topics` holds shifted multiples of [MESSAGE_ID_STEP], unshift them.
 */
fun repairShiftedForumTopics(
    topics: List<io.max.paperplay.core.library.ForumTopic>,
    songs: List<Song>,
): Map<Long, List<Pair<Long, String>>> {
    val out = LinkedHashMap<Long, List<Pair<Long, String>>>()
    val songsByChat = songs.groupBy { it.chat_id }
    for ((chatId, list) in topics.groupBy { it.chat_id }) {
        val hasShifted = list.any { it.topic_id >= MESSAGE_ID_STEP && it.topic_id % MESSAGE_ID_STEP == 0L }
        if (!hasShifted) continue
        val songTopics = songsByChat[chatId].orEmpty().mapNotNull { it.topic_id }
        val hasUnshiftedSongs = songTopics.any { it in 1L until MESSAGE_ID_STEP }
        val hasShiftedSongs = songTopics.any { it >= MESSAGE_ID_STEP }
        if (!hasUnshiftedSongs || hasShiftedSongs) continue
        val merged = LinkedHashMap<Long, String>()
        for (t in list) {
            if (t.topic_id >= MESSAGE_ID_STEP && t.topic_id % MESSAGE_ID_STEP == 0L) {
                merged[t.topic_id shr 20] = t.name
            }
        }
        for (t in list) {
            if (t.topic_id < MESSAGE_ID_STEP || t.topic_id % MESSAGE_ID_STEP != 0L) {
                merged[t.topic_id] = t.name
            }
        }
        out[chatId] = merged.entries.map { it.key to it.value }
    }
    return out
}

/** A song row for [message] (a TDLib `message` object), or null when it is not audio. */
fun songFromMessage(message: JsonObject): Song? {
    val payload = audioPayload(message.obj("content") ?: return null) ?: return null
    val file = payload.obj("audio") ?: payload.obj("document") ?: return null
    val remote = file.obj("remote") ?: return null
    val fileName = payload.str("file_name") ?: ""
    val (nameArtist, nameTitle) = parseFileName(fileName)
    fun tag(k: String) = payload.str(k)?.trim().orEmpty()
    // Tags that are only the filename split at its first " - " are replaced by the better split.
    val (oldArtist, oldTitle) = parseFileNameFirst(fileName)
    val oldSplit = tag("title") == oldTitle && tag("performer") == oldArtist
    val (artist, title) = if (oldSplit) nameArtist to nameTitle
        else fixSwappedTags(fileName, tag("performer").ifEmpty { nameArtist }, tag("title").ifEmpty { nameTitle })
    val size = (file.long("size") ?: 0L).takeIf { it != 0L } ?: file.long("expected_size") ?: 0L
    return Song(
        chat_id = message.long("chat_id") ?: return null,
        message_id = message.long("id") ?: return null,
        unique_id = remote.str("unique_id") ?: return null,
        remote_id = remote.str("id") ?: return null,
        title = title.ifEmpty { "Unknown title" },
        artist = artist.ifEmpty { "Unknown artist" },
        album = "",
        duration_sec = payload.long("duration") ?: 0,
        size = size,
        mime = payload.str("mime_type") ?: "audio/mpeg",
        file_name = fileName,
        date = message.long("date") ?: 0,
        cover_path = null, release_id = null, cover_url = null, genre = null, year = null, metadata_source = null,
        favorite = false, cover_hi_res = false, user_edited = false, enrich_state = 0, lyrics = null,
        cached_bytes = 0, last_played_at = null, pinned = false, tags_at = 0, favorite_at = 0, cover_at = 0,
        instrumental = false, mood_scanned_at = 0, plays = 0, skips = 0, topic_id = topicIdOf(message),
        sample_rate = null, bit_depth = null, codec = null,
    )
}

class ScanProgress(val text: String, val fraction: Double?)

/**
 * Reads the library chats through a bot (bots cannot list history, so message ids are requested in order)
 * and keeps the database current from live updates. Call [attach] once the [TdClient] exists.
 */
class Scanner(
    private val repo: LibraryRepository,
    private val scope: CoroutineScope,
    private val minPause: Duration = 500.milliseconds,
    private val maxPause: Duration = 1.minutes,
) {
    private var td: TdClient? = null
    private var listener: Job? = null
    /** Told of posts Telegram says were deleted. */
    @Volatile var onPostsGone: (chat: Long, ids: List<Long>) -> Unit = { _, _ -> }
    private val caughtUp = MutableStateFlow<Set<Long>>(emptySet())
    /**
     * One reader of a scan: its name in front of the progress ("Bot 1", "Your account"; null for the background read) and its own pace.
     * Telegram limits each bot on its own, so bots reading at the same time each keep their own pace and do not slow each other.
     */
    private class Reader(val label: String?, var pause: Duration, var calm: Boolean = false, var automatic: Boolean = false) :
        kotlin.coroutines.AbstractCoroutineContextElement(Key) {
        companion object Key : kotlin.coroutines.CoroutineContext.Key<Reader>
    }

    /** The background read, which keeps its pace from one read to the next. */
    private val background = Reader(null, minPause)
    private suspend fun rd() = kotlinx.coroutines.currentCoroutineContext()[Reader] ?: background
    private suspend fun tag() = rd().label?.let { "$it: " } ?: ""

    /** Runs [block] as the reader named [label] with its own pace; null runs it as the background read. */
    private suspend fun <T> asReader(label: String?, block: suspend () -> T): T =
        if (label == null) block() else kotlinx.coroutines.withContext(Reader(label, background.pause)) { block() }

    /** What each reader shows now; [progress] is one line made from them. */
    private val parts = MutableStateFlow<Map<String, ScanProgress>>(emptyMap())

    /** Each reader's own progress while several read at once, keyed by its name. */
    val readers: StateFlow<Map<String, ScanProgress>> = parts
    private val partsLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun show(p: ScanProgress?) = partsLock.withLock {
        val key = rd().label.orEmpty()
        parts.update { if (p == null) it - key else it + (key to p) }
        _progress.value = merged(parts.value)
    }

    /** One reader: its own line. Several: one short line with how far they are together, so it fits a phone. */
    private fun merged(m: Map<String, ScanProgress>): ScanProgress? = when (m.size) {
        0 -> null
        1 -> m.values.first()
        else -> {
            val shares = m.values.mapNotNull { it.fraction }
            val share = if (shares.isEmpty()) null else shares.sum() / m.size
            ScanProgress("Reading with ${m.size} bots" + (share?.let { " · ${(it * 100).toInt()}%" } ?: ""), share)
        }
    }

    private var mainName: String? = null

    /** The main bot's name as Telegram gives it (its display name, else @username), for the scan label. Asked once. */
    suspend fun mainBotName(): String {
        mainName?.let { return it }
        val me = runCatching { td?.call(request("getMe")) }.getOrNull()
        val name = me?.get("first_name")?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
            ?: me?.get("usernames")?.jsonObject?.get("active_usernames")?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull?.let { "@$it" }
        return (name ?: "Main bot").also { if (name != null) mainName = it }
    }

    /** Shows [text] as the scan progress until the next update; null clears it. For readers that are not this scanner, such as the account. */
    suspend fun announce(text: String?) = show(text?.let { ScanProgress(it, null) })

    private val _progress = MutableStateFlow<ScanProgress?>(null)
    private val _error = MutableStateFlow<String?>(null)

    /** Null when idle. */
    val progress: StateFlow<ScanProgress?> = _progress

    /** When on, ids that come back empty before the end are asked for once more (used by the one-time check after a restore). */
    @kotlin.concurrent.Volatile
    var retryEmptyIds = false

    /** How many batches of message ids are asked for at once. Flood waits slow the whole read down on their own. */
    @kotlin.concurrent.Volatile
    var parallelBatches = 2


    private val _report = MutableStateFlow<String?>(null)

    private val reports = MutableStateFlow<Map<String, String>>(emptyMap())

    /** The last [report] of the reader named [reader], for scans where several read at once. */
    fun reportOf(reader: String?): String? = reports.value[reader.orEmpty()]

    /** A line about the last finished read of a chat: posts found, new songs, ids that held nothing. */
    val report: StateFlow<String?> = _report

    /** Why the last scan failed; null after a scan that worked. */
    val error: StateFlow<String?> = _error

    @Volatile private var usesNewApi = true

    fun attach(client: TdClient) {
        td = client
        scope.launch { usesNewApi = runCatching { client.newApi() }.getOrDefault(true) }
        listener?.cancel()
        listener = scope.launch {
            client.updates.collect { u ->
                runCatching {
                    when (u.type) {
                        "updateNewMessage", "updateMessageSendSucceeded" -> u.obj("message")?.let(::onMessage)
                        "updateDeleteMessages" -> onDelete(u)
                        "updateMessageContent" -> onContent(u)
                        "updateForumTopicInfo" -> onTopicInfo(u)
                    }
                }
            }
        }
    }

    private fun onMessage(message: JsonObject) {
        val chatId = message.long("chat_id") ?: return
        // A pending upload has a temporary id; it arrives again on send success.
        if (message["sending_state"] != null || repo.chat(chatId) == null) return
        // Heard live, so the next start need not read it again; only once this session has read the chat to now.
        if (chatId in caughtUp.value) message.long("id")?.let { repo.advanceScanned(chatId, it) }
        saveTopicName(message)
        songFromMessage(message)?.let { repo.upsertBotSong(it) }
    }

    private fun onDelete(u: JsonObject) {
        if (u["is_permanent"]?.jsonPrimitive?.booleanOrNull != true || u["from_cache"]?.jsonPrimitive?.booleanOrNull == true) return
        val chatId = u.long("chat_id") ?: return
        if (repo.chat(chatId) == null) return
        val ids = (u["message_ids"] as? JsonArray ?: return).mapNotNull { it.jsonPrimitive.longOrNull }
        onPostsGone(chatId, ids)
        for (id in ids) repo.removePost(chatId, id)
    }

    /** The content changed: re-read the post; if it no longer holds audio the song goes. */
    private suspend fun onContent(u: JsonObject) {
        val chatId = u.long("chat_id") ?: return
        val id = u.long("message_id") ?: return
        if (repo.chat(chatId) == null) return
        val message = td?.call(request("getMessage") { put("chat_id", chatId); put("message_id", id) }) ?: return
        val song = songFromMessage(message)
        if (song == null) repo.removePost(chatId, id) else repo.upsertBotSong(song)
    }

    private fun onTopicInfo(u: JsonObject) {
        val info = u.obj("info")
        val chatId = info?.long("chat_id") ?: u.long("chat_id") ?: return
        val topic = info?.long("forum_topic_id") ?: info?.long("message_thread_id") ?: return
        val name = info?.str("name") ?: return
        if (repo.chat(chatId) != null) repo.saveTopic(chatId, topic, name)
    }

    private fun saveTopicName(message: JsonObject) {
        val content = message.obj("content") ?: return
        val created = content.type == "messageForumTopicCreated"
        if (!created && content.type != "messageForumTopicEdited") return
        val name = content.str("name")?.takeIf { it.isNotEmpty() } ?: return
        // TDLib 1.8.60+ puts the unshifted forum_topic_id in topic_id; message.id is shifted left by 20 bits.
        val id = topicIdOf(message)
            ?: (if (created) message.long("id")?.let { if (usesNewApi && it >= MESSAGE_ID_STEP) it shr 20 else it } else null)
            ?: return
        repo.saveTopic(message.long("chat_id") ?: return, id, name)
    }

    /** Reads every library chat from where it was last read. */
    suspend fun catchUp() {
        val gen = stopGen
        for (chat in repo.chatList()) {
            if (stopGen != gen) break
            scanChat(chat)
        }
    }

    @Volatile private var stopGen = 0

    /** Ends the reads going on now; progress already saved is kept. Later reads are not affected. */
    fun requestStop() { stopGen++ }

    private val _gone = MutableStateFlow<List<Song>>(emptyList())

    /**
     * Songs a full read did not see and Telegram said are not there. A bot cannot see posts another bot made as itself,
     * so "not found" can be wrong; these are kept until the owner confirms with [removeGone].
     */
    val gone: StateFlow<List<Song>> = _gone

    /** Removes the songs in [gone] from the library (not from Telegram). */
    fun removeGone() {
        repo.batch { for (s in _gone.value) repo.repo.removePost(s.chat_id, s.message_id) }
        _gone.value = emptyList()
    }

    /**
     * Rescans from scratch. Songs whose message looks gone are listed in [gone] and kept; with [prune] they are removed
     * at once, which is only safe when no other bot posts in the chat.
     */
    suspend fun rescanChat(chat: LibraryChat, prune: Boolean = false, reader: String? = null): Boolean = asReader(reader) { rescan(chat, prune) }

    private suspend fun rescan(chat: LibraryChat, prune: Boolean): Boolean {
        // A failed scan saw only part of the chat, so it proves nothing was deleted.
        val seen = scanChat(chat, full = true) ?: return false
        val client = td ?: return false
        val missing = mutableListOf<Song>()
        val unseen = repo.songsInChat(chat.id).filter { it.message_id !in seen && it.remote_id != ACCOUNT_REMOTE && botOwnerOf(it.remote_id) == null }
        val gen = stopGen
        val batch = batchSize()
        try {
            // First in batches of 100 (one call each); only songs a batch returned nothing for are asked about one by one.
            val doubtful = mutableListOf<Song>()
            val chunks = unseen.chunked(batch)
            for ((c, chunk) in chunks.withIndex()) {
                if (stopGen != gen) return false
                show(ScanProgress("${tag()}Checking saved songs · ${minOf((c + 1) * batch, unseen.size)} of ${unseen.size}", (c + 1).toDouble() / chunks.size))
                if (c > 0) delay(effectiveMinPause())
                val page = try {
                    retrying { client.call(request("getMessages") { put("chat_id", chat.id); put("message_ids", JsonArray(chunk.map { JsonPrimitive(it.message_id) })) }) }
                } catch (_: TdError) {
                    return false // This reader cannot ask about the posts; the next reader or the account may.
                }
                val byId = (page["messages"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { m -> songFromMessage(m)?.let { it.message_id to it } }.toMap()
                for (s in chunk) byId[s.message_id]?.let { repo.upsertBotSong(it) } ?: run { doubtful += s }
            }
            for ((i, s) in doubtful.withIndex()) {
                if (stopGen != gen) return false
                show(ScanProgress("${tag()}Checking ${doubtful.size} missing songs · ${i + 1} of ${doubtful.size}", (i + 1).toDouble() / doubtful.size))
                delay(effectiveMinPause())
                // The read can come back empty for a post that exists, so each one is asked for by itself. Only
                // Telegram saying it is gone removes the song.
                try {
                    val m = retrying { client.call(request("getMessage") { put("chat_id", s.chat_id); put("message_id", s.message_id) }) }
                    val song = songFromMessage(m)
                    if (song == null) missing += s else repo.upsertBotSong(song)
                } catch (e: TdError) {
                    if (e.code == 404 || e.message.contains("not found", ignoreCase = true)) missing += s
                    else return false
                }
            }
        } finally {
            show(null)
        }
        if (prune) repo.batch { for (s in missing) repo.repo.removePost(s.chat_id, s.message_id) }
        else _gone.value = _gone.value.filter { it.chat_id != chat.id } + missing
        return true
    }

    /**
     * Returns ids of all song messages seen, or null if the scan failed. [endHint] is a message id known
     * to exist, for a first read.
     */
    /**
     * How many batches are asked for at once. With a reading speed set, a slow speed means one at a time (so the speed is the
     * real number of requests a minute); only a fast one reads in several lanes. One lane after a flood wait.
     */
    private suspend fun lanes(): Int {
        val most = parallelBatches.coerceIn(1, 6)
        if (rd().calm) return 1
        val rpm = readingRpm() ?: return most
        return (rpm / 30).toInt().coerceIn(1, most)
    }

    private suspend fun effectiveMinPause(): Duration {
        val rpm = readingRpm()
        // The pause is per round of requests, so it grows with the lanes and the total stays at the chosen speed.
        val base = if (rpm != null) (60_000L * lanes() / rpm).milliseconds else minPause
        // After a flood wait the rest of this scan goes one batch at a time with a longer pause.
        return if (rd().calm) maxOf(base, 1500.milliseconds) else base
    }

    /**
     * [via] reads through another client (an extra bot) and [owner] is that bot's id: it adds the songs the library lacks and
     * takes over the ones the library holds as account songs (nothing else is changed, so a song the main bot or another bot
     * owns stays theirs), marks them as that bot's (see [botRemote]) and never changes the saved scan position.
     */
    suspend fun scanChat(chat: LibraryChat, full: Boolean = false, endHint: Long = 0, via: TdClient? = null, owner: Long = 0L, reader: String? = null): Set<Long>? =
        asReader(reader) { scan(chat, full, endHint, via, owner) }

    private suspend fun scan(chat: LibraryChat, full: Boolean, endHint: Long, via: TdClient?, owner: Long): Set<Long>? {
        val client = via ?: td ?: return null
        val persist = owner == 0L
        val rows = repo.songsInChat(chat.id)
        val have = if (persist) emptySet() else rows.map { it.message_id }.toSet()
        // Songs saved as account songs play only through the account; a bot that can read the post can own them instead.
        // So are songs a rescan listed as gone: the main bot gets 404 for some posts that are still there.
        val goneHere = _gone.value.filter { it.chat_id == chat.id }.map { it.message_id }.toSet()
        val accountOnly = if (persist) emptySet() else rows.filter { it.remote_id == ACCOUNT_REMOTE || it.message_id in goneHere }.map { it.message_id }.toSet()
        // A bot cannot read posts another bot sent. A post this bot sent but the library files under another owner (seen 30 Nov:
        // @SOMGGG_BOT uploads saved as main bot songs, which got 404) is taken over, so a rescan fixes the owner.
        val savedOwner = if (persist) emptyMap() else rows.associate { it.message_id to it.remote_id }
        var claimed = 0
        val last = chat.last_scanned_message_id
        var next = if (full || last == null) MESSAGE_ID_STEP else last + MESSAGE_ID_STEP
        var newest = last ?: 0
        var empties = 0
        var added = 0
        var holes = 0
        var recovered = 0
        val seen = mutableSetOf<Long>()
        val me = rd()
        me.calm = false
        val gen = stopGen
        // Only a scan the owner starts (a full read) uses the chosen size; the automatic reads at start and for new posts always ask for 100.
        val batch = if (full) batchSize() else WALK_BATCH
        me.automatic = !full
        val initialFloor = effectiveMinPause()
        if (me.pause < initialFloor) me.pause = initialFloor
        var chatTitle = chat.title
        _error.value = null
        var ticker: kotlinx.coroutines.Job? = null
        try {
            val meta = introduceChat(client, chat.id)
            usesNewApi = runCatching { client.newApi() }.getOrDefault(true)
            if (meta.title != null && meta.title != chatTitle) {
                chatTitle = meta.title
                repo.renameChat(chat.id, chatTitle)
            }
            val knownEnd = maxOf(endHint, rows.lastOrNull()?.message_id ?: 0, last ?: 0, meta.lastMessageId)
            val window = ArrayDeque<JsonObject>()
            val clockMark = kotlin.time.TimeSource.Monotonic
            var lastWrite = clockMark.markNow() - 10.seconds
            var lastChatCheck = clockMark.markNow()
            var lastShown = lastWrite
            // The numbers shown count up smoothly: pages arrive in bursts of 100 ids, so between pages the count is
            // estimated from the speed measured so far and never runs more than the pages asked for ahead.
            var shownDone = 0L
            var shownAt = clockMark.markNow()
            var shownRate = 0.0
            var shownCounts = ""
            var shownLive = false
            ticker = scope.launch(me) {
                while (true) {
                    delay(250)
                    if (!shownLive || knownEnd <= 0) continue
                    if (parts.value[me.label.orEmpty()]?.text?.contains("Syncing") != true) continue
                    val est = (shownDone + (shownRate * shownAt.elapsedNow().inWholeMilliseconds / 1000.0).toLong())
                        .coerceIn(shownDone, minOf(shownDone + batch * lanes(), knownEnd / MESSAGE_ID_STEP))
                    // One line on a phone, like the per-page text; the full counts go in the report at the end.
                    val share = est.toDouble() * MESSAGE_ID_STEP / knownEnd
                    show(ScanProgress("${tag()}Syncing $chatTitle · ${(share * 100).toInt()}%$shownCounts", share))
                }
            }
            while (true) {
                if (stopGen != gen) {
                    if (!full && persist) repo.setScan(chat.id, newest, chat.walk_done)
                    return null
                }
                // The chat row is looked up again only every 10 s; removal is rare.
                if (lastChatCheck.elapsedNow() > 10.seconds) {
                    lastChatCheck = clockMark.markNow()
                    if (repo.chat(chat.id) == null) return seen // Removed while reading.
                }
                if (window.isEmpty()) {
                    // Several batches are asked for at once; they are used in order below.
                    val starts = List(lanes()) { next + it * batch * MESSAGE_ID_STEP }
                    window.addAll(
                        coroutineScope {
                            starts.map { st ->
                                async {
                                    getMessagesChecked(client, chat.id, idsFrom(st, batch), batch)
                                }
                            }.awaitAll()
                        },
                    )
                }
                val page = window.removeFirst()
                val floorPause = effectiveMinPause()
                if (me.pause > floorPause) me.pause = maxOf(floorPause, me.pause * 0.85)
                val raw = (page["messages"] as? JsonArray).orEmpty()
                val requested = idsFrom(next, batch)
                val got = raw.filterIsInstance<JsonObject>().toMutableList()
                // An id that came back empty and lies before the end may still exist: ask for those once more.
                val empty = requested.filterIndexed { i, id -> id <= knownEnd && raw.getOrNull(i) !is JsonObject }
                if (retryEmptyIds && empty.isNotEmpty()) {
                    delay(me.pause)
                    val again = retrying {
                        client.call(request("getMessages") { put("chat_id", chat.id); put("message_ids", JsonArray(empty.map(::JsonPrimitive))) })
                    }
                    val found = (again["messages"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                    got += found
                    recovered += found.size
                }
                val messages: List<JsonObject> = got
                val changedBefore = added + claimed
                holes += requested.size - messages.size
                // One transaction and one change notice for the whole page.
                repo.repo.db.transaction {
                    repo.repo.lockForWrite()
                    for (m in messages) {
                        m.long("id")?.let { newest = maxOf(newest, it) }
                        saveTopicName(m)
                        val song = songFromMessage(m) ?: continue
                        seen += song.message_id
                        if (persist) { if (repo.repo.upsertBotSong(song)) added++ }
                        else if (song.message_id !in have && !repo.repo.hasPost(song.chat_id, song.message_id)) { if (repo.repo.upsertBotSong(song.copy(remote_id = botRemote(owner, song.remote_id)))) added++ }
                        else if (song.message_id in accountOnly || (m.obj("sender_id")?.long("user_id") == owner && savedOwner[song.message_id]?.let { botOwnerOf(it) } != owner)) { repo.repo.upsertBotSong(song.copy(remote_id = botRemote(owner, song.remote_id))); claimed++; if (song.message_id in goneHere) _gone.update { g -> g.filterNot { it.chat_id == song.chat_id && it.message_id == song.message_id } } }
                    }
                }
                // Only when the page brought something; every open list reads the whole library again after it.
                if (added + claimed != changedBefore) repo.invalidateSoon()
                // Saved about once a second, so a closed app continues near here; only real message ids, or later posts could be skipped.
                if (!full && persist) {
                    if (lastWrite.elapsedNow() >= 1.seconds) { repo.setScan(chat.id, newest, chat.walk_done); lastWrite = clockMark.markNow() }
                }
                next += batch * MESSAGE_ID_STEP
                val share = if ((full || !chat.walk_done) && knownEnd > 0 && next <= knownEnd) next.toDouble() / knownEnd else null
                shownCounts = if (added > 0) " · $added new" else ""
                shownLive = share != null
                run {
                    val done = minOf(next, knownEnd) / MESSAGE_ID_STEP
                    val dt = shownAt.elapsedNow().inWholeMilliseconds / 1000.0
                    if (dt >= 1.0 && done >= shownDone) {
                        val inst = (done - shownDone) / dt
                        shownRate = if (shownRate == 0.0) inst else shownRate * 0.6 + inst * 0.4
                        shownDone = done; shownAt = clockMark.markNow()
                    } else if (shownDone == 0L) { shownDone = done; shownAt = clockMark.markNow() }
                }
                if (lastShown.elapsedNow() >= 1.seconds || parts.value[me.label.orEmpty()] == null) {
                    lastShown = clockMark.markNow()
                    // Short enough for one line on a phone: the chat and what is new; how far it is shows in the bar under it.
                    val news = if (added > 0) " · $added new" else ""
                    show(ScanProgress(
                        if (share == null) "${tag()}Checking $chatTitle$news"
                        else "${tag()}Syncing $chatTitle · ${(share * 100).toInt()}%$news",
                        share,
                    ))
                }
                val emptyLimit = if (chat.walk_done || (meta.lastMessageId > 0L && next > meta.lastMessageId)) 2 else 6
                if (messages.isNotEmpty() || next <= knownEnd) empties = 0 else if (++empties >= emptyLimit) break
                if (window.isEmpty()) delay(me.pause)
            }
            if (persist) repo.setScan(chat.id, newest, true)
            reports.update { it + (me.label.orEmpty() to "${chat.title}${if (persist) "" else " (extra bot)"}: ${seen.size} song posts read up to message ${newest / MESSAGE_ID_STEP}, $added new${if (claimed > 0) ", $claimed taken over by the bot that can read them" else ""}, $recovered found on a second ask, $holes ids held nothing") }
            _report.value = "${chat.title}${if (persist) "" else " (extra bot)"}: ${seen.size} song posts read up to message ${newest / MESSAGE_ID_STEP}, $added new${if (claimed > 0) ", $claimed taken over by the bot that can read them" else ""}, $recovered found on a second ask, $holes ids held nothing"
            if (!full && persist) caughtUp.update { it + chat.id }
            return seen
        } catch (e: TdError) {
            _error.value = "$chatTitle: scan failed, ${e.message}"
            return null
        } finally {
            ticker?.cancel()
            show(null)
        }
    }

    private data class ChatMeta(val title: String? = null, val lastMessageId: Long = 0L)

    /**
     * A bot's TDLib database starts empty, so a channel is unknown to it ("Chat not found") until it is introduced.
     * The first attempt needs the network, the forced one does not; a forced chat has no access hash, so the channel
     * is then fetched, which is what makes its messages readable. Failures here are not fatal: the read that
     * follows reports what is really wrong (the bot is not in the channel, or offline).
     */
    private suspend fun introduceChat(client: TdClient, chatId: Long): ChatMeta {
        val group = -chatId - 1_000_000_000_000
        if (group > 0) {
            for (force in listOf(false, true)) {
                try {
                    client.call(request("createSupergroupChat") { put("supergroup_id", group); put("force", force) })
                    break
                } catch (_: TdError) {
                    // Offline, or the bot has not seen the channel; the forced attempt needs no network.
                }
            }
            try {
                withTimeout(10.seconds) { client.call(request("getSupergroup") { put("supergroup_id", group) }) }
            } catch (_: TdError) {
                // The bot is not in the channel.
            } catch (_: TimeoutCancellationException) {
                // Offline.
            }
        }
        return try {
            val chat = withTimeout(10.seconds) { client.call(request("getChat") { put("chat_id", chatId) }) }
            ChatMeta(
                title = chat.str("title")?.trim()?.takeIf { it.isNotEmpty() },
                lastMessageId = chat.obj("last_message")?.long("id") ?: 0L,
            )
        } catch (_: TdError) {
            ChatMeta()
        } catch (_: TimeoutCancellationException) {
            ChatMeta()
        }
    }

    // Auto speed: starts at the chosen speed (or the last one that worked), creeps up while Telegram keeps answering, and drops
    // after a flood wait. The speed of the flood is remembered as a ceiling, so the climb stays below it.
    private var autoRpm = 0L
    private var autoCeiling = 0L
    private var autoOk = 0

    /** Ids asked for in one request while reading: the owner's choice, 10 to [MAX_BATCH]; 100 is the size Telegram is known to answer. */
    private fun batchSize(): Int = (repo.pref("reading_batch")?.toIntOrNull() ?: WALK_BATCH).coerceIn(10, MAX_BATCH)

    private fun autoOn() = repo.pref("reading_auto") == "true"

    /** Requests a minute for reading, or null for the built-in default: the chosen speed, or the self-adjusting one when that is on. */
    private suspend fun readingRpm(): Long? {
        val chosen = if (!autoOn()) repo.pref("rate_reading")?.toLongOrNull()?.coerceIn(1L, 1200L)
        else {
            if (autoRpm == 0L) autoRpm = (repo.pref("reading_auto_rpm") ?: repo.pref("rate_reading"))?.toLongOrNull()?.coerceIn(10L, 1200L) ?: 30L
            autoRpm
        }
        // The automatic reads stay at or under AUTO_RPM whatever the slider says; only a scan the owner starts goes as fast as chosen.
        return if (rd().automatic) minOf(chosen ?: AUTO_RPM, AUTO_RPM) else chosen
    }


    private suspend fun speedUp() {
        if (!autoOn() || rd().calm || autoRpm == 0L) return
        if (++autoOk < 8) return
        autoOk = 0
        val cap = if (autoCeiling > 0) autoCeiling * 85 / 100 else 1200L
        val next = minOf(1200L, cap, autoRpm + maxOf(4L, autoRpm / 8))
        if (next > autoRpm) { autoRpm = next; repo.setPref("reading_auto_rpm", "$autoRpm") }
        if (autoCeiling > 0) autoCeiling = minOf(1200L, autoCeiling + autoCeiling / 20) // the limit is forgotten slowly
    }

    private suspend fun slowDown() {
        if (!autoOn()) return
        val was = readingRpm() ?: return
        autoCeiling = was
        autoRpm = maxOf(10L, was * 6 / 10)
        autoOk = 0
        repo.setPref("reading_auto_rpm", "$autoRpm")
    }

    /** One getMessages call. A refusal at a size above the known-safe one puts the setting back, so the next scan works. */
    private suspend fun getMessagesChecked(client: TdClient, chatId: Long, ids: List<Long>, batch: Int): JsonObject = retrying {
        try {
            client.call(request("getMessages") { put("chat_id", chatId); put("message_ids", JsonArray(ids.map(::JsonPrimitive))) })
                .also { bigBatchWaits = 0 }
        } catch (e: TdError) {
            if (batch > WALK_BATCH && e.retryAfter == null) {
                repo.setPref("reading_batch", "$WALK_BATCH")
                throw TdError(e.code, "Telegram refused $batch messages in one request, so the setting is back to $WALK_BATCH. (${e.message})")
            }
            // Asked to wait again and again with a big request: waiting does not help, so the size goes back and the read stops.
            if (batch > WALK_BATCH && e.retryAfter != null && ++bigBatchWaits >= 2) {
                bigBatchWaits = 0
                repo.setPref("reading_batch", "$WALK_BATCH")
                throw TdError(400, "Telegram kept making the scan wait with $batch messages per request, so the setting is back to $WALK_BATCH. Run the scan again.")
            }
            throw e
        }
    }

    private var bigBatchWaits = 0

    /** Waits out Telegram rate limits and tries again. */
    private suspend fun retrying(call: suspend () -> JsonObject): JsonObject {
        while (true) {
            try {
                return call().also { speedUp() }
            } catch (e: TdError) {
                val wait = e.retryAfter ?: throw e
                val me = rd()
                me.calm = true
                slowDown()
                me.pause = minOf(maxPause, me.pause * 1.5)
                // The time left counts down once a second, so the status shows how long is really left.
                for (left in wait downTo 1) {
                    show(ScanProgress("Telegram rate limit, ${left}s left", null))
                    delay(1.seconds)
                }
            }
        }
    }

    companion object {
        const val WALK_BATCH = 100
        const val MAX_BATCH = 500
        const val AUTO_RPM = 50L
    }
}
