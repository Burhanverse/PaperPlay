package io.max.paperplay.core.app

import io.max.paperplay.core.library.Song
import io.max.paperplay.core.metadata.EmbeddedTags

/**
 * Songs that are files in a music folder on this device ([LocalFolders]), not Telegram posts. They sit in the library under chat
 * [LOCAL_CHAT_ID], which no Telegram chat has, with remote id [LOCAL_REMOTE] and unique id `local:<path>`, and play from the file.
 * They never leave the device: LAN and Telegram sync, duplicate deletes and Telegram lookups leave them out.
 */
const val LOCAL_CHAT_ID = 0L
const val LOCAL_REMOTE = "local"
private const val LOCAL_PREFIX = "local:"

fun isLocalSong(s: Song) = s.remote_id == LOCAL_REMOTE

/** The file of a local song. */
fun localSongPath(s: Song): String {
    check(isLocalSong(s)) { "not a local song: ${s.unique_id}" }
    return s.unique_id.removePrefix(LOCAL_PREFIX)
}

/** How a file is told apart from the same file posted to Telegram: name in lower case and size (as the upload queue does). */
fun fileKey(name: String, size: Long) = "${name.lowercase()}|$size"

fun fileNameOf(path: String) = path.substringAfterLast('/').substringAfterLast('\\')

/** A stable positive message id for [path] (FNV-1a, 63 bits), so its row keeps its key across scans. */
internal fun localMessageId(path: String): Long {
    var h = -0x340d631b7bdddcdbL
    for (c in path) { h = h xor c.code.toLong(); h *= 0x100000001b3L }
    return (h and Long.MAX_VALUE).coerceAtLeast(1L)
}

private val mimeByExt = mapOf(
    "mp3" to "audio/mpeg", "flac" to "audio/flac", "m4a" to "audio/mp4", "m4b" to "audio/mp4", "mp4" to "audio/mp4", "aac" to "audio/aac",
    "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/opus", "wav" to "audio/wav", "wma" to "audio/x-ms-wma",
    "aiff" to "audio/aiff", "aif" to "audio/aiff", "aifc" to "audio/aiff", "wv" to "audio/x-wavpack", "mka" to "audio/x-matroska",
    "webm" to "audio/webm", "ape" to "audio/x-ape",
)

/** The library row of the file at [path]: its own tags first, else the name ("Artist - Title.mp3"). */
fun localSongRow(path: String, size: Long, modifiedMs: Long, tags: EmbeddedTags?, seconds: Int, coverPath: String?): Song {
    val name = fileNameOf(path)
    val (nameArtist, nameTitle) = parseFileName(name)
    return Song(
        chat_id = LOCAL_CHAT_ID, message_id = localMessageId(path), unique_id = LOCAL_PREFIX + path, remote_id = LOCAL_REMOTE,
        title = tags?.title ?: nameTitle, artist = tags?.artist ?: tags?.albumArtist ?: nameArtist, album = tags?.album.orEmpty(),
        duration_sec = seconds.toLong(), size = size, mime = mimeByExt[name.substringAfterLast('.', "").lowercase()] ?: "audio/mpeg",
        file_name = name, date = modifiedMs / 1000, cover_path = coverPath, release_id = null, cover_url = null, genre = tags?.genre,
        year = tags?.year?.toLong(), metadata_source = null, favorite = false, cover_hi_res = false, user_edited = false, enrich_state = 0,
        lyrics = null, cached_bytes = 0, last_played_at = null, pinned = false, tags_at = 0, favorite_at = 0, cover_at = 0,
        instrumental = false, mood_scanned_at = 0, plays = 0, skips = 0, topic_id = null, sample_rate = null, bit_depth = null, codec = null,
    )
}

/** One folder as a scan saw it: [files] are (path, size); [readable] is false when the folder itself is not there (a card or drive out). */
data class FolderListing(val path: String, val readable: Boolean, val files: List<Pair<String, Long>>)

/**
 * What a folder scan changes in the library.
 * [add]: files to add as local songs. [remove]: local songs whose file is gone, or whose folder left the list.
 * [handOver]: local songs now posted to Telegram (same name and size), each with its Telegram row, which takes over its plays, favorite
 * and playlists. [files]: every file of every folder by [fileKey], so a Telegram song with the same file plays from it.
 */
class LocalPlan(
    val add: List<Pair<String, Long>>,
    val remove: List<Song>,
    val handOver: List<Pair<Song, Song>>,
    val files: Map<String, String>,
)

/**
 * Pure: compares [folders] with the library [rows]. A file whose song is already in the library from Telegram is not added (it plays from
 * the file anyway, see [LocalPlan.files]). Songs of a folder that cannot be read now stay, so a drive that is out does not empty them.
 */
fun planLocalSongs(folders: List<FolderListing>, rows: List<Song>): LocalPlan {
    val local = rows.filter(::isLocalSong)
    val telegram = HashMap<String, Song>()
    for (s in rows) if (!isLocalSong(s)) telegram.putIfAbsent(fileKey(s.file_name, s.size), s)
    val files = HashMap<String, String>()
    val onDisk = HashSet<String>()
    for (f in folders) for ((p, size) in f.files) { files.putIfAbsent(fileKey(fileNameOf(p), size), p); onDisk += p }
    val have = local.mapTo(HashSet()) { localSongPath(it) }
    val add = folders.flatMap { it.files }.filter { (p, size) -> p !in have && fileKey(fileNameOf(p), size) !in telegram }.distinctBy { it.first }
    val handOver = ArrayList<Pair<Song, Song>>()
    val remove = ArrayList<Song>()
    for (s in local) {
        val path = localSongPath(s)
        val tg = telegram[fileKey(s.file_name, s.size)]
        val folder = folders.firstOrNull { inFolder(path, it.path) }
        when {
            tg != null -> handOver += s to tg
            folder == null -> remove += s
            folder.readable && path !in onDisk -> remove += s
        }
    }
    return LocalPlan(add, remove, handOver, files)
}

/** True when [path] is directly in [folder] (not in a subfolder), as [LocalFolders] reads them. */
private fun inFolder(path: String, folder: String): Boolean {
    val parent = path.substring(0, maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\')).coerceAtLeast(0))
    return parent.trimEnd('/', '\\').equals(folder.trimEnd('/', '\\'), ignoreCase = true)
}

/** [from]'s listening record on [to]: plays and skips add up, the later last play counts. Favorite and playlists move with the library's own call. */
fun takeOverListening(from: Song, to: Song): Song = to.copy(
    plays = to.plays + from.plays,
    skips = to.skips + from.skips,
    last_played_at = listOfNotNull(to.last_played_at, from.last_played_at).maxOrNull(),
)

/** Bytes of a file on this device; [localFile] tells readers the whole song is here. */
class FileStreamSource(private val path: String) : io.max.paperplay.player.StreamSource {
    override val size: Long = fileLength(path).also { require(it >= 0) { "file is gone: $path" } }
    override val localFile: String get() = path
    override fun read(offset: Long, length: Int): ByteArray = if (offset >= size) ByteArray(0) else readRange(path, offset, minOf(length.toLong(), size - offset).toInt())
}
