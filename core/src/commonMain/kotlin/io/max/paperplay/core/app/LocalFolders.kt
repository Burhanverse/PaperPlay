package io.max.paperplay.core.app

import io.max.paperplay.core.library.allSongsNow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A music folder the owner chose. Only the songs directly in it count; a subfolder is its own entry or is left alone. */
data class LocalFolder(val path: String, val sync: Boolean)

/** Songs found by a scan of one folder. */
data class FolderScan(val path: String, val songs: List<String>, val fresh: Int)

/**
 * Folders on this device that the owner picked, one by one. Nothing outside them is ever read, and nothing inside
 * their subfolders either (call recordings and the like), unless that subfolder was added too. A folder with
 * [LocalFolder.sync] on sends songs that are new to Telegram, through the upload queue, to the main chat.
 *
 * Stored in the library prefs (`local_folders`, `local_seen`) so it follows the library, not the app install.
 */
class LocalFolders(
    private val pref: (String) -> String?,
    private val setPref: (String, String) -> Unit,
    private val uploader: Uploader,
    private val mainChat: () -> Long?,
    private val mainTitle: () -> String,
    private val library: LibraryRepository,
    /** Writes a cover found inside a file, as `CoverService.writeCoverFile` does; returns its path. */
    private val saveCover: (String, ByteArray) -> String?,
) {
    /** Every file of every folder by [fileKey], from the last [refreshLibrary]: a Telegram song with the same file plays from it. */
    @kotlin.concurrent.Volatile
    var files: Map<String, String> = emptyMap()
        private set

    /** The file of [song] in a folder, by name and size, or null. */
    fun fileFor(song: io.max.paperplay.core.library.Song): String? = files[fileKey(song.file_name, song.size)]

    fun list(): List<LocalFolder> = runCatching {
        Json.parseToJsonElement(pref(FOLDERS) ?: "[]").jsonArray.map {
            val o = it.jsonObject
            LocalFolder(o.getValue("path").jsonPrimitive.content, o["sync"]?.jsonPrimitive?.booleanOrNull == true)
        }
    }.getOrDefault(emptyList())

    private fun save(list: List<LocalFolder>) = setPref(
        FOLDERS,
        JsonArray(list.map { JsonObject(mapOf("path" to JsonPrimitive(it.path), "sync" to JsonPrimitive(it.sync))) }).toString(),
    )

    /** Adds [path]. Syncing starts off: the owner turns it on per folder. Returns false when it was there already. */
    fun add(path: String): Boolean {
        // A whole drive keeps its slash: "C:" alone means the folder a program is in.
        val clean = path.trim().trimEnd('/', '\\').let { if (it.length == 2 && it[1] == ':') "$it\\" else it }
        if (clean.isEmpty()) return false
        val now = list()
        if (now.any { it.path.equals(clean, ignoreCase = true) }) return false
        save(now + LocalFolder(clean, sync = false))
        return true
    }

    fun remove(path: String) = save(list().filter { it.path != path })

    fun setSync(path: String, on: Boolean) = save(list().map { if (it.path == path) it.copy(sync = on) else it })

    private fun seen(): Set<String> = runCatching {
        Json.parseToJsonElement(pref(SEEN) ?: "[]").jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }.toSet()
    }.getOrDefault(emptySet())

    private fun keyOf(path: String) = "$path|${fileLength(path)}"

    /** Audio files directly in [folder], not in its subfolders. */
    fun songsIn(folder: String): List<String> = listFiles(folder)
        .filter { it.substringAfterLast('.', "").lowercase() in audioExtensions && fileLength(it) > 0 }
        .sorted()

    /** What is in each folder and how many songs were not sent yet. Reads names only, no file contents. */
    fun scan(): List<FolderScan> {
        val seen = seen()
        return list().map { f ->
            val songs = songsIn(f.path)
            FolderScan(f.path, songs, songs.count { keyOf(it) !in seen })
        }
    }

    /**
     * Queues the new songs of every folder with sync on. Returns how many were queued, or -1 when there is no main
     * chat to send them to. Songs already in the library (same name and size) are skipped by the upload queue.
     */
    fun syncNow(): Int {
        val chat = mainChat() ?: return -1
        val seen = seen().toMutableSet()
        var queued = 0
        var changed = false
        for (f in list().filter { it.sync }) {
            // A file changed in the last minute may still be copying; it is taken on a later round, at its full size.
            val settled = System.currentTimeMillis() - 60_000L
            val fresh = songsIn(f.path).filter { keyOf(it) !in seen && java.io.File(it).lastModified() < settled }
            if (fresh.isEmpty()) continue
            queued += uploader.enqueue(fresh, chat, mainTitle()).queued
            fresh.forEach { seen += keyOf(it) }
            changed = true
        }
        // Written only when something was queued: this runs every 2 minutes and the list is large.
        if (changed) setPref(SEEN, JsonArray(seen.map { JsonPrimitive(it) }).toString())
        return queued
    }

    /**
     * Brings the library in step with the folders: new files become local songs (tags and cover read from the file), files that are
     * gone leave, and a local song that was since posted to Telegram hands its plays, favorite and playlists to the post's song.
     * Reads names and sizes only, except the start of each new file. Returns how many songs were added.
     */
    fun refreshLibrary(): Int = synchronized(refreshing) { refreshLocked() }

    // Two refreshes at once (the timer and the folders page) would hand the same plays over twice.
    private val refreshing = Any()

    private fun refreshLocked(): Int {
        val folders = list().map { f ->
            val readable = java.io.File(f.path).isDirectory
            FolderListing(f.path, readable, if (readable) songsIn(f.path).map { it to fileLength(it) } else emptyList())
        }
        // Nothing changed in the folders or the library since the last look: the library is not read again (this runs every 2 minutes).
        val seen = folders.hashCode() * 31 + library.changes.value.hashCode()
        if (seen == lastLook) return 0
        lastLook = seen
        val plan = planLocalSongs(folders, library.repo.db.allSongsNow())
        files = plan.files
        if (plan.add.isEmpty() && plan.remove.isEmpty() && plan.handOver.isEmpty()) return 0
        // The files are read before the transaction, so the library is not held while a slow card is read.
        val rows = plan.add.mapNotNull { (path, size) -> runCatching { rowOf(path, size) }.getOrNull() }
        library.batch {
            for (r in rows) library.repo.db.songsQueries.insertSong(r)
            for ((from, to) in plan.handOver) {
                library.repo.moveReferences(from, to)
                library.repo.db.enrichQueries.replaceSong(takeOverListening(from, library.repo.db.songsQueries.song(to.chat_id, to.message_id).executeAsOneOrNull() ?: to))
                library.repo.db.songsQueries.deleteSong(from.chat_id, from.message_id)
            }
            for (s in plan.remove) library.repo.db.songsQueries.deleteSong(s.chat_id, s.message_id)
        }
        io.max.paperplay.player.PlayLog.log(
            "folders", "Library: ${rows.size} songs added from folders, ${plan.remove.size} gone, ${plan.handOver.size} now in Telegram",
        )
        return rows.size
    }

    @kotlin.concurrent.Volatile
    private var lastLook = 0

    private fun rowOf(path: String, size: Long): io.max.paperplay.core.library.Song {
        val src = io.max.paperplay.core.metadata.TagSource(size) { off, n -> readRange(path, off, n) }
        val tags = runCatching { io.max.paperplay.core.metadata.readEmbeddedTags(src) }.getOrNull()
        val seconds = runCatching { io.max.paperplay.core.metadata.readDurationSeconds(src) }.getOrDefault(0)
        val cover = tags?.cover?.let { saveCover(path, it) }
        return localSongRow(path, size, java.io.File(path).lastModified(), tags, seconds, cover)
    }

    private companion object {
        const val FOLDERS = "local_folders"
        const val SEEN = "local_seen"
    }
}
