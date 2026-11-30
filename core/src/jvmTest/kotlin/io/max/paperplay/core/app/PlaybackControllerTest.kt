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
    var playCalls = 0
    var pauseCalls = 0
    var lastEqualizer: List<Float>? = emptyList()
    var released = false

    override fun setQueue(items: List<QueueItem>, startIndex: Int) {
        setQueue(items, startIndex, 0L)
    }

    override fun setQueue(items: List<QueueItem>, startIndex: Int, startPositionMs: Long) {
        lastQueue = items
        lastStartIndex = startIndex
        lastStartPositionMs = startPositionMs
        mutableCurrentIndex.value = if (items.isEmpty()) -1 else startIndex
        mutablePositionMs.value = if (items.isEmpty()) 0L else startPositionMs
        mutableState.value = if (items.isEmpty()) PlayerState.Idle else PlayerState.Playing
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
            await { engine.lastQueue.size == 4 && controller.nowPlayingStatic.value.song?.unique_id == "u2" }

            controller.setShuffleMode(ShuffleMode.SMART)
            await {
                val np = controller.nowPlayingStatic.value
                np.shuffleMode == ShuffleMode.SMART && np.queue.size > 4 && np.queueTags.drop(2).all { it != SmartPickKind.NONE }
            }
            val npSmart = controller.nowPlayingStatic.value
            assertEquals("u2", npSmart.song?.unique_id)
            assertEquals(listOf("u1", "u2"), npSmart.queue.take(2).map { it.unique_id })
            assertEquals(listOf(SmartPickKind.NONE, SmartPickKind.NONE), npSmart.queueTags.take(2))

            // Turning Smart Shuffle off removes only unplayed smart picks and restores exact original order without interrupting u2.
            controller.setShuffleMode(ShuffleMode.OFF)
            await {
                val np = controller.nowPlayingStatic.value
                np.shuffleMode == ShuffleMode.OFF && np.queue.map { it.unique_id } == listOf("u1", "u2", "u3", "u4")
            }
            assertEquals(1, controller.nowPlayingStatic.value.index)
            assertEquals("u2", controller.nowPlayingStatic.value.song?.unique_id)
            assertTrue(controller.nowPlayingStatic.value.queueTags.all { it == SmartPickKind.NONE })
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
            await { engine.lastQueue.size == 3 }
            controller.setShuffleMode(ShuffleMode.SMART)
            await { controller.nowPlayingStatic.value.shuffleMode == ShuffleMode.SMART && controller.nowPlayingStatic.value.queue.size > 3 }

            // User adds a song with playNext -> must stay right after current even after mode switch / dismiss re-pick.
            controller.playNext(userNext)
            await { controller.nowPlayingStatic.value.queue.getOrNull(1)?.unique_id == "u99" }

            // User moves a smart pick up -> becomes userPinned and survives re-pick.
            val movedId = controller.nowPlayingStatic.value.queue[3].unique_id
            controller.moveInQueue(3, 2)
            await { controller.nowPlayingStatic.value.queue.getOrNull(2)?.unique_id == movedId }

            controller.setSmartShuffleMode(SmartShuffleMode.REDISCOVERY)
            await { controller.nowPlayingStatic.value.smartMode == SmartShuffleMode.REDISCOVERY && bridge.enableCalls >= 2 }

            val qIds = controller.nowPlayingStatic.value.queue.map { it.unique_id }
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
            await { engine.lastQueue.size == 1 }
            controller.setShuffleMode(ShuffleMode.SMART)
            await { controller.nowPlayingStatic.value.queue.size >= 6 }

            val upcomingBefore = controller.nowPlayingStatic.value.queue.drop(1).map { it.unique_id }
            val tagsBefore = controller.nowPlayingStatic.value.queueTags.drop(1)
            val dismissedId = upcomingBefore.first()
            controller.dismissSmartPick(1)
            await { bridge.dismissCalls.size == 1 && controller.nowPlayingStatic.value.queue[1].unique_id != dismissedId }
            assertEquals(dismissedId to false, bridge.dismissCalls.single())

            controller.undoDismissSmartPick()
            await { bridge.undoCalls.size == 1 && controller.nowPlayingStatic.value.queue[1].unique_id == dismissedId }
            assertEquals(false, bridge.undoCalls.single())
            assertEquals(upcomingBefore, controller.nowPlayingStatic.value.queue.drop(1).map { it.unique_id })
            assertEquals(tagsBefore, controller.nowPlayingStatic.value.queueTags.drop(1))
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
            await { engine.lastQueue.size == 2 }
            controller.setShuffleMode(ShuffleMode.SMART)
            await { controller.nowPlayingStatic.value.queue.size >= 8 }

            // Play 5s (< 30s early skip) and skip to next -> triggers onTrackEnded(wasEarlySkip = true) and re-picks.
            delay(100)
            for (t in 1L..5L) { engine.mutablePositionMs.value = t * 1_000L; delay(10) }
            val oldUpcoming = controller.nowPlayingStatic.value.queue.drop(2).map { it.unique_id }
            controller.next()
            await { bridge.trackEndedCalls.isNotEmpty() }
            assertTrue(bridge.trackEndedCalls.first().second, "expected wasEarlySkip=true")
            await { controller.nowPlayingStatic.value.queue.drop(2).map { it.unique_id } != oldUpcoming }

            // Rewind back to u1: must NOT trigger onTrackEnded.
            val beforeRewindCount = bridge.trackEndedCalls.size
            controller.previous()
            delay(80)
            clock += 500
            controller.previous()
            await { controller.nowPlayingStatic.value.song?.unique_id == "u1" }
            delay(100)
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
            await { engine.lastQueue.size == 1 }
            controller.setShuffleMode(ShuffleMode.SMART)
            await { controller.nowPlayingStatic.value.queue.size >= 6 }

            delay(80)
            for (t in 1L..5L) { engine.mutablePositionMs.value = t * 1_000L; delay(10) }
            controller.next()
            await { bridge.trackEndedCalls.isNotEmpty() }
            assertTrue(bridge.trackEndedCalls.single().third, "expected privateSession=true")
            assertTrue(listened.isEmpty(), "privateSession must not fire onListened")

            controller.dismissSmartPick(2)
            await { bridge.dismissCalls.isNotEmpty() }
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
            await { engine.lastQueue.size == 4 }

            // Cycle OFF -> SHUFFLE -> SMART -> OFF
            controller.cycleShuffleMode()
            await { controller.nowPlayingStatic.value.shuffleMode == ShuffleMode.SHUFFLE && controller.nowPlayingStatic.value.shuffle }
            controller.cycleShuffleMode()
            await { controller.nowPlayingStatic.value.shuffleMode == ShuffleMode.SMART && controller.nowPlayingStatic.value.queue.size > 4 }

            // Repeat.ONE replays current song without advancing or replacing.
            controller.setRepeat(Repeat.ONE)
            val playsBefore = engine.playCalls
            engine.mutableState.value = PlayerState.Ended
            await { engine.playCalls > playsBefore }

            // Repeat.OFF at end of queue extends with Smart Shuffle picks instead of stopping.
            controller.setRepeat(Repeat.OFF)
            val lastIdx = controller.nowPlayingStatic.value.queue.lastIndex
            controller.playIndex(lastIdx)
            await { controller.nowPlayingStatic.value.index == lastIdx }
            val sizeBeforeEnd = controller.nowPlayingStatic.value.queue.size
            engine.mutableState.value = PlayerState.Ended
            await { controller.nowPlayingStatic.value.queue.size > sizeBeforeEnd }

            controller.cycleShuffleMode()
            await { controller.nowPlayingStatic.value.shuffleMode == ShuffleMode.OFF && !controller.nowPlayingStatic.value.shuffle }
            // u26 (the active smart pick) stays playing uninterrupted, followed by unplayed original songs u2, u3, u4.
            assertEquals(listOf("u2", "u3", "u4"), controller.nowPlayingStatic.value.queue.drop(1).map { it.unique_id })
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
            await { controller.nowPlayingStatic.value.shuffleMode == ShuffleMode.SMART }
            controller.setSmartShuffleMode(SmartShuffleMode.REDISCOVERY)
            await { repo.pref("shuffle_mode") == "smart" && repo.pref("smart_shuffle_mode") == "rediscovery" }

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
            await { engine.lastQueue.size == 1 }
            controller.setShuffleMode(ShuffleMode.SMART)
            await { controller.nowPlayingStatic.value.queue.size == 9 }

            // Simulate listening through u1 (>= 80% of 200s) so jumping to index 5 is not treated as an early skip,
            // and only 3 smart picks remain ahead (< 5) -> automatic refill tops up back to 8 ahead.
            delay(80)
            for (step in 1..40) { engine.mutablePositionMs.value = step * 4_500L; delay(10) }
            delay(40)
            controller.playIndex(5)
            await { bridge.refillCalls >= 1 && controller.nowPlayingStatic.value.queue.size - 6 >= 8 }
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun smartShufflePickAndRefillRunOffCallerThreadAndRespectCommandCancellation() = runBlocking {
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
            await { engine.lastQueue.size == 2 }
            controller.setShuffleMode(ShuffleMode.SMART)
            await { controller.nowPlayingStatic.value.queue.size >= 8 }

            controller.dismissSmartPick(2)
            await { observedThreads.any { it.first == "onDismiss" } }
            controller.undoDismissSmartPick()
            await { observedThreads.any { it.first == "onUndoDismiss" } }

            controller.playIndex(5)
            await { observedThreads.any { it.first == "refill" } }
            await { observedThreads.any { it.first == "onTrackEnded" } }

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
            await { controller.nowPlayingStatic.value.queue.firstOrNull()?.unique_id == "u50" }
        } finally {
            gateEnable.cancel()
            controller.release()
            scope.cancel()
            callerExecutor.shutdownNow()
        }
    }
}
