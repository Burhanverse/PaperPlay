package io.max.paperplay.core.app

import io.max.paperplay.core.db.LibraryDatabase
import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.core.dupes.findDuplicates
import io.max.paperplay.core.library.LibraryRepo
import io.max.paperplay.core.library.Song
import io.max.paperplay.core.library.allSongsNow
import io.max.paperplay.core.sync.SnapshotStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Songs in music folders join the library, play from the file and never leave the device. */
class LocalSongsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = File.createTempFile("localsongs", "").apply { delete(); mkdirs() }

    @AfterTest
    fun tearDown() { scope.cancel(); dir.deleteRecursively() }

    private fun tgSong(n: Long, fileName: String, size: Long) = Song(
        chat_id = -1001234567890L, message_id = n * MESSAGE_ID_STEP, unique_id = "u$n", remote_id = "remote$n", title = "Track $n", artist = "Artist",
        album = "", duration_sec = 180L, size = size, mime = "audio/mpeg", file_name = fileName, date = n, cover_path = null, release_id = null,
        cover_url = null, genre = null, year = null, metadata_source = null, favorite = false, cover_hi_res = false, user_edited = false,
        enrich_state = 0, lyrics = null, cached_bytes = 0, last_played_at = null, pinned = false, tags_at = 0, favorite_at = 0, cover_at = 0,
        instrumental = false, mood_scanned_at = 0, plays = 0, skips = 0, topic_id = null, sample_rate = null, bit_depth = null, codec = null,
    )

    private fun local(path: String, size: Long) = localSongRow(path, size, 0L, null, 0, null)

    @Test
    fun newFilesAreAddedUnlessTelegramHasThem() {
        val plan = planLocalSongs(
            listOf(FolderListing("/m", true, listOf("/m/A - One.mp3" to 10L, "/m/Two.flac" to 20L))),
            listOf(tgSong(1, "two.flac", 20L)),
        )
        assertEquals(listOf("/m/A - One.mp3"), plan.add.map { it.first })
        assertEquals("/m/Two.flac", plan.files[fileKey("two.flac", 20L)])
    }

    @Test
    fun goneFilesLeaveButAFolderThatIsOutKeepsItsSongs() {
        val rows = listOf(local("/m/gone.mp3", 10L), local("/card/kept.mp3", 10L), local("/old/dropped.mp3", 10L))
        val plan = planLocalSongs(listOf(FolderListing("/m", true, emptyList()), FolderListing("/card", false, emptyList())), rows)
        assertEquals(setOf("/m/gone.mp3", "/old/dropped.mp3"), plan.remove.map { localSongPath(it) }.toSet())
        assertTrue(plan.add.isEmpty())
    }

    @Test
    fun aFolderSongPostedToTelegramHandsOver() {
        val l = local("/m/One.mp3", 10L)
        val tg = tgSong(1, "one.mp3", 10L)
        val plan = planLocalSongs(listOf(FolderListing("/m", true, listOf("/m/One.mp3" to 10L))), listOf(l, tg))
        assertEquals(listOf(l to tg), plan.handOver)
        assertTrue(plan.remove.isEmpty() && plan.add.isEmpty())
    }

    @Test
    fun aRowIsNamedFromTheFileAndKeepsItsKey() {
        val r = local("C:\\Music\\01 - Artist - Song.mp3", 5L)
        assertEquals("Artist" to "Song", r.artist to r.title)
        assertEquals(LOCAL_CHAT_ID, r.chat_id)
        assertEquals("C:\\Music\\01 - Artist - Song.mp3", localSongPath(r))
        assertEquals(r.message_id, local("C:\\Music\\01 - Artist - Song.mp3", 9L).message_id)
        assertTrue(r.message_id > 0)
    }

    private fun library(): LibraryRepository {
        var now = 1_000L
        return LibraryRepository(LibraryRepo(LibraryDatabase(libraryDriver())) { ++now }) { ++now }
    }

    private fun folders(repo: LibraryRepository): LocalFolders {
        val prefs = HashMap<String, String>()
        val uploader = Uploader(scope, { null }, prefs::get, { emptySet() })
        return LocalFolders(prefs::get, { k, v -> prefs[k] = v }, uploader, { null }, { "Main" }, repo, { _, _ -> null })
    }

    @Test
    fun folderSongsJoinPlayFromTheFileAndStayOffSyncAndDuplicates(): Unit = runBlocking {
        val repo = library()
        val f = File(dir, "Artist - Song.mp3").apply { writeBytes(ByteArray(4096) { it.toByte() }) }
        val lf = folders(repo)
        lf.add(dir.path)
        assertEquals(1, lf.refreshLibrary())
        val row = repo.repo.db.allSongsNow().single()
        assertTrue(isLocalSong(row))
        assertEquals("Song", row.title)

        // Plays from the file, with no Telegram client at all.
        val item = TrackResolver({ null }, TdStreamSource.DEFAULT_WINDOW_SECONDS, localFile = lf::fileFor).resolve(row)
        assertEquals(f.path, item.source!!.localFile)
        assertEquals(4096, item.source!!.read(0, 10_000).size)

        // Not sent to another device, and never offered for deletion as a repeat.
        repo.replaceSong(row.copy(favorite = true, plays = 3))
        assertTrue(SnapshotStore(repo).build().state.songs.isEmpty())
        assertTrue(findDuplicates(listOf(row, row.copy(message_id = 7, unique_id = "local:/other/x.mp3")), emptyList(), TestRules).isEmpty())
    }

    @Test
    fun anUploadedFolderSongHandsItsPlaysAndPlaylistsToThePost(): Unit = runBlocking {
        val repo = library()
        File(dir, "Song.mp3").writeBytes(ByteArray(4096))
        val lf = folders(repo)
        lf.add(dir.path)
        lf.refreshLibrary()
        val row = repo.repo.db.allSongsNow().single()
        repo.replaceSong(row.copy(plays = 4, last_played_at = 500L, favorite = true))
        val list = repo.createPlaylist("Mine")
        repo.addToPlaylist(list, row)

        val tg = tgSong(1, "Song.mp3", 4096L).copy(plays = 1, last_played_at = 200L)
        repo.repo.db.songsQueries.insertSong(tg)
        repo.invalidate()
        lf.refreshLibrary()

        val after = repo.repo.db.allSongsNow().single()
        assertEquals("u1", after.unique_id)
        assertEquals(5L, after.plays)
        assertEquals(500L, after.last_played_at)
        assertTrue(after.favorite)
        assertEquals(listOf("u1"), repo.playlistSongs(list).first().map { it.unique_id })
        // The post's song still plays from the folder file.
        assertTrue(TrackResolver({ null }, TdStreamSource.DEFAULT_WINDOW_SECONDS, localFile = lf::fileFor).isOnDevice(after))
    }

    @Test
    fun aFolderSongIsNeverDeletedAsAPost(): Unit = runBlocking {
        val r = local("/m/x.mp3", 10L)
        val q = io.max.paperplay.core.dupes.DeleteQueue(
            scope, object : io.max.paperplay.core.dupes.TdCaller {
                override suspend fun call(request: kotlinx.serialization.json.JsonObject, timeout: kotlin.time.Duration) = error("no Telegram")
            },
            io.max.paperplay.core.dupes.BotDeleter { _, _ -> error("no Telegram") },
            object : io.max.paperplay.core.dupes.AccountDeleter {
                override val isLoggedIn = false
                override suspend fun deleteBatch(chatId: Long, ids: List<Long>): List<Long> = ids
            },
            object : io.max.paperplay.core.dupes.DeleteStore {
                override suspend fun postCopiesOf(uniqueId: String) = emptyList<io.max.paperplay.core.library.PostCopy>()
                override suspend fun removePost(chatId: Long, messageId: Long) = error("must not remove")
                override suspend fun moveReferences(from: Song, to: Song) = Unit
                override suspend fun markSongGone(uniqueId: String) = error("must not record")
                override suspend fun markSongKeyGone(key: String) = error("must not record")
                override fun announceChange() = Unit
            },
            TestRules, { -100L },
        )
        val e = runCatching { q.deleteSong(r) }.exceptionOrNull()
        assertTrue(e?.message?.contains("music folder") == true, "got $e")
    }

    private object TestRules : io.max.paperplay.core.dupes.SongRules {
        override fun format(s: Song) = s.file_name.substringAfterLast('.')
        override fun isLossless(format: String) = format == "flac"
        override fun compareQuality(a: Song, b: Song) = 0
        override fun comparableTitle(s: Song) = s.title.lowercase()
        override fun comparableArtist(s: Song) = s.artist.lowercase()
    }
}
