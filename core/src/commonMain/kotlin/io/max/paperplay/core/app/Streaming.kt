package io.max.paperplay.core.app

import io.max.paperplay.core.library.Song
import io.max.paperplay.core.telegram.TdClient
import io.max.paperplay.core.telegram.TdError
import io.max.paperplay.core.telegram.request
import io.max.paperplay.player.PlayLog
import io.max.paperplay.player.QueueItem
import io.max.paperplay.player.StreamSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Serves byte ranges of a song out of TDLib's local file. Already-downloaded files are read
 * directly from disk with zero download requests. Otherwise, reads request a sliding byte
 * window sized to the track's own bitrate and the player's read demand (`limit > 0`) rather
 * than downloading the entire file at once, and pause/skip cancel active non-pinned downloads.
 */
class TdStreamSource(
    private val td: () -> TdClient?,
    val song: Song,
    private val windowSeconds: Long = DEFAULT_WINDOW_SECONDS,
    /** Other clients to try when [td] has none or cannot read the post: the other bots, then the account. */
    private val others: () -> List<TdClient> = { emptyList() },
    /** Told when a client other than the first found the post, with that client and the file's remote id, so the library can remember the owner. */
    private val claimed: (TdClient, String) -> Unit = { _, _ -> },
) : StreamSource {
    override val size: Long get() = song.size

    override val localFile: String? get() = if (completed && path.isNotEmpty()) path else null

    /** Downloads the whole file (not a sliding window) and is not cancelled on pause: the song playing and the next two. */
    @Volatile var whole = false

    @Volatile private var fileId = 0
    @Volatile private var path = ""
    @Volatile private var completed = false
    /** The whole file is on this device. */
    val isCompleted: Boolean get() = completed
    @Volatile private var requestedUntil = 0L
    @Volatile private var paused = false
    @Volatile private var prefix = 0L
    @Volatile private var active = true
    @Volatile private var progressTick = 0L
    @Volatile private var lastSize = 0L
    @Volatile private var block: Block? = null
    private val progress = Channel<Unit>(Channel.CONFLATED)

    private class Block(val start: Long, val data: ByteArray)

    /** TDLib file ids do not outlive a session, so the file is looked up through its message (with offline fallback). */
    /** The client that last found this song's post; every later call (downloads, cancel) goes through it. */
    @Volatile private var chosen: TdClient? = null

    /** Who fetches this song now ("bot 123", "account"), and why the last lookup failed; for Song info > Saved data. */
    val fetcher: String? get() = chosen?.who ?: td()?.who
    @Volatile var lastProblem: String? = null
        private set
    /** The user (a bot, for uploads) that sent the post, from the last successful getMessage. */
    @Volatile private var lastSender: Long? = null

    private suspend fun client(): TdClient = chosen ?: td() ?: throw TdError(0, "Not logged in")

    @Volatile private var loggedFile = false

    private fun applyFile(file: JsonObject) {
        if (!loggedFile) {
            loggedFile = true
            val tgSize = file.long("size") ?: 0L
            val expected = file.long("expected_size") ?: 0L
            val l = file.obj("local")
            PlayLog.log(
                "file",
                "\"${song.title}\" by ${song.artist}: stored size=${song.size} telegram size=$tgSize expected=$expected duration=${song.duration_sec}s " +
                    "downloaded=${l?.long("downloaded_size")} prefix=${l?.long("downloaded_prefix_size")} done=${(l?.get("is_downloading_completed") as? JsonPrimitive)?.booleanOrNull} " +
                    (if (tgSize > 0 && tgSize != song.size) "SIZE MISMATCH stored vs telegram " else "") + "msg=${song.chat_id}/${song.message_id} remote=${song.remote_id.take(12)}",
            )
        }
        file.long("id")?.toInt()?.let { if (it != 0) fileId = it }
        val local = file.obj("local")
        local?.str("path")?.takeIf { it.isNotEmpty() }?.let { path = it }
        if ((local?.get("is_downloading_completed") as? JsonPrimitive)?.booleanOrNull == true) {
            completed = true
            requestedUntil = song.size
        }
        local?.long("downloaded_prefix_size")?.let { prefix = it }
        local?.long("downloaded_size")?.let { if (it != lastSize) { lastSize = it; progressTick++ } }
        (local?.get("is_downloading_active") as? JsonPrimitive)?.booleanOrNull?.let { active = it }
        progress.trySend(Unit)
    }

    /** Updates cached file state from the `updateFile` events of [from]; another client's files have the same numbers but are other files. */
    fun onFileUpdate(from: TdClient, file: JsonObject) {
        if ((chosen ?: td()) !== from) return
        val uid = file.obj("remote")?.str("unique_id")
        val id = file.long("id")?.toInt() ?: 0
        if (uid == song.unique_id || (fileId != 0 && id == fileId)) {
            applyFile(file)
        }
    }

    /** Looks the file up (getMessage, falling back to getRemoteFile when offline); a deleted post throws 404. */
    suspend fun resolve() {
        if (fileId != 0 && (completed || path.isNotEmpty())) return
        val primary = chosen ?: td()
        // A song added through an account has no file id a bot could use, but a bot that sits in the chat can read the post itself.
        val candidates = (listOfNotNull(primary) + others()).distinct()
        if (candidates.isEmpty()) throw TdError(0, "Not logged in")
        var first: TdError? = null
        val where = "\"${song.title}\" post ${song.chat_id}/${song.message_id} remote ${song.remote_id.take(24)}"
        for (found in candidates) {
            var c = found
            var file = try { lookup(c, own = c === primary) } catch (e: TdError) {
                DebugLog.log("song", "$where: ${c.who} could not get it: ${e.code} ${e.message}")
                if (first == null) first = e; continue
            }
            DebugLog.log("song", "$where: found by ${c.who}")
            // A bot cannot read posts another bot sent, so the bot that sent it is the one to fetch it. The library had some of
            // @SOMGGG_BOT's posts under the main bot, which got 404 for them, so they played only through the account.
            val sender = lastSender?.let { s -> others().firstOrNull { it.who == "bot $s" } }
            if (sender != null && sender !== c) {
                runCatching { lookup(sender, own = false) }.onSuccess { c = sender; file = it; DebugLog.log("song", "$where: taken by ${c.who}, which sent it") }
                    .onFailure { DebugLog.log("song", "$where: sender ${sender.who} could not get it: ${it.message}") }
            }
            if (c !== primary) {
                chosen = c
                file.obj("remote")?.str("id")?.takeIf { it.isNotEmpty() }?.let { runCatching { claimed(c, it) } }
            }
            lastProblem = null
            applyFile(file)
            if (fileId == 0) throw TdError(0, "No file id")
            return
        }
        lastProblem = "${first?.code ?: 0} ${first?.message ?: "Song not found"} (tried ${candidates.joinToString { it.who }})"
        throw first ?: TdError(0, "Song not found")
    }

    /** The file of this song as [c] sees it: through the message, else (offline) through its remote id. */
    private suspend fun lookup(c: TdClient, own: Boolean): JsonObject = try {
        lastSender = null
        val get = request("getMessage") {
            put("chat_id", song.chat_id)
            put("message_id", song.message_id)
        }
        val message = try { c.call(get) } catch (e: TdError) {
            // A bot's TDLib knows a group only after it has seen it; extra bots said "Chat not found" for the main chat until then.
            val group = -song.chat_id - 1_000_000_000_000L
            if (e.code != 400 || !e.message.contains("chat not found", ignoreCase = true) || group <= 0) throw e
            c.call(request("createSupergroupChat") { put("supergroup_id", group); put("force", false) })
            c.call(get)
        }
        val sender = message.obj("sender_id")
        lastSender = sender?.long("user_id")
        DebugLog.log("song", "\"${song.title}\" post ${song.message_id shr 20} was sent by " +
            (sender?.let { it.long("user_id")?.let { u -> "user $u" } ?: it.long("chat_id")?.let { ch -> "chat $ch" } } ?: "unknown") +
            " (as ${c.who} sees it)")
        fileOfMessage(message) ?: throw TdError(404, "Message holds no audio")
    } catch (e: TdError) {
        // Only the owner can use the saved file id, and not after a 404: getRemoteFile still answers (it is local), but the download
        // never starts (seen 30 Nov on Love Me Harder: "Download stalled" forever). The other bots and the account try instead.
        if (e.code == 404 || !own || song.remote_id.isEmpty() || song.remote_id == ACCOUNT_REMOTE) throw e
        // A file id is tied to one bot. When it is not valid for this one Telegram says "Wrong padding" or the like, which hides
        // the real reason; the first error (message not found, chat not found) is the one worth showing.
        try {
            c.call(request("getRemoteFile") { put("remote_file_id", song.remote_id) })
        } catch (second: TdError) {
            throw TdError(e.code, e.message)
        }
    }

    private fun windowBytes(offset: Long, length: Int): Long {
        val remaining = (song.size - offset).coerceAtLeast(0L)
        if (remaining <= 0L || song.pinned || whole || song.size <= WHOLE_FILE_BYTES) return 0L
        val demand = maxOf(length.toLong(), 1L)
        val fromBitrate = if (song.duration_sec > 0 && song.size > 0) {
            ((song.size + song.duration_sec - 1) / song.duration_sec) * windowSeconds
        } else {
            demand * UNKNOWN_DURATION_MULTIPLIER
        }
        return minOf(remaining, maxOf(demand, fromBitrate))
    }

    private suspend fun requestDownload(offset: Long, limit: Long, priority: Int): JsonObject {
        val r = client().call(request("downloadFile") {
            put("file_id", fileId)
            put("priority", priority)
            put("offset", offset)
            put("limit", limit)
            put("synchronous", false)
        })
        applyFile(r)
        requestedUntil = if (limit <= 0L) song.size else minOf(song.size, maxOf(requestedUntil, offset + limit))
        return r
    }

    private suspend fun requestWindow(offset: Long, length: Int, priority: Int): JsonObject =
        requestDownload(offset, windowBytes(offset, length), priority)

    /** Starts fetching the opening sliding window when the song is not already downloaded. */
    suspend fun prefetch() {
        resolve()
        if (completed) return
        val window = windowBytes(0L, 0)
        val have = prefix
        if (!song.pinned && !whole && window > 0L && have >= window) return
        paused = false
        val limit = if (song.pinned || whole) 0L else maxOf(0L, window - have)
        requestDownload(have, limit, PREFETCH_PRIORITY)
    }

    /**
     * The first bytes of the song's file as downloaded so far, or null when none are on this device yet. Reads
     * what playback fetched; it starts no download of its own.
     */
    suspend fun head(maxBytes: Int = HEAD_BYTES): ByteArray? {
        if (fileId == 0 || path.isEmpty()) return null
        val have = if (completed) song.size else prefix
        if (have < 64 * 1024 && have < song.size) return null
        return readRange(path, 0, minOf(have, maxBytes.toLong()).toInt()).takeIf { it.isNotEmpty() }
    }

    /** Stops any active download for non-pinned songs. Partial bytes stay on disk. */
    suspend fun cancel() {
        if (whole) return
        paused = true
        requestedUntil = 0L
        if (fileId == 0 || completed || song.pinned) return
        runCatching { client().call(request("cancelDownloadFile") { put("file_id", fileId); put("only_if_pending", false) }) }
    }

    override fun read(offset: Long, length: Int): ByteArray = runBlocking { readAt(offset, length) }

    /** Bytes available from [offset] on disk: from the cached prefix when possible, else one TDLib lookup. */
    private suspend fun availableAt(offset: Long): Long {
        if (completed) return (song.size - offset).coerceAtLeast(0L)
        val p = prefix
        if (offset < p) return p - offset
        if (fileId == 0) return 0L
        return client().call(request("getFileDownloadedPrefixSize") {
            put("file_id", fileId)
            put("offset", offset)
        }).long("size") ?: 0L
    }

    /** Serves [want] bytes at [offset] from the read-ahead block, refilling it in 256 KB blocks from disk. */
    private fun serve(offset: Long, want: Int, available: Long): ByteArray? {
        val b = block
        if (b != null && offset >= b.start && offset + want <= b.start + b.data.size) {
            return b.data.copyOfRange((offset - b.start).toInt(), (offset - b.start).toInt() + want)
        }
        if (available <= 0 || path.isEmpty()) return null
        val n = minOf(available, maxOf(want.toLong(), BLOCK_BYTES.toLong()), song.size - offset).toInt()
        // TDLib moves a finished download out of its temp folder, so the path seen while it downloaded can vanish near the end. Forget it and ask TDLib for the new one.
        val bytes = try {
            readRange(path, offset, n)
        } catch (e: Exception) {
            PlayLog.log("file", "\"${song.title}\": file moved or gone at $path (${e.message}); asking TDLib for the new path")
            path = ""
            block = null
            return null
        }
        if (bytes.isEmpty()) {
            // An empty read of a file that should hold these bytes: the file was replaced or cut; ask TDLib for the current path.
            path = ""
            block = null
            return null
        }
        block = Block(offset, bytes)
        return if (bytes.size <= want) bytes else bytes.copyOf(want)
    }

    private suspend fun readAt(offset: Long, length: Int): ByteArray {
        val end = minOf(song.size, offset + length)
        if (offset < 0 || offset >= end) {
            PlayLog.log("file", "\"${song.title}\": read at $offset is past the end ($end of stored size ${song.size}), returning nothing")
            return ByteArray(0)
        }
        resolve()
        val want = (end - offset).toInt()
        val c = client()
        var avail = availableAt(offset)
        if (avail > 0) {
            val bytes = serve(offset, minOf(want.toLong(), avail).toInt(), avail)
            if (bytes != null) {
                val bufferedEnd = offset + avail
                if (!completed && !paused && !song.pinned && bufferedEnd < song.size &&
                    bufferedEnd >= requestedUntil - want && avail <= want * 2L
                ) {
                    runCatching { requestWindow(bufferedEnd, length, READ_PRIORITY) }
                }
                return bytes
            }
            if (completed) completed = false
        }

        paused = false
        var file = requestWindow(offset, length, READ_PRIORITY)
        var progressAt = TimeSource.Monotonic.markNow()
        while (true) {
            avail = availableAt(offset)
            if (avail > 0) {
                if (path.isEmpty()) requestWindow(offset, length, READ_PRIORITY)
                if (path.isNotEmpty()) {
                    val bytes = serve(offset, minOf(want.toLong(), avail).toInt(), avail)
                    if (bytes != null) return bytes
                }
            }
            if (progressAt.elapsedNow() > STALL) {
                PlayLog.log("file", "\"${song.title}\": download stalled at byte $offset (prefix=$prefix, active=$active, requestedUntil=$requestedUntil)")
                throw TdError(0, "Download stalled. Check your connection.")
            }
            val before = progressTick
            withTimeoutOrNull(1000.milliseconds) { progress.receive() }
            if (progressTick != before) progressAt = TimeSource.Monotonic.markNow()
            if (!completed && !paused && !active) {
                requestWindow(offset, length, READ_PRIORITY)
            }
        }
    }

    companion object {
        const val DEFAULT_WINDOW_SECONDS = 40L
        private const val WHOLE_FILE_BYTES = 30L * 1024 * 1024
        private const val BLOCK_BYTES = 256 * 1024
        private val STALL = 20.seconds
        private const val HEAD_BYTES = 256 * 1024
        private const val UNKNOWN_DURATION_MULTIPLIER = 8L
        private const val READ_PRIORITY = 32
        private const val PREFETCH_PRIORITY = 16
    }
}

/**
 * Turns songs into lazy [QueueItem]s backed by [TdStreamSource]s created only when opened,
 * keeping active downloads strictly to the current playback window.
 */
/**
 * Songs whose posts the bot cannot read (for example posted by another bot) are added to the library through the
 * owner's account and carry this value as their remote id. They are streamed with the account's TDLib client.
 */
const val ACCOUNT_REMOTE = "account"

/**
 * Songs only an extra bot can read (another bot posted them as itself, so the main bot never sees them) carry the bot's id in
 * front of their remote id: `bot:<id>:<remote id>`. They are played, downloaded and given covers through that bot's client.
 */
const val BOT_REMOTE_PREFIX = "bot:"

fun botRemote(botId: Long, remote: String) = "$BOT_REMOTE_PREFIX$botId:$remote"

/** The bot that owns a song with this remote id, or null for the main bot, the account and the rest. */
fun botOwnerOf(remote: String): Long? =
    if (remote.startsWith(BOT_REMOTE_PREFIX)) remote.removePrefix(BOT_REMOTE_PREFIX).substringBefore(':').toLongOrNull() else null

/**
 * After bot [newMainId] became the main bot in place of [oldMainId]: its songs lose their owner prefix (the main bot's songs have none)
 * and the old main bot's songs get one. Songs of other bots, of the account and streamed ones stay as they are.
 */
fun swapMainOwner(driver: app.cash.sqldelight.db.SqlDriver, newMainId: Long, oldMainId: Long) {
    val newPrefix = "$BOT_REMOTE_PREFIX$newMainId:"
    driver.execute(
        null,
        "UPDATE songs SET remote_id = CASE " +
            "WHEN substr(remote_id, 1, ?) = ? THEN substr(remote_id, ?) " +
            "WHEN substr(remote_id, 1, ?) <> ? AND remote_id NOT IN (?, ?, '') THEN ? || remote_id " +
            "ELSE remote_id END",
        8,
    ) {
        bindLong(0, newPrefix.length.toLong()); bindString(1, newPrefix); bindLong(2, newPrefix.length + 1L)
        bindLong(3, BOT_REMOTE_PREFIX.length.toLong()); bindString(4, BOT_REMOTE_PREFIX)
        bindString(5, ACCOUNT_REMOTE); bindString(6, NETPLAY_REMOTE); bindString(7, "$BOT_REMOTE_PREFIX$oldMainId:")
    }
}

/** The real remote file id, without the owner prefix. */
fun plainRemote(remote: String): String = if (botOwnerOf(remote) != null) remote.removePrefix(BOT_REMOTE_PREFIX).substringAfter(':') else remote

/** Remote id of songs streamed from a network play host: not in the library, so not counted as listens. */
const val NETPLAY_REMOTE = "netplay"

class TrackResolver(
    private val td: () -> TdClient?,
    val windowSeconds: Long,
    private val accountTd: () -> TdClient? = { null },
    /** The client of an extra bot by its id, for songs only that bot can read. */
    private val botTd: (Long) -> TdClient? = { null },
    /** Every bot that is running, the main one first: they read the posts of songs that were added through an account. */
    private val botClients: () -> List<TdClient> = { emptyList() },
    /** A bot turned out to own an account song: its new remote id (`bot:<id>:<file id>`, or the plain file id for the main bot) is for the library to keep. */
    private val onClaim: (Song, TdClient, String) -> Unit = { _, _, _ -> },
    /** The song's file in a music folder on this device, when there is one: it plays from there and nothing is downloaded. */
    private val localFile: (Song) -> String? = { null },
) {
    constructor(td: () -> TdClient?) : this(td, TdStreamSource.DEFAULT_WINDOW_SECONDS)
    constructor(td: () -> TdClient?, accountTd: () -> TdClient?) : this(td, TdStreamSource.DEFAULT_WINDOW_SECONDS, accountTd)
    private val sources = MutableStateFlow<Map<String, TdStreamSource>>(emptyMap())

    private fun sourceOf(song: Song): TdStreamSource {
        sources.value[song.unique_id]?.let { return it }
        val owner = botOwnerOf(song.remote_id)
        val client: () -> TdClient? = when {
            song.remote_id == ACCOUNT_REMOTE -> accountTd
            owner != null -> ({ botTd(owner) ?: td() })
            else -> td
        }
        // When the owner cannot read the post (Telegram says 404 to a bot for some posts), the other bots and then the account try.
        val others: () -> List<TdClient> =
            if (song.remote_id == ACCOUNT_REMOTE) botClients else ({ botClients() + listOfNotNull(accountTd()) })
        val fresh = TdStreamSource(
            client, if (owner != null) song.copy(remote_id = plainRemote(song.remote_id)) else song, windowSeconds, others,
            claimed = { c, rid -> onClaim(song, c, rid) },
        )
        sources.update { it + (song.unique_id to (it[song.unique_id] ?: fresh)) }
        return sources.value.getValue(song.unique_id)
    }

    /** Byte sources of songs that do not come from TDLib (network play streams), by unique id. */
    private val external = MutableStateFlow<Map<String, StreamSource>>(emptyMap())

    fun setExternalSource(uniqueId: String, source: StreamSource?) =
        external.update { if (source == null) it - uniqueId else it + (uniqueId to source) }

    /** Creates a lazy [QueueItem]; no TDLib calls or stream sources are created until opened. */
    fun resolve(song: Song) = QueueItem(
        uri = "tg-${song.unique_id}",
        title = song.title,
        artist = song.artist,
        artworkUri = song.cover_path,
        sourceFactory = { external.value[song.unique_id] ?: fileOf(song)?.let(::FileStreamSource) ?: sourceOf(song) },
    )

    /** The file [song] plays from on this device, if it is there now. A folder song whose file is gone fails here, it has no post to fall back to. */
    private fun fileOf(song: Song): String? {
        if (isLocalSong(song)) return localSongPath(song)
        return localFile(song)?.takeIf { fileLength(it) == song.size }
    }

    /** True when [song] plays from a file on this device and needs no download. */
    fun isOnDevice(song: Song) = fileOf(song)?.let { fileLength(it) > 0 } == true

    /** Looks up the file so playback can start without a round trip. */
    suspend fun warm(song: Song) {
        if (song.unique_id in external.value || fileOf(song) != null) return
        sourceOf(song).resolve()
    }

    /** The start of [song]'s file, once playback has fetched it; see [TdStreamSource.head]. */
    suspend fun headOf(song: Song): ByteArray? = sources.value[song.unique_id]?.head()

    /** Who fetches [song] and why its last lookup failed, when it was tried this run. */
    fun fetchInfo(song: Song): Pair<String?, String?> = sources.value[song.unique_id]?.let { it.fetcher to it.lastProblem } ?: (null to null)

    @Volatile private var wholeIds: Set<String> = emptySet()

    /** The song playing now (first of [fullyDownload]); other songs wait for it to be on the device before they download. */
    @Volatile private var playingId: String? = null

    /**
     * Waits until the playing song is fully downloaded, unless [id] is that song. Downloading the next songs at the same time split the
     * bandwidth: on 29 Nov a 204 MB FLAC got 2 MB in a minute while the next two got 16 MB, starved, and restarted with no sound.
     */
    internal suspend fun awaitPlayingDone(id: String) {
        while (true) {
            val cur = playingId ?: return
            if (cur == id) return
            val src = sources.value[cur] ?: return
            if (src.isCompleted) return
            kotlinx.coroutines.delay(1_000)
        }
    }

    /**
     * Downloads [songs] (the one playing and the next two) in full, ahead of time, so a seek anywhere in them is instant. They keep
     * downloading when paused; a song that leaves the list goes back to the sliding window.
     */
    suspend fun fullyDownload(songs: List<Song>) {
        val ids = songs.map { it.unique_id }.toSet()
        // Songs that left the group stop being whole.
        sources.value.filterKeys { it !in ids }.values.forEach { it.whole = false }
        wholeIds = ids
        playingId = songs.firstOrNull()?.unique_id
        val srcs = songs.filter { it.unique_id !in external.value && fileOf(it) == null }.map { s -> sourceOf(s).also { it.whole = true } }
        for (src in srcs) {
            awaitPlayingDone(src.song.unique_id)
            runCatching { src.prefetch() }
        }
    }

    /** Keeps active downloads strictly to [current] and [next] (or pauses all when not playing). */
    suspend fun window(current: Song?, next: Song?, playing: Boolean = true, previous: Song? = null) {
        val keep = setOfNotNull(current?.unique_id, next?.unique_id, previous?.unique_id) + wholeIds
        val stale = sources.value.filterKeys { it !in keep }
        if (stale.isNotEmpty()) {
            sources.update { it - stale.keys }
            stale.values.forEach { it.cancel() }
        }
        if (!playing) pauseAll()
    }

    /** Prefetches the opening sliding window of [song] when it is not already downloaded. */
    suspend fun prefetch(song: Song) {
        if (song.unique_id in external.value || fileOf(song) != null) return
        awaitPlayingDone(song.unique_id)
        sourceOf(song).prefetch()
    }

    /** Cancels all active non-pinned downloads (e.g., on pause or stop). */
    suspend fun pauseAll() {
        sources.value.values.forEach { it.cancel() }
    }

    /** Updates active stream sources when TDLib emits `updateFile`. */
    fun onFileUpdate(from: TdClient, file: JsonObject) {
        sources.value.values.forEach { it.onFileUpdate(from, file) }
    }

    /** Unique ids currently held by active stream sources (protected from cache eviction). */
    fun activeIds(): Set<String> = sources.value.keys

    private var idsFor: List<Song>? = null
    private var ids: Set<String> = emptySet()

    private fun idsOf(songs: List<Song>): Set<String> {
        if (idsFor === songs) return ids
        return songs.mapTo(HashSet(songs.size * 2)) { it.unique_id }.also { ids = it; idsFor = songs }
    }

    /** Cancels and forgets sources for songs not in [songs], e.g. after the queue changed. */
    suspend fun retain(songs: List<Song>) {
        if (sources.value.isEmpty()) return
        val ids = idsOf(songs)
        val gone = sources.value.filterKeys { it !in ids }
        sources.update { it - gone.keys }
        gone.values.forEach { it.cancel() }
    }
}
