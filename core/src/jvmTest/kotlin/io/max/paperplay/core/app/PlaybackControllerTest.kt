package io.max.paperplay.core.app

import io.max.paperplay.core.db.LibraryDatabase
import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.core.library.LibraryRepo
import io.max.paperplay.core.library.Song
import io.max.paperplay.core.recs.SmartPick
import io.max.paperplay.core.recs.SmartPickKind
import io.max.paperplay.core.recs.SmartShuffleMode
import io.max.paperplay.player.PlayerEngine
import io.max.paperplay.player.PlayerState
import io.max.paperplay.player.QueueItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakePlayerEngine : PlayerEngine {
    val mutableState = MutableStateFlow(PlayerState.Idle)
    val mutablePositionMs = MutableStateFlow(0L)
    val mutableDurationMs = MutableStateFlow(0L)
    val mutableBufferedMs = MutableStateFlow(0L)
    val mutableCurrentIndex = MutableStateFlow(-1)

    override val state: StateFlow<PlayerState> = mutableState
    override val positionMs: StateFlow<Long> = mutablePositionMs
    override val durationMs: StateFlow<Long> = mutableDurationMs
    override val bufferedMs: StateFlow<Long> = mutableBufferedMs
    override val currentIndex: StateFlow<Int> = mutableCurrentIndex

    var lastQueue: List<QueueItem> = emptyList()
    var lastStartIndex: Int = -1
    var lastStartPositionMs: Long = 0L
    @Volatile var playCalls = 0
    var pauseCalls = 0
    var lastEqualizer: List<Float>? = emptyList()
    var released = false

    override val queueSize: Int get() = lastQueue.size

    override fun setQueue(items: List<QueueItem>, startIndex: Int) {
        setQueue(items, startIndex, 0L, playWhenReady = true)
    }

    override fun setQueue(items: List<QueueItem>, startIndex: Int, startPositionMs: Long) {
        setQueue(items, startIndex, startPositionMs, playWhenReady = true)
    }

    override fun setQueue(items: List<QueueItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
        setQueueCalls++
        lastQueue = items
        lastStartIndex = startIndex
        lastStartPositionMs = startPositionMs
        mutableCurrentIndex.value = if (items.isEmpty()) -1 else startIndex
        mutablePositionMs.value = if (items.isEmpty()) 0L else startPositionMs
        mutableState.value = when {
            items.isEmpty() -> PlayerState.Idle
            playWhenReady -> PlayerState.Playing
            else -> PlayerState.Paused
        }
    }

    override fun replaceUpcoming(fromIndex: Int, items: List<QueueItem>): Boolean {
        val cur = mutableCurrentIndex.value
        if (lastQueue.isEmpty() || cur !in lastQueue.indices || fromIndex <= cur || fromIndex > lastQueue.size) return false
        lastQueue = lastQueue.take(fromIndex) + items
        return true
    }

    override fun removeUpcoming(index: Int): Boolean {
        val cur = mutableCurrentIndex.value
        if (lastQueue.isEmpty() || cur !in lastQueue.indices || index <= cur || index !in lastQueue.indices) return false
        lastQueue = lastQueue.toMutableList().also { it.removeAt(index) }
        return true
    }

    val updatedItems: MutableList<Pair<Int, QueueItem>> = java.util.Collections.synchronizedList(ArrayList())
    var setQueueCalls = 0

    override fun updateItem(index: Int, item: QueueItem) {
        updatedItems += index to item
    }

    override fun insertAfter(afterIndex: Int, items: List<QueueItem>): Boolean {
        val cur = mutableCurrentIndex.value
        if (lastQueue.isEmpty() || cur !in lastQueue.indices || afterIndex < cur || afterIndex !in lastQueue.indices || items.isEmpty()) return false
        lastQueue = lastQueue.toMutableList().also { it.addAll(afterIndex + 1, items) }
        return true
    }

    override fun play() {
        playCalls++
        if (lastQueue.isNotEmpty()) mutableState.value = PlayerState.Playing
    }

    override fun pause() {
        pauseCalls++
        mutableState.value = PlayerState.Paused
    }

    override fun next() {
        nextCalls++
        if (mutableCurrentIndex.value + 1 < lastQueue.size) mutableCurrentIndex.value += 1
    }

    override fun previous() {
        if (mutableCurrentIndex.value > 0) mutableCurrentIndex.value -= 1
    }

    override fun seek(positionMs: Long) {
        mutablePositionMs.value = positionMs
    }

    val volumes = java.util.concurrent.CopyOnWriteArrayList<Float>()
    override fun setVolume(volume: Float) { volumes.add(volume) }

    var canCrossfade = true
    /** How long the next song takes to open on the engine's other player. */
    @Volatile var crossfadeOpenMs = 0L
    val crossfades = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, Int>>()
    @Volatile var nextCalls = 0
    @Volatile var crossfadeStarts = 0

    /** Like the real engines: the next song starts on the other player and the engine moves to it by itself; a press meanwhile wins. */
    override suspend fun crossfadeToNext(fadeMs: Long, readyWithinMs: Long, onStart: () -> Unit): Boolean {
        val from = mutableCurrentIndex.value
        crossfades.add(fadeMs to from)
        kotlinx.coroutines.delay(crossfadeOpenMs)
        if (!canCrossfade || mutableCurrentIndex.value != from || from + 1 >= lastQueue.size) return false
        onStart()
        crossfadeStarts++
        mutableCurrentIndex.value = from + 1
        mutablePositionMs.value = 0
        return true
    }

    override fun setEqualizer(gainsDb: List<Float>?) {
        lastEqualizer = gainsDb
    }

    override fun release() {
        released = true
    }
}

class PlaybackControllerTest {
    @Test
    fun rewindGoesBackToTheSongPlayedBeforeEvenInAShuffledQueue() = runBlocking {
        var clock = 10_000L
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = (1L..6L).map { song(it) }
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope, clock = { clock })
        try {
            controller.setQueue(songs, startIndex = 0)
            await { engine.lastQueue.size == 6 && engine.mutableCurrentIndex.value == 0 }
            controller.playIndex(4)
            await { engine.mutableCurrentIndex.value == 4 && controller.nowPlayingStatic.value.song?.unique_id == "u5" }
            controller.playIndex(2)
            await { engine.mutableCurrentIndex.value == 2 && controller.nowPlayingStatic.value.song?.unique_id == "u3" }

            // Rewind twice: first restarts u3, the second goes to u5, the song played before it (not to u2 next to it in the queue).
            controller.previous()
            delay(150)
            clock += 1_000
            controller.previous()
            await { controller.nowPlayingStatic.value.song?.unique_id == "u5" }
            // And once more back: u1.
            clock += 10_000
            controller.previous()
            delay(150)
            clock += 1_000
            controller.previous()
            await { controller.nowPlayingStatic.value.song?.unique_id == "u1" }
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    /** Rewind's music borrows the player: the queue, song, place and pause come back as they were, and nothing borrowed is recorded. */
    @Test
    fun borrowedPlaybackGivesBackTheQueueAsItWasAndRecordsNothing() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val mine = (1L..4L).map { song(it) }
        val rewind = (5L..6L).map { song(it) }
        (mine + rewind).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.setQueue(mine, startIndex = 2)
            await { engine.mutableCurrentIndex.value == 2 && controller.nowPlayingStatic.value.song?.unique_id == "u3" }
            engine.mutablePositionMs.value = 61_000L
            controller.pause()
            await { engine.mutableState.value == PlayerState.Paused }

            controller.borrow(rewind, startMs = 40_000L)
            await { controller.nowPlayingStatic.value.song?.unique_id == "u5" }
            assertEquals(40_000L, engine.lastStartPositionMs)
            assertEquals(PlayerState.Playing, engine.mutableState.value)
            // Heard for a while, then the next borrowed song: none of it may reach the history.
            for (step in 1..12) controller.recordPositionSample(40_000L + step * 4_000L)
            controller.playIndex(1)
            await { controller.nowPlayingStatic.value.song?.unique_id == "u6" }

            controller.giveBack()
            await { controller.nowPlayingStatic.value.song?.unique_id == "u3" }
            assertEquals(listOf("u1", "u2", "u3", "u4"), controller.nowPlayingStatic.value.queue.map { it.unique_id })
            assertEquals(2, engine.lastStartIndex)
            assertEquals(61_000L, engine.lastStartPositionMs)
            assertEquals(PlayerState.Paused, engine.mutableState.value)
            assertTrue(!controller.privateSession)
            delay(200)
            val heard = db.miscQueries.listenRows(null).executeAsList().map { it.track_key }.toSet()
            assertTrue("u5" !in heard && "u6" !in heard, "borrowed songs were recorded: $heard")
            assertTrue(db.songsQueries.allSongs().executeAsList().filter { it.unique_id in setOf("u5", "u6") }.all { it.last_played_at == null }, "borrowed songs went on Recently played")
            assertEquals("u1,u2,u3,u4", repo.pref("session_queue"))
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    /** A song chosen while the player is lent ends the loan: it keeps playing after giveBack, and the borrowed song is still not recorded. */
    @Test
    fun aSongChosenDuringALoanStaysAfterGiveBack() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val all = (1L..6L).map { song(it) }
        all.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.setQueue(all.take(2), startIndex = 0)
            await { controller.nowPlayingStatic.value.song?.unique_id == "u1" }
            controller.borrow(all.subList(4, 6), startMs = 0L)
            await { controller.nowPlayingStatic.value.song?.unique_id == "u5" }
            for (step in 1..12) controller.recordPositionSample(step * 4_000L)
            controller.setQueue(all.subList(2, 4), startIndex = 1)
            await { controller.nowPlayingStatic.value.song?.unique_id == "u4" }
            assertTrue(!controller.privateSession)
            controller.giveBack()
            delay(300)
            assertEquals(listOf("u3", "u4"), controller.nowPlayingStatic.value.queue.map { it.unique_id })
            assertEquals("u4", controller.nowPlayingStatic.value.song?.unique_id)
            val heard = db.miscQueries.listenRows(null).executeAsList().map { it.track_key }.toSet()
            assertTrue("u5" !in heard, "borrowed song was recorded: $heard")
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    /** An edited song (song info, a new cover) reaches the engine, so the notification matches the player screen; playback is left alone. */
    @Test
    fun editedQueuedSongsReachTheEngineWithoutANewQueue() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = (1L..3L).map { song(it) }
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.setQueue(songs, 0)
            await { engine.lastQueue.size == 3 }
            val queues = engine.setQueueCalls
            val edited = songs[1].copy(artist = "Lee Kyung Sik", cover_path = "/covers/c_new.jpg")
            controller.refreshFrom(songs.associateBy { it.unique_id } + (edited.unique_id to edited))
            await { engine.updatedItems.isNotEmpty() }
            delay(100)
            assertEquals(listOf(1), engine.updatedItems.map { it.first })
            assertEquals("Lee Kyung Sik", engine.updatedItems.single().second.artist)
            assertEquals("/covers/c_new.jpg", engine.updatedItems.single().second.artworkUri)
            assertEquals(queues, engine.setQueueCalls)
            assertEquals("Lee Kyung Sik", controller.nowPlayingStatic.value.queue[1].artist)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun aNewQueueAtTheSameIndexIsANewSong() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = (1L..4L).map { song(it) }
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        val heard = java.util.Collections.synchronizedList(ArrayList<Pair<String, Long>>())
        controller.onListened = { s, ms -> heard += s.unique_id to ms }
        try {
            controller.setQueue(songs.take(2), 0)
            await { engine.lastQueue.size == 2 && controller.nowPlayingStatic.value.song?.unique_id == "u1" }
            delay(150)
            for (t in 1L..6L) { engine.mutablePositionMs.value = t * 500; delay(20) }
            // Another list, also from its first song.
            controller.setQueue(songs.drop(2), 0)
            await { engine.lastQueue.firstOrNull()?.uri == "tg-u3" }
            await { heard.isNotEmpty() }
            assertEquals("u1", heard.single().first)
            delay(150)
            for (t in 1L..6L) { engine.mutablePositionMs.value = t * 500; delay(20) }
            controller.setQueue(songs.take(1), 0)
            await { heard.size == 2 }
            assertEquals("u3", heard[1].first)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun aSongWhosePostIsDeletedLeavesTheQueueAndTheNextOnePlays() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = (1L..4L).map { song(it) }
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.isDeleted = { it.unique_id == "u2" }
        try {
            controller.setQueue(songs, startIndex = 1)
            await { engine.mutableCurrentIndex.value == 1 && controller.nowPlayingStatic.value.song?.unique_id == "u2" }
            engine.mutableState.value = PlayerState.Error
            await { engine.lastQueue.map { it.uri } == listOf("tg-u1", "tg-u3", "tg-u4") && controller.nowPlayingStatic.value.song?.unique_id == "u3" }
            // Paused by hand: the deleted song leaves, the next one does not start.
            controller.isDeleted = { it.unique_id == "u3" }
            controller.pause()
            delay(400)
            val plays = engine.playCalls
            engine.mutableState.value = PlayerState.Error
            await { engine.lastQueue.map { it.uri } == listOf("tg-u1", "tg-u4") }
            delay(150)
            assertEquals(plays, engine.playCalls)
            controller.isDeleted = { it.unique_id == "u2" }
            // A failure for any other reason leaves the queue alone.
            delay(150)
            engine.mutableState.value = PlayerState.Error
            delay(300)
            assertEquals(2, engine.lastQueue.size)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun pickingFromTheQueueKeepsItsOrderEvenWithShuffleOn() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = (1L..8L).map { song(it) }
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.setShuffle(true)
            await { controller.nowPlayingStatic.value.shuffle }
            controller.setQueue(songs, startIndex = 2)
            await { engine.lastQueue.size == 8 && engine.mutableCurrentIndex.value == 0 }
            val order = engine.lastQueue.map { it.uri }

            controller.playIndex(5)
            await { engine.mutableCurrentIndex.value == 5 }
            // The same queue, in the same order, with the picked song playing.
            assertEquals(order, engine.lastQueue.map { it.uri })

            // Turning shuffle off still gives the list as it was made, not the shuffled one.
            controller.setShuffle(false)
            await { engine.lastQueue.map { it.uri } == songs.map { "tg-${it.unique_id}" } }
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun pauseAndPlayFadeButAFreshStartDoesNot() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = (1L..2L).map { song(it) }
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.setVolume(0.8f)
            controller.setQueue(songs, startIndex = 0)
            await { engine.lastQueue.size == 2 && engine.mutableState.value == PlayerState.Playing }
            // A song starting fresh is not faded: nothing but the set volume went to the engine.
            assertTrue(engine.volumes.all { it == 0.8f })

            engine.volumes.clear()
            controller.pause()
            await { engine.mutableState.value == PlayerState.Paused }
            // Faded down to silence before it paused, then the volume is back.
            assertTrue(engine.volumes.size >= 5)
            assertTrue(engine.volumes.any { it < 0.1f })
            await { engine.volumes.lastOrNull() == 0.8f }

            engine.volumes.clear()
            controller.play()
            await { engine.volumes.lastOrNull() == 0.8f && engine.volumes.size >= 5 }
            assertEquals(0f, engine.volumes.first())
            assertTrue(engine.volumes.zipWithNext().all { (a, b) -> b >= a })
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun rewindRestartsTheSongAndAGoesBackOnlyOnASecondQuickPress() = runBlocking {
        var clock = 10_000L
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = (1L..3L).map { song(it) }
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope, clock = { clock })
        try {
            controller.setQueue(songs, startIndex = 1)
            await { engine.lastQueue.size == 3 && engine.mutableCurrentIndex.value == 1 }

            // One press: the same song again from the start.
            engine.mutablePositionMs.value = 90_000L
            controller.previous()
            await { engine.mutablePositionMs.value == 0L }
            assertEquals(1, engine.mutableCurrentIndex.value)

            // Much later, one press again: still the same song.
            clock += 10_000
            engine.mutablePositionMs.value = 30_000L
            controller.previous()
            await { engine.mutablePositionMs.value == 0L }
            assertEquals(1, engine.mutableCurrentIndex.value)

            // A second press within the window: the song before it.
            clock += 1_000
            controller.previous()
            await { engine.mutableCurrentIndex.value == 0 }

            // First song of the list: every press restarts it, never goes anywhere.
            engine.mutablePositionMs.value = 50_000L
            clock += 20_000
            controller.previous()
            await { engine.mutablePositionMs.value == 0L }
            engine.mutablePositionMs.value = 5_000L
            clock += 500
            controller.previous()
            await { engine.mutablePositionMs.value == 0L }
            assertEquals(0, engine.mutableCurrentIndex.value)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    private fun song(id: Long) = Song(
        1L, id, "u$id", "r$id", "Title $id", "Artist", "Album", 200, 10_000, "audio/flac", "t$id.flac", id,
        null, null, null, null, null, null, false, false, false, 0, null, 0, null, false, 0, 0, 0, false, 0, 0, 0,
        null, null, null, null,
    )

    private suspend fun await(cond: () -> Boolean) {
        withTimeout(5_000) {
            while (!cond()) delay(10)
        }
    }

    private suspend fun <T> StateFlow<T>.awaitValue(pred: (T) -> Boolean): T =
        withTimeout(5_000) { first(pred) }

    private fun albumSong(id: Long, album: String) = song(id).copy(album = album)

    @Test
    fun aSongEndingByItselfCrossfadesIntoTheNext() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = listOf(albumSong(1, "One"), albumSong(2, "Two"), albumSong(3, "Two"))
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.crossfadeMs = 2_000
            controller.setQueue(songs, startIndex = 0)
            await { engine.mutableCurrentIndex.value == 0 && engine.mutableState.value == PlayerState.Playing }
            engine.mutableDurationMs.value = 200_000
            engine.mutablePositionMs.value = 100_000
            delay(100)
            assertTrue(engine.crossfades.isEmpty(), "not yet: the end is far")
            engine.mutablePositionMs.value = 200_000 - 2_000 - 800 - 100
            await { engine.mutableCurrentIndex.value == 1 }
            assertEquals(listOf(2_000L to 0), engine.crossfades.toList())
            // The engine moved to the next song by itself (on its other player); the controller did not skip, which would cut the
            // old song off or start a second copy of it.
            assertEquals(1, engine.crossfadeStarts)
            assertEquals(0, engine.nextCalls)

            // Song 2 into song 3: the same album in order stays gapless.
            engine.mutablePositionMs.value = 0
            delay(50)
            engine.mutablePositionMs.value = 200_000 - 2_000 - 800 - 100
            delay(300)
            assertEquals(1, engine.crossfades.size)
            assertEquals(1, engine.mutableCurrentIndex.value)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun aSkipCutsStraightToTheNextSong() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = (1L..3L).map { albumSong(it, "A$it") }
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.setQueue(songs, startIndex = 0)
            await { engine.mutableCurrentIndex.value == 0 && engine.mutableState.value == PlayerState.Playing }
            controller.next()
            await { engine.mutableCurrentIndex.value == 1 }
            assertTrue(engine.crossfades.isEmpty(), "crossfade is off by default")

            // Crossfade on: a press still changes song at once, with no second player keeping the old song going.
            controller.crossfadeMs = 12_000
            controller.next()
            await { engine.mutableCurrentIndex.value == 2 }
            delay(200)
            assertTrue(engine.crossfades.isEmpty(), "a skip does not blend")
            assertEquals(2, engine.nextCalls)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun aNextSongNotReadyInTimeLeavesThePlainChange() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = (1L..2L).map { albumSong(it, "A$it") }
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine().apply { canCrossfade = false }
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.crossfadeMs = 2_000
            controller.setQueue(songs, startIndex = 0)
            await { engine.mutableCurrentIndex.value == 0 && engine.mutableState.value == PlayerState.Playing }
            engine.mutableDurationMs.value = 200_000
            engine.mutablePositionMs.value = 200_000 - 2_000 - 800 - 100
            await { engine.crossfades.size == 1 }
            delay(200)
            // Nothing changed: the song plays on and ends the usual way; the controller does not skip either.
            assertEquals(0, engine.mutableCurrentIndex.value)
            assertEquals(0, engine.nextCalls)
            // Tried once per song, not on every position tick.
            engine.mutablePositionMs.value = 200_000 - 2_000
            delay(200)
            assertEquals(1, engine.crossfades.size)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun aPressWhileTheNextSongOpensIsNotHeldUp() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val songs = (1L..3L).map { albumSong(it, "A$it") }
        songs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine().apply { crossfadeOpenMs = 3_000 }
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.crossfadeMs = 2_000
            controller.setQueue(songs, startIndex = 0)
            await { engine.mutableCurrentIndex.value == 0 && engine.mutableState.value == PlayerState.Playing }
            engine.mutableDurationMs.value = 200_000
            engine.mutablePositionMs.value = 200_000 - 2_000 - 800 - 100
            await { engine.crossfades.size == 1 }
            val t0 = System.currentTimeMillis()
            controller.next()
            await { engine.mutableCurrentIndex.value == 1 }
            assertTrue(System.currentTimeMillis() - t0 < 1_000, "the press waited for the crossfade")
            // The crossfade that was opening gives way to the press: no second move.
            delay(3_200)
            assertEquals(1, engine.mutableCurrentIndex.value)
            assertEquals(0, engine.crossfadeStarts)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun nowPlayingPropagatesBufferedMsAndHandlesRepeatOne() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val s1 = song(1)
        val s2 = song(2)
        db.songsQueries.insertSong(s1)
        db.songsQueries.insertSong(s2)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.setQueue(listOf(s1, s2), startIndex = 0)
            await { engine.lastQueue.size == 2 && controller.nowPlaying.value.song?.unique_id == "u1" }

            engine.mutableDurationMs.value = 200_000L
            engine.mutablePositionMs.value = 45_000L
            engine.mutableBufferedMs.value = 120_000L

            await {
                val np = controller.nowPlaying.value
                np.durationMs == 200_000L && np.positionMs == 45_000L && np.bufferedMs == 120_000L && np.isPlaying
            }

            controller.setRepeat(Repeat.ONE)
            val beforePlays = engine.playCalls
            engine.mutableState.value = PlayerState.Ended
            await { engine.playCalls > beforePlays }

            val gains = listOf(4f, 2f, 0f, -1f, 3f)
            controller.setEqualizer(gains)
            assertEquals(gains, engine.lastEqualizer)
            controller.setEqualizer(null)
            assertNull(engine.lastEqualizer)

            controller.release()
            assertTrue(engine.released)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun restoreSessionAndPlayResumesFromSavedPositionAndClampsNearEnd() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val s1 = song(1)
        val s2 = song(2) // duration_sec = 200 -> 200_000 ms
        db.songsQueries.insertSong(s1)
        db.songsQueries.insertSong(s2)

        repo.setPref("session_queue", "u1,u2")
        repo.setPref("session_index", "1")
        repo.setPref("session_pos", "45000")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val realEngine = FakePlayerEngine()
        val lazyEngine = io.max.paperplay.player.LazyPlayerEngine { realEngine }
        val controller = PlaybackController(lazyEngine, TrackResolver { null }, repo, scope)
        try {
            controller.restoreSession()
            await {
                val np = controller.nowPlaying.value
                np.song?.unique_id == "u2" && np.positionMs == 45_000L && !np.isPlaying
            }
            // Real engine is not created until Play is pressed.
            assertTrue(!lazyEngine.isCreated)

            controller.play()
            await {
                val np = controller.nowPlaying.value
                lazyEngine.isCreated && np.isPlaying && np.positionMs == 45_000L && realEngine.lastStartPositionMs == 45_000L
            }
            assertEquals(1, realEngine.lastStartIndex)
            assertEquals(45_000L, realEngine.lastStartPositionMs)
            assertEquals(45_000L, realEngine.mutablePositionMs.value)

            // Verify near-end position (>= durationMs - 2000) is clamped to 0 on saveSession().
            realEngine.mutableDurationMs.value = 200_000L
            realEngine.mutablePositionMs.value = 198_500L
            controller.pause()
            await { repo.pref("session_pos") == "0" }
            assertEquals("0", repo.pref("session_pos"))
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    private class FakeSmartBridge(private val pool: List<Song>) : SmartShuffleBridge {
        var enableCalls = 0
        var dismissCalls = mutableListOf<Pair<String, Boolean>>()
        var undoCalls = mutableListOf<Boolean>()
        var trackEndedCalls = mutableListOf<Triple<String, Boolean, Boolean>>() // uid, earlySkip, privateSession
        var refillCalls = 0
        var resetCalls = 0
        var lastMode: SmartShuffleMode = SmartShuffleMode.FLOW
        private var cursor = 0
        private var lastDismissed: Song? = null

        private fun nextPicks(count: Int, excludeIds: Set<String>, mode: SmartShuffleMode): List<SmartPick> {
            val out = ArrayList<SmartPick>(count)
            val kind = if (mode == SmartShuffleMode.REDISCOVERY) SmartPickKind.REDISCOVERY else SmartPickKind.FLOW
            var checked = 0
            while (out.size < count && checked < pool.size) {
                val cand = pool[cursor % pool.size]
                cursor++
                checked++
                if (cand.unique_id !in excludeIds && out.none { it.song.unique_id == cand.unique_id }) {
                    out += SmartPick(cand, kind)
                }
            }
            return out
        }

        override suspend fun onEnable(current: Song, mode: SmartShuffleMode, excludeIds: Set<String>, count: Int): List<SmartPick> {
            enableCalls++
            lastMode = mode
            return nextPicks(count, excludeIds, mode)
        }

        override suspend fun onTrackEnded(
            song: Song, heardMs: Long, durMs: Long, wasEarlySkip: Boolean, privateSession: Boolean,
            mode: SmartShuffleMode, anchor: Song?, needCount: Int, excludeIds: Set<String>,
        ): List<SmartPick>? {
            trackEndedCalls += Triple(song.unique_id, wasEarlySkip, privateSession)
            return if (wasEarlySkip && !privateSession) nextPicks(needCount, excludeIds, mode) else null
        }

        override suspend fun refill(anchor: Song, mode: SmartShuffleMode, needCount: Int, excludeIds: Set<String>): List<SmartPick> {
            refillCalls++
            return nextPicks(needCount, excludeIds, mode)
        }

        override suspend fun onDismiss(
            song: Song, privateSession: Boolean, mode: SmartShuffleMode, anchor: Song?, needCount: Int, excludeIds: Set<String>,
        ): List<SmartPick> {
            dismissCalls += song.unique_id to privateSession
            if (!privateSession) lastDismissed = song
            return nextPicks(needCount, excludeIds, mode)
        }

        override suspend fun onUndoDismiss(privateSession: Boolean): Song? {
            undoCalls += privateSession
            return if (privateSession) null else lastDismissed.also { lastDismissed = null }
        }

        override fun onResetSession() {
            resetCalls++
        }
    }

    @Test
    fun smartShuffleOverlayNeverChangesOriginalAndTurningOffRestoresExactOrder() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = (1L..4L).map { song(it) }
        val smartPool = (10L..30L).map { song(it) }
        (baseSongs + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val bridge = FakeSmartBridge(smartPool)
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 1)
            controller.nowPlayingStatic.awaitValue { it.queue.size == 4 && it.song?.unique_id == "u2" }

            controller.setShuffleMode(ShuffleMode.SMART)
            val npSmart = controller.nowPlayingStatic.awaitValue { np ->
                np.shuffleMode == ShuffleMode.SMART && np.queue.size > 4 && np.queueTags.drop(2).all { it != SmartPickKind.NONE }
            }
            assertEquals("u2", npSmart.song?.unique_id)
            assertEquals(listOf("u1", "u2"), npSmart.queue.take(2).map { it.unique_id })
            assertEquals(listOf(SmartPickKind.NONE, SmartPickKind.NONE), npSmart.queueTags.take(2))

            // Turning Smart Shuffle off removes only unplayed smart picks and restores exact original order without interrupting u2.
            controller.setShuffleMode(ShuffleMode.OFF)
            val npOff = controller.nowPlayingStatic.awaitValue { np ->
                np.shuffleMode == ShuffleMode.OFF && np.queue.map { it.unique_id } == listOf("u1", "u2", "u3", "u4")
            }
            assertEquals(1, npOff.index)
            assertEquals("u2", npOff.song?.unique_id)
            assertTrue(npOff.queueTags.all { it == SmartPickKind.NONE })
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartShufflePreservesUserPlayNextAndMovedSongsAcrossRepicks() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = (1L..3L).map { song(it) }
        val userNext = song(99L)
        val smartPool = (10L..30L).map { song(it) }
        (baseSongs + userNext + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val bridge = FakeSmartBridge(smartPool)
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.queue.size == 3 }
            controller.setShuffleMode(ShuffleMode.SMART)
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART && it.queue.size > 3 }

            // User adds a song with playNext -> must stay right after current even after mode switch / dismiss re-pick.
            controller.playNext(userNext)
            val afterPlayNext = controller.nowPlayingStatic.awaitValue { it.queue.getOrNull(1)?.unique_id == "u99" }

            // User moves a smart pick up -> becomes userPinned and survives re-pick.
            val movedId = afterPlayNext.queue[3].unique_id
            controller.moveInQueue(3, 2)
            controller.nowPlayingStatic.awaitValue { it.queue.getOrNull(2)?.unique_id == movedId }

            controller.setSmartShuffleMode(SmartShuffleMode.REDISCOVERY)
            val afterSwitch = controller.nowPlayingStatic.awaitValue { it.smartMode == SmartShuffleMode.REDISCOVERY && bridge.enableCalls >= 2 }

            val qIds = afterSwitch.queue.map { it.unique_id }
            assertEquals("u1", qIds[0])
            assertEquals("u99", qIds[1])
            assertEquals(movedId, qIds[2])
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartShuffleDismissAndUndoInvokeBridgeAndRestoreRow() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = listOf(song(1L))
        val smartPool = (10L..30L).map { song(it) }
        (baseSongs + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val bridge = FakeSmartBridge(smartPool)
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.queue.size == 1 }
            controller.setShuffleMode(ShuffleMode.SMART)
            val smartState = controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART && it.queue.size >= 6 }

            val upcomingBefore = smartState.queue.drop(1).map { it.unique_id }
            val tagsBefore = smartState.queueTags.drop(1)
            val dismissedId = upcomingBefore.first()
            controller.dismissSmartPick(1)
            controller.nowPlayingStatic.awaitValue { it.queue.getOrNull(1)?.unique_id != dismissedId && bridge.dismissCalls.size == 1 }
            assertEquals(dismissedId to false, bridge.dismissCalls.single())

            controller.undoDismissSmartPick()
            val restoredState = controller.nowPlayingStatic.awaitValue { it.queue.getOrNull(1)?.unique_id == dismissedId && bridge.undoCalls.size == 1 }
            assertEquals(false, bridge.undoCalls.single())
            assertEquals(upcomingBefore, restoredState.queue.drop(1).map { it.unique_id })
            assertEquals(tagsBefore, restoredState.queueTags.drop(1))
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartShuffleEarlySkipTriggersRepickWhileRewindDoesNot() = runBlocking {
        var clock = 10_000L
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = listOf(song(1L), song(2L))
        val smartPool = (10L..30L).map { song(it) }
        (baseSongs + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val bridge = FakeSmartBridge(smartPool)
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope, clock = { clock })
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.queue.size == 2 }
            controller.setShuffleMode(ShuffleMode.SMART)
            val initialSmart = controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART && it.queue.size >= 8 }
            controller.listeningSongId.awaitValue { it == "u1" }

            // Play 5s (< 30s early skip) deterministically and skip to next -> triggers onTrackEnded(wasEarlySkip = true) and re-picks.
            for (t in 1L..5L) controller.recordPositionSample(t * 1_000L)
            val oldUpcoming = initialSmart.queue.drop(2).map { it.unique_id }
            controller.next()
            controller.nowPlayingStatic.awaitValue { it.song?.unique_id != "u1" && it.queue.drop(2).map { s -> s.unique_id } != oldUpcoming }
            controller.awaitIdleForTest()
            assertTrue(bridge.trackEndedCalls.first().second, "expected wasEarlySkip=true")

            // Rewind back to u1: must NOT trigger onTrackEnded.
            val beforeRewindCount = bridge.trackEndedCalls.size
            controller.previous()
            controller.awaitIdleForTest()
            clock += 500
            controller.previous()
            controller.nowPlayingStatic.awaitValue { it.song?.unique_id == "u1" }
            controller.awaitIdleForTest()
            assertEquals(beforeRewindCount, bridge.trackEndedCalls.size)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartShufflePrivateSessionRecordsAndLearnsNothing() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = listOf(song(1L))
        val smartPool = (10L..30L).map { song(it) }
        (baseSongs + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val bridge = FakeSmartBridge(smartPool)
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        controller.privateSession = true
        val listened = mutableListOf<String>()
        controller.onListened = { s, _ -> listened += s.unique_id }
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.queue.size == 1 }
            controller.setShuffleMode(ShuffleMode.SMART)
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART && it.queue.size >= 6 }
            controller.listeningSongId.awaitValue { it == "u1" }

            for (t in 1L..5L) controller.recordPositionSample(t * 1_000L)
            controller.next()
            controller.listeningSongId.awaitValue { it != null && it != "u1" }
            controller.awaitIdleForTest()
            assertTrue(bridge.trackEndedCalls.single().third, "expected privateSession=true")
            assertTrue(listened.isEmpty(), "privateSession must not fire onListened")

            controller.dismissSmartPick(2)
            controller.awaitIdleForTest()
            assertEquals(true, bridge.dismissCalls.single().second)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartShuffleInterplayWithRegularShuffleRepeatModesAndQueueEnd() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = (1L..4L).map { song(it) }
        val smartPool = (10L..30L).map { song(it) }
        (baseSongs + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val bridge = FakeSmartBridge(smartPool)
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.queue.size == 4 }

            // Cycle OFF -> SHUFFLE -> SMART -> OFF
            controller.cycleShuffleMode()
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SHUFFLE && it.shuffle }
            controller.cycleShuffleMode()
            val smartState = controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART && it.queue.size > 4 }

            // Repeat.ONE replays current song without advancing or replacing.
            controller.setRepeat(Repeat.ONE)
            val playsBefore = engine.playCalls
            engine.mutableState.value = PlayerState.Ended
            // Polled: the replay can leave the shown state equal to what it was, so the flow need not emit again.
            withTimeout(5_000) { while (engine.playCalls <= playsBefore || !controller.nowPlayingStatic.value.isPlaying) kotlinx.coroutines.delay(10) }

            // Repeat.OFF at end of queue extends with Smart Shuffle picks instead of stopping.
            controller.setRepeat(Repeat.OFF)
            val lastIdx = smartState.queue.lastIndex
            controller.playIndex(lastIdx)
            controller.nowPlayingStatic.awaitValue { it.index == lastIdx }
            val sizeBeforeEnd = controller.nowPlayingStatic.value.queue.size
            engine.mutableState.value = PlayerState.Ended
            controller.nowPlayingStatic.awaitValue { it.queue.size > sizeBeforeEnd }

            controller.cycleShuffleMode()
            val offState = controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.OFF && !it.shuffle }
            // Active smart pick stays playing uninterrupted, followed by unplayed original songs u2, u3, u4.
            assertEquals(listOf("u2", "u3", "u4"), offState.queue.drop(1).map { it.unique_id })
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartShufflePersistsShuffleModeAndSmartModePrefs() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = (1L..3L).map { song(it) }
        baseSongs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        try {
            controller.setShuffleMode(ShuffleMode.SMART)
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART }
            controller.setSmartShuffleMode(SmartShuffleMode.REDISCOVERY)
            controller.awaitIdleForTest()
            assertEquals("smart", repo.pref("shuffle_mode"))
            assertEquals("rediscovery", repo.pref("smart_shuffle_mode"))

            // A new PlaybackController instance reads persisted prefs.
            val engine2 = FakePlayerEngine()
            val controller2 = PlaybackController(engine2, TrackResolver { null }, repo, scope)
            assertEquals(ShuffleMode.SMART, controller2.nowPlayingStatic.value.shuffleMode)
            assertEquals(SmartShuffleMode.REDISCOVERY, controller2.nowPlayingStatic.value.smartMode)
            controller2.release()
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartShuffleRefillsWhenUpcomingDropsBelowFive() = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = listOf(song(1L))
        val smartPool = (10L..40L).map { song(it) }
        (baseSongs + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = FakePlayerEngine()
        val bridge = FakeSmartBridge(smartPool)
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.queue.size == 1 }
            controller.setShuffleMode(ShuffleMode.SMART)
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART && it.queue.size == 9 }
            controller.listeningSongId.awaitValue { it == "u1" }

            // Simulate listening through u1 (>= 80% of 200s) deterministically so jumping to index 5 is not an early skip,
            // and only 3 smart picks remain ahead (< 5) -> automatic refill tops up back to 8 ahead.
            for (step in 1..40) controller.recordPositionSample(step * 4_500L)
            controller.playIndex(5)
            val refilled = controller.nowPlayingStatic.awaitValue { it.index == 5 && it.queue.size - 6 >= 8 }
            controller.awaitIdleForTest()
            assertTrue(bridge.refillCalls >= 1)
            assertTrue(refilled.queue.size - 6 >= 8)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartShufflePickAndRefillRunOffCallerThreadAndRespectCommandCancellation(): Unit = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = (1L..2L).map { song(it) }
        val smartPool = (10L..30L).map { song(it) }
        val otherSongs = (50L..52L).map { song(it) }
        (baseSongs + smartPool + otherSongs).forEach { db.songsQueries.insertSong(it) }

        val callerExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main") }
        val callerDispatcher = callerExecutor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + callerDispatcher)
        val engine = FakePlayerEngine()

        val observedThreads = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
        val enteredBlockedEnable = CompletableDeferred<Unit>()
        val gateEnable = CompletableDeferred<Unit>()
        val cancelledEnable = CompletableDeferred<Boolean>()
        var blockNextEnable = false

        val bridge = object : SmartShuffleBridge {
            override suspend fun onEnable(current: Song, mode: SmartShuffleMode, excludeIds: Set<String>, count: Int): List<SmartPick> {
                observedThreads += "onEnable" to Thread.currentThread().name
                if (blockNextEnable) {
                    blockNextEnable = false
                    enteredBlockedEnable.complete(Unit)
                    try {
                        gateEnable.await()
                    } catch (e: CancellationException) {
                        cancelledEnable.complete(true)
                        throw e
                    }
                }
                return smartPool.filter { it.unique_id !in excludeIds }.take(count).map { SmartPick(it, SmartPickKind.FLOW) }
            }

            override suspend fun onTrackEnded(
                song: Song, heardMs: Long, durMs: Long, wasEarlySkip: Boolean, privateSession: Boolean,
                mode: SmartShuffleMode, anchor: Song?, needCount: Int, excludeIds: Set<String>,
            ): List<SmartPick>? {
                observedThreads += "onTrackEnded" to Thread.currentThread().name
                return null
            }

            override suspend fun refill(anchor: Song, mode: SmartShuffleMode, needCount: Int, excludeIds: Set<String>): List<SmartPick> {
                observedThreads += "refill" to Thread.currentThread().name
                return smartPool.filter { it.unique_id !in excludeIds }.take(needCount).map { SmartPick(it, SmartPickKind.FLOW) }
            }

            override suspend fun onDismiss(
                song: Song, privateSession: Boolean, mode: SmartShuffleMode, anchor: Song?, needCount: Int, excludeIds: Set<String>,
            ): List<SmartPick> {
                observedThreads += "onDismiss" to Thread.currentThread().name
                return smartPool.filter { it.unique_id !in excludeIds }.take(needCount).map { SmartPick(it, SmartPickKind.FLOW) }
            }

            override suspend fun onUndoDismiss(privateSession: Boolean): Song? {
                observedThreads += "onUndoDismiss" to Thread.currentThread().name
                return null
            }

            override fun onResetSession() {}
        }

        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.queue.size == 2 }
            controller.setShuffleMode(ShuffleMode.SMART)
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART && it.queue.size >= 8 }
            controller.listeningSongId.awaitValue { it == "u1" }

            controller.dismissSmartPick(2)
            controller.awaitIdleForTest()
            assertTrue(observedThreads.any { it.first == "onDismiss" })
            controller.undoDismissSmartPick()
            controller.awaitIdleForTest()
            assertTrue(observedThreads.any { it.first == "onUndoDismiss" })

            controller.playIndex(5)
            controller.listeningSongId.awaitValue { it != null && it != "u1" }
            controller.awaitIdleForTest()
            assertTrue(observedThreads.any { it.first == "onTrackEnded" })
            assertTrue(observedThreads.any { it.first == "refill" })

            assertTrue(observedThreads.isNotEmpty())
            for ((op, threadName) in observedThreads) {
                assertTrue(
                    !threadName.startsWith("fake-main"),
                    "$op ran on caller thread ($threadName) instead of computeDispatcher",
                )
            }

            // Verify newer command cancels an in-flight Smart Shuffle pick cleanly.
            blockNextEnable = true
            controller.setSmartShuffleMode(SmartShuffleMode.REDISCOVERY)
            withTimeout(5_000) { enteredBlockedEnable.await() }
            controller.setQueue(otherSongs, startIndex = 0)
            assertTrue(withTimeout(5_000) { cancelledEnable.await() }, "in-flight Smart Shuffle pick must be cancelled by newer command")
            controller.nowPlayingStatic.awaitValue { it.queue.firstOrNull()?.unique_id == "u50" }
        } finally {
            gateEnable.cancel()
            controller.release()
            scope.cancel()
            callerExecutor.shutdownNow()
        }
    }

    /**
     * Faithful Android-like fake engine: `setQueue` always enters Loading -> Playing (playWhenReady = true),
     * `next()` advances index and enters Loading until `finishLoading()` is called, and `play()` is a no-op
     * if `currentIndex` is out of bounds.
     */
    private class AndroidLikeFakeEngine : PlayerEngine {
        val mutableState = MutableStateFlow(PlayerState.Idle)
        val mutablePositionMs = MutableStateFlow(0L)
        val mutableDurationMs = MutableStateFlow(200_000L)
        val mutableBufferedMs = MutableStateFlow(0L)
        val mutableCurrentIndex = MutableStateFlow(-1)

        override val state: StateFlow<PlayerState> = mutableState
        override val positionMs: StateFlow<Long> = mutablePositionMs
        override val durationMs: StateFlow<Long> = mutableDurationMs
        override val bufferedMs: StateFlow<Long> = mutableBufferedMs
        override val currentIndex: StateFlow<Int> = mutableCurrentIndex

        var queue: List<QueueItem> = emptyList()
        var playWhenReady: Boolean = false
        var supportsIncrementalOps: Boolean = true
        val callLog = java.util.concurrent.CopyOnWriteArrayList<String>()

        override val queueSize: Int get() = queue.size

        fun finishLoading() {
            if (queue.isNotEmpty() && mutableCurrentIndex.value in queue.indices) {
                mutableState.value = if (playWhenReady) PlayerState.Playing else PlayerState.Paused
            }
        }

        override fun setQueue(items: List<QueueItem>, startIndex: Int) {
            setQueue(items, startIndex, 0L, playWhenReady = true)
        }

        override fun setQueue(items: List<QueueItem>, startIndex: Int, startPositionMs: Long) {
            setQueue(items, startIndex, startPositionMs, playWhenReady = true)
        }

        override fun setQueue(items: List<QueueItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
            callLog.add("setQueue(size=${items.size}, start=$startIndex, pos=$startPositionMs, playWhenReady=$playWhenReady)")
            queue = items
            if (items.isEmpty()) {
                mutableCurrentIndex.value = -1
                mutablePositionMs.value = 0L
                this.playWhenReady = false
                mutableState.value = PlayerState.Idle
            } else {
                mutableCurrentIndex.value = startIndex.coerceIn(items.indices)
                mutablePositionMs.value = startPositionMs.coerceAtLeast(0L)
                this.playWhenReady = playWhenReady
                if (playWhenReady) {
                    mutableState.value = PlayerState.Loading
                    mutableState.value = PlayerState.Playing
                } else {
                    mutableState.value = PlayerState.Paused
                }
            }
        }

        override fun replaceUpcoming(fromIndex: Int, items: List<QueueItem>): Boolean {
            callLog.add("replaceUpcoming(from=$fromIndex, items=${items.size}, supported=$supportsIncrementalOps)")
            if (!supportsIncrementalOps) return false
            val cur = mutableCurrentIndex.value
            if (queue.isEmpty() || cur !in queue.indices || fromIndex <= cur || fromIndex > queue.size) return false
            queue = queue.take(fromIndex) + items
            return true
        }

        override fun removeUpcoming(index: Int): Boolean {
            callLog.add("removeUpcoming(index=$index, supported=$supportsIncrementalOps)")
            if (!supportsIncrementalOps) return false
            val cur = mutableCurrentIndex.value
            if (queue.isEmpty() || cur !in queue.indices || index <= cur || index !in queue.indices) return false
            queue = queue.toMutableList().also { it.removeAt(index) }
            return true
        }

        override fun insertAfter(afterIndex: Int, items: List<QueueItem>): Boolean {
            callLog.add("insertAfter(after=$afterIndex, items=${items.size}, supported=$supportsIncrementalOps)")
            if (!supportsIncrementalOps) return false
            val cur = mutableCurrentIndex.value
            if (queue.isEmpty() || cur !in queue.indices || afterIndex < cur || afterIndex !in queue.indices || items.isEmpty()) return false
            queue = queue.toMutableList().also { it.addAll(afterIndex + 1, items) }
            return true
        }

        override fun play() {
            callLog.add("play(idx=${mutableCurrentIndex.value}, size=${queue.size})")
            if (mutableCurrentIndex.value !in queue.indices) return
            playWhenReady = true
            if (mutableState.value == PlayerState.Paused || mutableState.value == PlayerState.Ended || mutableState.value == PlayerState.Idle) {
                mutableState.value = PlayerState.Playing
            }
        }

        override fun pause() {
            callLog.add("pause(idx=${mutableCurrentIndex.value}, state=${mutableState.value})")
            playWhenReady = false
            if (mutableState.value == PlayerState.Playing || mutableState.value == PlayerState.Loading) {
                mutableState.value = PlayerState.Paused
            }
        }

        override fun next() {
            val cur = mutableCurrentIndex.value
            val nextIdx = if (cur + 1 < queue.size) cur + 1 else cur
            callLog.add("next($cur->$nextIdx, size=${queue.size})")
            if (cur + 1 < queue.size) {
                mutableCurrentIndex.value = cur + 1
                mutablePositionMs.value = 0L
                mutableState.value = PlayerState.Loading
            }
        }

        override fun previous() {
            val cur = mutableCurrentIndex.value
            callLog.add("previous($cur)")
            if (cur > 0) mutableCurrentIndex.value = cur - 1
        }

        override fun seek(positionMs: Long) {
            callLog.add("seek($positionMs)")
            mutablePositionMs.value = positionMs
        }

        override fun setVolume(volume: Float) {}
        override fun release() {}
    }

    @Test
    fun togglingShuffleWhilePausedNeverStartsPlaybackOrChangesPosition(): Unit = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = (1L..5L).map { song(it) }
        val smartPool = (10L..25L).map { song(it) }
        (baseSongs + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = AndroidLikeFakeEngine()
        val bridge = FakeSmartBridge(smartPool)
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 1)
            controller.nowPlayingStatic.awaitValue { it.isPlaying && it.song?.unique_id == "u2" }
            controller.seek(45_000L)
            controller.pause()
            controller.nowPlayingStatic.awaitValue { !it.isPlaying && engine.mutablePositionMs.value == 45_000L }
            engine.callLog.clear()

            // Toggle Off -> Shuffle -> Smart -> Off while paused.
            controller.cycleShuffleMode()
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SHUFFLE }
            assertEquals(PlayerState.Paused, engine.state.value, "SHUFFLE toggle started playback! calls=${engine.callLog}")
            assertEquals(45_000L, engine.positionMs.value)

            controller.cycleShuffleMode()
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART }
            assertEquals(PlayerState.Paused, engine.state.value, "SMART toggle started playback! calls=${engine.callLog}")
            assertEquals(45_000L, engine.positionMs.value)

            controller.cycleShuffleMode()
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.OFF }
            assertEquals(PlayerState.Paused, engine.state.value, "OFF toggle started playback! calls=${engine.callLog}")
            assertEquals(45_000L, engine.positionMs.value)
            assertTrue(
                engine.callLog.none { it.startsWith("setQueue(") },
                "Shuffle toggle while paused must not call play-starting setQueue; calls=${engine.callLog}",
            )
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartModeNextDuringLoadingAndRefillsKeepsValidTrackPlayingAndPlayPauseWorking(): Unit = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = listOf(song(1L), song(2L))
        val smartPool = (10L..35L).map { song(it) }
        (baseSongs + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = AndroidLikeFakeEngine()
        val gateTrackEnded = CompletableDeferred<Unit>()
        val enteredTrackEnded = CompletableDeferred<Unit>()
        val bridge = object : SmartShuffleBridge {
            private val delegate = FakeSmartBridge(smartPool)
            override suspend fun onEnable(current: Song, mode: SmartShuffleMode, excludeIds: Set<String>, count: Int) =
                delegate.onEnable(current, mode, excludeIds, count)

            override suspend fun onTrackEnded(
                song: Song, heardMs: Long, durMs: Long, wasEarlySkip: Boolean, privateSession: Boolean,
                mode: SmartShuffleMode, anchor: Song?, needCount: Int, excludeIds: Set<String>,
            ): List<SmartPick>? {
                enteredTrackEnded.complete(Unit)
                gateTrackEnded.await()
                return delegate.onTrackEnded(song, heardMs, durMs, wasEarlySkip, privateSession, mode, anchor, needCount, excludeIds)
            }

            override suspend fun refill(anchor: Song, mode: SmartShuffleMode, needCount: Int, excludeIds: Set<String>) =
                delegate.refill(anchor, mode, needCount, excludeIds)

            override suspend fun onDismiss(song: Song, privateSession: Boolean, mode: SmartShuffleMode, anchor: Song?, needCount: Int, excludeIds: Set<String>) =
                delegate.onDismiss(song, privateSession, mode, anchor, needCount, excludeIds)

            override suspend fun onUndoDismiss(privateSession: Boolean) = delegate.onUndoDismiss(privateSession)
            override fun onResetSession() = delegate.onResetSession()
        }
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.isPlaying && it.queue.size == 2 }
            controller.setShuffleMode(ShuffleMode.SMART)
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART && it.queue.size >= 8 }
            engine.callLog.clear()

            // First Next starts an in-flight refill; second Next cancels/races while engine is still in Loading!
            controller.next()
            withTimeout(5_000) { enteredTrackEnded.await() }
            controller.next()
            gateTrackEnded.complete(Unit)
            controller.awaitIdleForTest()

            // Wait for any refill/command to settle, then finish loading the active item.
            engine.finishLoading()
            val settled = controller.nowPlayingStatic.awaitValue { np ->
                np.index in np.queue.indices && engine.mutableCurrentIndex.value == np.index && np.isPlaying
            }
            assertEquals(engine.queue.size, settled.queue.size, "Engine/meta size mismatch! calls=${engine.callLog}")
            assertTrue(
                engine.callLog.none { it.startsWith("pause(") || it.startsWith("setQueue(") },
                "Refill during Next/Loading must NEVER call pause() or setQueue(); calls=${engine.callLog}",
            )

            // Pause then play must resume the exact same song!
            val activeSongId = settled.song?.unique_id
            controller.pause()
            controller.nowPlayingStatic.awaitValue { !it.isPlaying }
            controller.play()
            val resumed = controller.nowPlayingStatic.awaitValue { it.isPlaying }
            assertEquals(activeSongId, resumed.song?.unique_id)
        } finally {
            gateTrackEnded.cancel()
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartModeWithSlowFailingOrCancelledBridgeKeepsPlayingAndNeverLeavesHalfState(): Unit = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = (1L..4L).map { song(it) }
        baseSongs.forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = AndroidLikeFakeEngine()
        val failingBridge = object : SmartShuffleBridge {
            override suspend fun onEnable(current: Song, mode: SmartShuffleMode, excludeIds: Set<String>, count: Int): List<SmartPick> {
                throw IllegalStateException("RecIndex not ready")
            }

            override suspend fun onTrackEnded(
                song: Song, heardMs: Long, durMs: Long, wasEarlySkip: Boolean, privateSession: Boolean,
                mode: SmartShuffleMode, anchor: Song?, needCount: Int, excludeIds: Set<String>,
            ): List<SmartPick>? {
                throw IllegalStateException("No vectors")
            }

            override suspend fun refill(anchor: Song, mode: SmartShuffleMode, needCount: Int, excludeIds: Set<String>): List<SmartPick> =
                emptyList()

            override suspend fun onDismiss(song: Song, privateSession: Boolean, mode: SmartShuffleMode, anchor: Song?, needCount: Int, excludeIds: Set<String>): List<SmartPick> =
                emptyList()

            override suspend fun onUndoDismiss(privateSession: Boolean): Song? = null
            override fun onResetSession() {}
        }
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = failingBridge
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.isPlaying && it.queue.size == 4 }
            controller.setShuffleMode(ShuffleMode.SMART)
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART }
            controller.next()
            controller.awaitIdleForTest()
            engine.finishLoading()
            val afterNext = controller.nowPlayingStatic.awaitValue { it.song?.unique_id == "u2" && it.isPlaying }
            assertEquals(engine.queue.size, afterNext.queue.size)
            controller.pause()
            controller.nowPlayingStatic.awaitValue { !it.isPlaying }
            controller.play()
            controller.nowPlayingStatic.awaitValue { it.isPlaying && it.song?.unique_id == "u2" }
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun togglingShuffleWhileLoadingPreservesPlayingState(): Unit = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = (1L..5L).map { song(it) }
        val smartPool = (10L..25L).map { song(it) }
        (baseSongs + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = AndroidLikeFakeEngine()
        val bridge = FakeSmartBridge(smartPool)
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.isPlaying }
            controller.next() // Enters PlayerState.Loading with playWhenReady = true
            controller.awaitIdleForTest()
            assertEquals(PlayerState.Loading, engine.state.value)
            engine.callLog.clear()

            controller.cycleShuffleMode() // SHUFFLE
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SHUFFLE }
            controller.cycleShuffleMode() // SMART
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART }
            engine.finishLoading()
            controller.nowPlayingStatic.awaitValue { it.isPlaying }
            assertTrue(engine.playWhenReady, "Toggling shuffle during Loading must keep playWhenReady=true; calls=${engine.callLog}")
            assertTrue(engine.callLog.none { it.startsWith("pause(") }, "Must never call pause() during Loading; calls=${engine.callLog}")
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartModeDegradesSafelyOnEngineWithoutIncrementalOps(): Unit = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val baseSongs = (1L..4L).map { song(it) }
        val smartPool = (10L..25L).map { song(it) }
        (baseSongs + smartPool).forEach { db.songsQueries.insertSong(it) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = AndroidLikeFakeEngine().apply { supportsIncrementalOps = false }
        val bridge = FakeSmartBridge(smartPool)
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        controller.smartBridge = bridge
        try {
            controller.setQueue(baseSongs, startIndex = 0)
            controller.nowPlayingStatic.awaitValue { it.isPlaying && it.queue.size == 4 }
            engine.callLog.clear()

            controller.setShuffleMode(ShuffleMode.SMART)
            controller.nowPlayingStatic.awaitValue { it.shuffleMode == ShuffleMode.SMART }
            assertTrue(engine.callLog.none { it.startsWith("setQueue(") || it.startsWith("pause(") })
            assertEquals(4, engine.queue.size)
            assertEquals(4, controller.nowPlayingStatic.value.queue.size)

            controller.next()
            controller.awaitIdleForTest()
            engine.finishLoading()
            val afterNext = controller.nowPlayingStatic.awaitValue { it.song?.unique_id == "u2" && it.isPlaying }
            assertEquals(4, afterNext.queue.size)
            assertEquals(4, engine.queue.size)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun missingAudioEngineSetsClearErrorStateWithoutCrashingOrCheckingDeleted(): Unit = runBlocking {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        val repo = LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
        val s = song(1L)
        db.songsQueries.insertSong(s)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = io.max.paperplay.player.LazyPlayerEngine {
            throw UnsatisfiedLinkError("no libmpv or libvlc")
        }
        val controller = PlaybackController(engine, TrackResolver { null }, repo, scope)
        var isDeletedCalled = false
        controller.isDeleted = { isDeletedCalled = true; false }
        try {
            controller.setQueue(listOf(s), 0)
            val np = controller.nowPlayingStatic.awaitValue { it.error != null }
            assertEquals(io.max.paperplay.player.NO_AUDIO_ENGINE_MESSAGE, np.error)
            kotlin.test.assertFalse(np.isPlaying)
            kotlin.test.assertFalse(isDeletedCalled)
        } finally {
            controller.release()
            scope.cancel()
        }
    }
}
