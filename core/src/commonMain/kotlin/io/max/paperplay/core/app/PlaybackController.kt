package io.max.paperplay.core.app

import io.max.paperplay.core.library.Song
import io.max.paperplay.core.recs.PlayEvent
import io.max.paperplay.core.recs.Recommender
import io.max.paperplay.core.recs.SmartPick
import io.max.paperplay.core.recs.SmartPickKind
import io.max.paperplay.core.recs.SmartShuffleMode
import io.max.paperplay.core.telegram.TdError
import io.max.paperplay.player.AudioEngineUnavailableException
import io.max.paperplay.player.NO_AUDIO_ENGINE_MESSAGE
import io.max.paperplay.player.PlayerEngine
import io.max.paperplay.player.PlayerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class Repeat { OFF, ALL, ONE }

enum class ShuffleMode(val prefValue: String) {
    OFF("off"),
    SHUFFLE("shuffle"),
    SMART("smart");

    companion object {
        fun fromPref(raw: String?): ShuffleMode =
            entries.firstOrNull { it.prefValue.equals(raw, ignoreCase = true) } ?: OFF
    }
}

/**
 * Bridge between [PlaybackController] and the Smart Shuffle engine in `core/recs`.
 * Kept as an interface so [PlaybackController] stays decoupled from `AppServices` and easy to unit-test.
 */
interface SmartShuffleBridge {
    suspend fun onEnable(current: Song, mode: SmartShuffleMode, excludeIds: Set<String>, count: Int): List<SmartPick>
    suspend fun onTrackEnded(
        song: Song,
        heardMs: Long,
        durMs: Long,
        wasEarlySkip: Boolean,
        privateSession: Boolean,
        mode: SmartShuffleMode,
        anchor: Song?,
        needCount: Int,
        excludeIds: Set<String>,
    ): List<SmartPick>?
    suspend fun refill(anchor: Song, mode: SmartShuffleMode, needCount: Int, excludeIds: Set<String>): List<SmartPick>
    suspend fun onDismiss(
        song: Song,
        privateSession: Boolean,
        mode: SmartShuffleMode,
        anchor: Song?,
        needCount: Int,
        excludeIds: Set<String>,
    ): List<SmartPick>
    suspend fun onUndoDismiss(privateSession: Boolean): Song?
    fun onResetSession()
}

private const val SESSION_QUEUE = "session_queue"
private const val SESSION_INDEX = "session_index"
private const val SESSION_POS = "session_pos"
private const val PREF_SHUFFLE_MODE = "shuffle_mode"
private const val PREF_SMART_MODE = "smart_shuffle_mode"
private const val SMART_MIN_LOOKAHEAD = 5
private const val SMART_TARGET_LOOKAHEAD = 8

/** The largest step between two position updates that is playing; a bigger forward jump is a seek, not listening. */
private const val MAX_LISTEN_STEP_MS = 5_000L

/** A song goes on Recently played once this much of it was heard, from any screen or source. */
const val RECENT_AFTER_MS = 30_000L

/** A second rewind press within this long goes to the song before; one press only plays the song again from the start. */
const val PREVIOUS_AGAIN_MS = 2_500L

private const val FADE_MS = 200L
private const val FADE_STEPS = 10

/** What the player UI shows. [index] is into [queue], which is in play order (shuffled when [shuffle]). */
data class NowPlaying(
    val song: Song? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isPlaying: Boolean = false,
    val index: Int = -1,
    val queue: List<Song> = emptyList(),
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.OFF,
    /** Text of the last failure to start a track; null otherwise. */
    val error: String? = null,
    val bufferedMs: Long = 0,
    val shuffleMode: ShuffleMode = if (shuffle) ShuffleMode.SHUFFLE else ShuffleMode.OFF,
    val smartMode: SmartShuffleMode = SmartShuffleMode.FLOW,
    val queueTags: List<SmartPickKind> = emptyList(),
)

/**
 * Plays lists of songs on a [PlayerEngine]. Commands that change the queue or track are
 * last-tap-wins: a newer one cancels an older one that has not reached the engine yet.
 */
class PlaybackController(
    private val engine: PlayerEngine,
    private val resolver: TrackResolver,
    private val repo: LibraryRepository,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private class QueueEntry(
        val song: Song,
        val tag: SmartPickKind = SmartPickKind.NONE,
        val userPinned: Boolean = false,
    )

    private class DismissUndo(val anchorSongId: String?, val previousUpcoming: List<QueueEntry>)

    /** What [borrow] put aside, to be put back by [giveBack] as it was. */
    private class Lent(
        val entries: List<QueueEntry>,
        val original: List<Song>,
        val shuffleMode: ShuffleMode,
        val smartMode: SmartShuffleMode,
        val index: Int,
        val positionMs: Long,
        val playing: Boolean,
        val privateSession: Boolean,
    )

    private class Meta(
        val queue: List<Song>,
        val shuffleMode: ShuffleMode,
        val smartMode: SmartShuffleMode,
        val tags: List<SmartPickKind>,
        val repeat: Repeat,
        val error: String?,
    ) {
        val shuffle: Boolean get() = shuffleMode != ShuffleMode.OFF
    }

    /** Counts queues that start at the index that was playing already. */
    private val queueChanges = MutableStateFlow(0L)
    private val initialShuffleMode = ShuffleMode.fromPref(repo.pref(PREF_SHUFFLE_MODE))
    private val initialSmartMode = SmartShuffleMode.fromPref(repo.pref(PREF_SMART_MODE))
    private val _volume = MutableStateFlow(repo.pref("player_volume")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f)
    val volume: StateFlow<Float> = _volume
    private val meta = MutableStateFlow(Meta(emptyList(), initialShuffleMode, initialSmartMode, emptyList(), Repeat.OFF, null))
    private var entries: List<QueueEntry> = emptyList()
    private var original: List<Song> = emptyList()
    private var job: Job? = null
    private var smartJob: Job? = null
    private var neighborJob: Job? = null
    private val gate = Mutex()
    private var queueGen = 0L
    private var dismissedUndo: DismissUndo? = null
    @kotlin.concurrent.Volatile private var lent: Lent? = null
    @kotlin.concurrent.Volatile private var suppressNextTrackOutcome = false

    @kotlin.concurrent.Volatile
    var smartBridge: SmartShuffleBridge? = null

    // Listen counting for the song that is currently playing.
    private var listening: Song? = null
    private var listenedMs = 0L
    private var lastPosMs = 0L
    private var markedFor: String? = null
    private var prefetchedFor: String? = null
    private val _listeningSongId = MutableStateFlow<String?>(null)
    internal val listeningSongId: StateFlow<String?> get() = _listeningSongId

    /** Everything in [NowPlaying] except the ticking position and buffer; does not change on position ticks. */
    val nowPlayingStatic: StateFlow<NowPlaying> = combine(
        engine.state, engine.durationMs, engine.currentIndex, meta, engine.errorMessage,
    ) { state, dur, idx, m, engineErr ->
        val song = m.queue.getOrNull(idx)
        NowPlaying(
            song, 0, if (dur > 0) dur else (song?.duration_sec ?: 0) * 1000, state == PlayerState.Playing,
            idx, m.queue, m.shuffle, m.repeat, m.error ?: engineErr, 0, m.shuffleMode, m.smartMode, m.tags,
        )
    }.stateIn(scope, SharingStarted.Eagerly, NowPlaying(shuffle = initialShuffleMode != ShuffleMode.OFF, shuffleMode = initialShuffleMode, smartMode = initialSmartMode))

    /** Position and buffered ms, for views that tick. */
    val positionMs: StateFlow<Long> get() = engine.positionMs
    val bufferedMs: StateFlow<Long> get() = engine.bufferedMs

    val nowPlaying: StateFlow<NowPlaying> = combine(
        nowPlayingStatic, engine.positionMs, engine.bufferedMs,
    ) { base, pos, buf -> base.copy(positionMs = pos, bufferedMs = buf) }
        .stateIn(scope, SharingStarted.Eagerly, NowPlaying(shuffle = initialShuffleMode != ShuffleMode.OFF, shuffleMode = initialShuffleMode, smartMode = initialSmartMode))

    init {
        // The queue is saved when it changes; position and index are saved every few seconds while playing.
        scope.launch {
            var saved: List<Song>? = null
            meta.collect { m ->
                if (m.queue.isNotEmpty() && m.queue !== saved && lent == null) {
                    saved = m.queue
                    runCatching { repo.setPref(SESSION_QUEUE, m.queue.joinToString(",") { it.unique_id }) }
                }
            }
        }
        scope.launch {
            while (true) {
                delay(5_000)
                if (engine.state.value == PlayerState.Playing) saveSession()
            }
        }
        scope.launch { engine.state.collect { if (it == PlayerState.Paused || it == PlayerState.Ended) saveSession() } }
        scope.launch {
            // The index alone does not tell: a new queue that starts at the place the old one was at changes the song but not the index, and
            // what was heard next was counted for the old song.
            combine(engine.currentIndex, queueChanges) { i, _ -> i }.collect { idx ->
                val song = meta.value.queue.getOrNull(idx)
                io.max.paperplay.player.PlayLog.log(
                    "controller",
                    "now playing #$idx of ${meta.value.queue.size}: \"${song?.title}\" by ${song?.artist} size=${song?.size} duration=${song?.duration_sec}s id=${song?.unique_id?.take(12)} " +
                        "chat=${song?.chat_id} remote=${song?.remote_id?.take(10)} pinned=${song?.pinned}",
                )
                if (song?.unique_id != listening?.unique_id) {
                    // The song that was playing goes on the history, so rewinding returns to it even in a shuffled queue.
                    val before = listening
                    val beforeMs = listenedMs
                    val wasGoingBack = goingBack
                    val suppressOutcome = suppressNextTrackOutcome
                    suppressNextTrackOutcome = false
                    if (before != null && song != null) {
                        if (goingBack) goingBack = false else synchronized(history) { history.addLast(before); while (history.size > 200) history.removeFirst() }
                    }
                    finishListening()
                    listening = song
                    markedFor = null
                    saveSession()
                    if (song != null && meta.value.shuffleMode == ShuffleMode.SMART && smartBridge != null && !wasGoingBack && !suppressOutcome) {
                        onSmartTrackTransition(before, beforeMs, idx, song)
                    }
                    _listeningSongId.value = song?.unique_id
                } else if (suppressNextTrackOutcome) {
                    suppressNextTrackOutcome = false
                }
                prefetchedFor = null
                val q = meta.value.queue
                val next = q.getOrNull(idx + 1)
                val prev = q.getOrNull(idx - 1)
                neighborJob?.cancel()
                neighborJob = launch {
                    // Engines apply play() asynchronously, so a skip from pause may not show as Playing yet; the intent counts.
                    val intent = playIntent
                    playIntent = false
                    val active = intent || engine.state.value == PlayerState.Playing || engine.state.value == PlayerState.Loading
                    runCatching { resolver.window(song, next, playing = active, previous = prev) }
                    // The song and the next two come down in full, so seeking in them never waits for Telegram.
                    if (song != null) launch { runCatching { resolver.fullyDownload(listOf(song) + q.drop(idx + 1).take(2)) } }
                    if (active) {
                        if (next != null) launch { runCatching { resolver.prefetch(next) } }
                        if (prev != null) {
                            delay(1_500)
                            runCatching { resolver.prefetch(prev) }
                        }
                    }
                }
                if (song != null) launch { learnAudioDetails(song) }
            }
        }
        scope.launch {
            engine.positionMs.collect { pos ->
                recordPositionSample(pos)
                if (engine.state.value != PlayerState.Playing) return@collect
                val idx = engine.currentIndex.value
                val cur = meta.value.queue.getOrNull(idx) ?: return@collect
                val next = meta.value.queue.getOrNull(idx + 1) ?: return@collect
                val dur = engine.durationMs.value.takeIf { it > 0 } ?: (cur.duration_sec * 1000L)
                if (crossfadeMs > 0) checkAutoCrossfade(idx, cur, next, dur, pos)
                if (prefetchedFor == cur.unique_id) return@collect
                if (dur > 0 && pos > 0 && dur - pos <= resolver.windowSeconds * 1000L) {
                    prefetchedFor = cur.unique_id
                    launch { runCatching { resolver.prefetch(next) } }
                }
            }
        }
        scope.launch {
            engine.state.collect { state ->
                val cs = meta.value.queue.getOrNull(engine.currentIndex.value)
                io.max.paperplay.player.PlayLog.log(
                    "controller",
                    "state $state position=${engine.positionMs.value}ms engineDuration=${engine.durationMs.value}ms songDuration=${(cs?.duration_sec ?: 0) * 1000}ms song=\"${cs?.title}\" repeat=${meta.value.repeat}" +
                        if (state == PlayerState.Ended) "  <- the player says the song ended; compare position with the durations" else "",
                )
                // A file whose tags gave no length: once playing, the player knows it, so Song info and the lists stop showing 0:00.
                val engineSec = engine.durationMs.value / 1000
                if (state == PlayerState.Playing && cs != null && cs.duration_sec == 0L && engineSec > 0) runCatching { repo.setDurationIfUnknown(cs.unique_id, engineSec) }
                if (state == PlayerState.Paused || state == PlayerState.Idle || state == PlayerState.Ended || state == PlayerState.Error) {
                    launch { runCatching { resolver.pauseAll() } }
                }
                if (state == PlayerState.Error && engine.errorMessage.value == null && cs != null) launch { if (runCatching { isDeleted?.invoke(cs) }.getOrNull() == true) dropDeleted(cs) }
                if (state != PlayerState.Ended) return@collect
                // The last song of the queue has no song change after it, so its listen is closed here.
                val endedMs = listenedMs
                finishListening()
                when (meta.value.repeat) {
                    Repeat.ONE -> engine.play()
                    Repeat.ALL -> restart()
                    Repeat.OFF -> if (meta.value.shuffleMode == ShuffleMode.SMART && smartBridge != null) {
                        smartJob?.cancel()
                        smartJob = launch { continueWithSmartShuffle(cs, endedMs) }
                    } else {
                        launch { continueWithSuggestion() }
                    }
                }
            }
        }
    }

    /**
     * Reads a song's real codec, bit depth and sample rate from the start of its file, once playback has fetched
     * that. Costs no download of its own. Tries for about half a minute, then gives up until the song plays again.
     */
    private suspend fun learnAudioDetails(song: Song) {
        if (repo.songByUniqueId(song.unique_id)?.sample_rate != null) return
        repeat(6) {
            delay(4_000)
            if (engine.currentIndex.value < 0 || meta.value.queue.getOrNull(engine.currentIndex.value)?.unique_id != song.unique_id) return
            val head = runCatching { resolver.headOf(song) }.getOrNull() ?: return@repeat
            val h = parseAudioHeader(head)
            // TODO: use the non-notifying (notify=false) variant once LibraryRepository has it.
            if (h != null) repo.setAudioDetails(song.unique_id, h)
            return
        }
    }

    /**
     * Picks the song that should follow a queue that ran out, given the queue so far; null for none. Set by the owner,
     * from the recommender. Left null, a finished queue just ends.
     */
    @kotlin.concurrent.Volatile
    var suggestNext: (suspend (List<Song>) -> Song?)? = null

    private suspend fun continueWithSuggestion() {
        val q = meta.value.queue
        if (q.isEmpty()) return
        val pick = runCatching { suggestNext?.invoke(q) }.getOrNull() ?: return
        gate.withLock {
            if (engine.state.value != PlayerState.Ended || meta.value.queue !== q) return
            withContext(NonCancellable) {
                original = original + pick
                val nextEntries = entries + QueueEntry(pick)
                applyEntriesLocked(nextEntries, q.size, 0, playWhenReady = true, reason = "autoplay_suggestion")
            }
        }
    }

    /** Called when a song stops, with how long it was heard. Set by the owner, for scrobbling. */
    @kotlin.concurrent.Volatile
    var onListened: ((Song, Long) -> Unit)? = null

    /** A private session: what is played is not recorded anywhere (Recently played, listening history, the recommender). */
    @kotlin.concurrent.Volatile
    var privateSession = false

    private fun finishListening() {
        val song = listening ?: return
        if (song.remote_id == NETPLAY_REMOTE || privateSession) { listenedMs = 0; return }
        val ms = listenedMs
        listenedMs = 0
        if (ms <= 0) return
        val full = song.duration_sec * 1000
        val finished = if (full > 0 && ms >= full * 9 / 10) true else if (ms >= 5_000) false else null
        runCatching { repo.recordListen(song, ms, finished) }
        runCatching { onListened?.invoke(song, ms) }
    }

    /** Replaces the queue with [songs] and plays [startIndex]. */
    fun setQueue(songs: List<Song>, startIndex: Int = 0) = command {
        if (songs.isEmpty()) return@command
        pausedByHand = false
        val start = startIndex.coerceIn(songs.indices)
        // While the player is lent, its own modes are the ones put aside; a song chosen now ends the loan and plays in them.
        val shuffle = lent?.shuffleMode ?: meta.value.shuffleMode
        val smart = lent?.smartMode ?: meta.value.smartMode
        val nextEntries = when (shuffle) {
            ShuffleMode.OFF -> songs.map { QueueEntry(it) }
            ShuffleMode.SHUFFLE -> {
                val order = listOf(songs[start]) + songs.toMutableList().also { it.removeAt(start) }.shuffled()
                order.map { QueueEntry(it) }
            }
            ShuffleMode.SMART -> {
                val cur = songs[start]
                val picks = smartCompute {
                    smartBridge?.onEnable(cur, smart, setOf(cur.unique_id), SMART_TARGET_LOOKAHEAD)
                }.orEmpty()
                if (picks.isEmpty()) {
                    listOf(QueueEntry(cur)) + songs.filterIndexed { i, _ -> i != start }.map { QueueEntry(it) }
                } else {
                    listOf(QueueEntry(cur)) + picks.map { QueueEntry(it.song, it.kind) }
                }
            }
        }
        val playIdx = if (shuffle == ShuffleMode.OFF) start else 0
        gate.withLock {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                queueGen++
                dismissedUndo = null
                suppressNextTrackOutcome = true
                smartBridge?.onResetSession()
                endLoanLocked()
                original = songs
                applyEntriesLocked(nextEntries, playIdx, 0, playWhenReady = true, reason = "setQueue", shuffleMode = shuffle, smartMode = smart)
            }
        }
    }

    // The volume the listener set; a fade moves the player's volume between 0 and this.
    @kotlin.concurrent.Volatile private var baseVolume = 1f
    private var fadeJob: Job? = null

    private fun fade(to: Float, from: Float, then: () -> Unit = {}) {
        fadeJob?.cancel()
        fadeJob = scope.launch {
            for (i in 1..FADE_STEPS) {
                engine.setVolume(from + (to - from) * i / FADE_STEPS)
                delay(FADE_MS / FADE_STEPS)
            }
            then()
        }
    }

    /** Crossfade length in ms, 0 when off (Settings > Listening); see [CrossfadeRules]. */
    @kotlin.concurrent.Volatile var crossfadeMs = 0L
    /** The song a crossfade into the next one was started (or tried) for, so it is tried once. */
    @kotlin.concurrent.Volatile private var crossfadedFor: String? = null

    private fun canBlend(): Boolean =
        crossfadeMs > 0 && !engine.bypassSoftwareFade && engine.state.value == PlayerState.Playing && baseVolume > 0f && fadeJob?.isActive != true

    /**
     * A song ending by itself: when it is time, the engine opens the next song on its other player and fades it in there while
     * this one fades out where it plays; the engine then moves on to the next song by itself (see [PlayerEngine.crossfadeToNext]).
     */
    private fun checkAutoCrossfade(idx: Int, cur: Song, next: Song, durMs: Long, pos: Long) {
        val m = meta.value
        if (crossfadedFor == cur.unique_id) {
            // Seeked back well before the fade: it may be tried again.
            if (durMs - pos > crossfadeMs + CrossfadeRules.AUTO_LEAD_MS + CrossfadeRules.TICK_SLACK_MS + 2_000) crossfadedFor = null
            return
        }
        val nextMs = next.duration_sec * 1000L
        if (nextMs in 1 until 2 * crossfadeMs) return
        val fade = CrossfadeRules.autoFadeMs(crossfadeMs, cur, next, m.repeat == Repeat.ONE, m.shuffle, durMs, pos)
        if (fade <= 0) return
        crossfadedFor = cur.unique_id
        // Not under the queue lock: the next song may take a moment to open, and a press meanwhile must not wait for it.
        scope.launch {
            if (engine.currentIndex.value != idx || meta.value.queue.getOrNull(idx)?.unique_id != cur.unique_id || !canBlend()) return@launch
            val started = runCatching {
                engine.crossfadeToNext(fade, CrossfadeRules.AUTO_LEAD_MS + CrossfadeRules.TICK_SLACK_MS) {
                    // The old song plays on to its end while it fades out, so it counts as heard to the end.
                    val at = engine.positionMs.value
                    synchronized(this@PlaybackController) { listenedMs += (durMs - at).coerceAtLeast(0L) }
                    playIntent = true
                }
            }.getOrDefault(false)
            if (started) logQueueMutation("crossfade", PlayerState.Playing, idx, meta.value.queue.size)
        }
    }

    /** Resuming a paused song fades in over a fifth of a second; a song starting fresh does not. */
    /**
     * Plays the song at [index] of the queue as it is now: the order stays exactly as shown (also when shuffle is on, where setQueue
     * would shuffle the rest again) and the list the queue was made from is not replaced by the shuffled one.
     */
    fun playIndex(index: Int) = command {
        gate.withLock {
            currentCoroutineContext().ensureActive()
            val m = meta.value
            if (index !in m.queue.indices) return@withLock
            withContext(NonCancellable) {
                playIntent = true
                pausedByHand = false
                applyEntriesLocked(entries, index, 0, playWhenReady = true, reason = "playIndex")
            }
        }
    }

    fun play() {
        pausedByHand = false
        try {
            if (!engine.bypassSoftwareFade && engine.state.value == PlayerState.Paused && baseVolume > 0f) {
                fadeJob?.cancel()
                engine.setVolume(0f)
                engine.play()
                fade(baseVolume, 0f)
            } else {
                fadeJob?.cancel()
                if (!engine.bypassSoftwareFade) {
                    engine.setVolume(baseVolume)
                }
                engine.play()
            }
        } catch (t: Throwable) {
            val msg = (t as? AudioEngineUnavailableException)?.message ?: NO_AUDIO_ENGINE_MESSAGE
            meta.update { Meta(it.queue, it.shuffleMode, it.smartMode, it.tags, it.repeat, msg) }
        }
    }

    /** Pausing a playing song fades out over a fifth of a second, then pauses. */
    fun pause() {
        pausedByHand = true
        saveSession()
        if (!engine.bypassSoftwareFade && engine.state.value == PlayerState.Playing && baseVolume > 0f) {
            fade(0f, baseVolume) { engine.pause(); engine.setVolume(baseVolume) }
        } else {
            fadeJob?.cancel()
            engine.pause()
            if (!engine.bypassSoftwareFade) {
                engine.setVolume(baseVolume)
            }
        }
        scope.launch { runCatching { resolver.pauseAll() } }
    }
    fun seek(positionMs: Long) {
        engine.seek(positionMs)
        saveSession(positionOverrideMs = positionMs)
    }
    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _volume.value = clamped
        baseVolume = clamped
        if (fadeJob?.isActive != true) engine.setVolume(clamped)
    }
    val outputInfo get() = engine.outputInfo
    val supportsBitPerfect: Boolean get() = engine.supportsBitPerfect
    val bitPerfectStatus get() = engine.bitPerfectStatus
    val dacController get() = engine.dacController
    fun setBitPerfect(on: Boolean) = engine.setBitPerfect(on)
    fun setEqualizer(gainsDb: List<Float>?) = engine.setEqualizer(gainsDb)
    fun setParametricEq(profile: io.max.paperplay.player.ParametricEqProfile?, enabled: Boolean) = engine.setParametricEq(profile, enabled)
    fun setAllowEqInUsbExclusive(allow: Boolean) = engine.setAllowEqInUsbExclusive(allow)
    fun setBass(db: Float) = engine.setBass(db)
    fun setExactLevel(on: Boolean) = engine.setExactLevel(on)
    fun setDryCompare(on: Boolean) = engine.setDryCompare(on)
    fun setStereoWidth(width: Float) = engine.setStereoWidth(width)
    fun setEarphoneCorrection(text: String?) = engine.setEarphoneCorrection(text)
    fun setEngineOptions(bits: Int) = engine.setEngineOptions(bits)
    fun setExclusiveOutput(on: Boolean) = engine.setExclusiveOutput(on)
    fun setOutputDevice(id: String?) = engine.setOutputDevice(id)
    fun setCorrectionProfile(text: String?) = engine.setCorrectionProfile(text)
    fun setSpeed(speed: Float) = engine.setSpeed(speed)
    fun setNormalize(on: Boolean) = engine.setNormalize(on)

    /** Asked when a song could not be played: true when its post is deleted in Telegram, and then it leaves the queue. Set by the owner. */
    @kotlin.concurrent.Volatile
    var isDeleted: (suspend (Song) -> Boolean)? = null

    /** The listener paused; a song that then turns out to be deleted must not start the next one. */
    @kotlin.concurrent.Volatile private var pausedByHand = false

    /** Takes [song], which cannot be played any more, out of the queue and plays the one after it. */
    private fun dropDeleted(song: Song) {
        val idx = engine.currentIndex.value
        // The user may have moved on while Telegram was asked.
        if (meta.value.queue.getOrNull(idx)?.unique_id != song.unique_id || engine.state.value != PlayerState.Error) return
        command {
            gate.withLock {
                currentCoroutineContext().ensureActive()
                val curIdx = engine.currentIndex.value
                if (meta.value.queue.getOrNull(curIdx)?.unique_id != song.unique_id) return@withLock
                withContext(NonCancellable) {
                    val nextEntries = entries.toMutableList().also { if (curIdx in it.indices) it.removeAt(curIdx) }
                    original = original.filter { it.unique_id != song.unique_id }
                    if (nextEntries.isEmpty()) {
                        entries = emptyList()
                        meta.value = Meta(emptyList(), meta.value.shuffleMode, meta.value.smartMode, emptyList(), meta.value.repeat, null)
                        engine.setQueue(emptyList(), 0, 0L, playWhenReady = false)
                        return@withContext
                    }
                    val playNext = curIdx <= nextEntries.lastIndex && !pausedByHand
                    applyEntriesLocked(
                        nextEntries,
                        curIdx.coerceAtMost(nextEntries.lastIndex),
                        0,
                        playWhenReady = playNext,
                        reason = "dropDeleted",
                    )
                }
            }
        }
    }

    /** Takes the song at [index] out of the queue. The last song cannot be removed. Playing on keeps the position. */
    fun removeAt(index: Int) = command {
        gate.withLock {
            currentCoroutineContext().ensureActive()
            val idx = engine.currentIndex.value
            if (index !in entries.indices || entries.size < 2) return@withLock
            withContext(NonCancellable) {
                val beforeState = engine.state.value
                val beforeSize = entries.size
                queueGen++
                dismissedUndo = null
                val preservePlay = shouldPreservePlaying()
                val gone = entries[index]
                val nextEntries = entries.toMutableList().also { it.removeAt(index) }
                if (gone.tag == SmartPickKind.NONE) {
                    original = original.toMutableList().also { o -> o.indexOfFirst { it.unique_id == gone.song.unique_id }.takeIf { it >= 0 }?.let(o::removeAt) }
                }
                if (index > idx && engine.removeUpcoming(index)) {
                    val order = nextEntries.map { it.song }
                    entries = nextEntries
                    resolver.retain(order)
                    meta.value = Meta(order, meta.value.shuffleMode, meta.value.smartMode, nextEntries.map { it.tag }, meta.value.repeat, null)
                    logQueueMutation("removeAt_incremental", beforeState, idx, beforeSize)
                    return@withContext
                }
                val removedCurrent = index == idx
                val newIdx = when {
                    removedCurrent -> idx.coerceAtMost(nextEntries.lastIndex)
                    index < idx -> idx - 1
                    else -> idx
                }
                applyEntriesLocked(
                    nextEntries,
                    newIdx,
                    if (removedCurrent) 0 else engine.positionMs.value,
                    playWhenReady = preservePlay,
                    reason = "removeAt",
                )
            }
        }
    }

    /** Moves the song at [from] to [to] in the queue, without restarting what is playing from the start. */
    fun moveInQueue(from: Int, to: Int) = command {
        gate.withLock {
            currentCoroutineContext().ensureActive()
            val m = meta.value
            val idx = engine.currentIndex.value
            if (from !in entries.indices || to !in entries.indices || from == to) return@withLock
            withContext(NonCancellable) {
                queueGen++
                dismissedUndo = null
                val preservePlay = shouldPreservePlaying()
                val nextEntries = entries.toMutableList().also { list ->
                    val moved = list.removeAt(from)
                    // A user-moved smart pick becomes user-pinned so future Smart Shuffle re-picks never remove or reorder it.
                    val updated = if (moved.tag != SmartPickKind.NONE && !moved.userPinned) {
                        QueueEntry(moved.song, moved.tag, userPinned = true)
                    } else moved
                    list.add(to, updated)
                }
                if (m.shuffleMode == ShuffleMode.OFF) original = nextEntries.map { it.song }
                if (from > idx && to > idx && applyUpcomingEntriesLocked("moveInQueue_incremental", idx + 1, nextEntries, m.shuffleMode, m.smartMode)) {
                    return@withContext
                }
                val newIdx = when {
                    idx == from -> to
                    from < idx && to >= idx -> idx - 1
                    from > idx && to <= idx -> idx + 1
                    else -> idx
                }
                applyEntriesLocked(nextEntries, newIdx, engine.positionMs.value, playWhenReady = preservePlay, reason = "moveInQueue")
            }
        }
    }

    /**
     * Plays [songs] in order from [startMs] for a while (Rewind's music) and keeps what was playing, to be put back by [giveBack]. Nothing
     * played meanwhile is recorded and the borrowed queue is never saved as the session. The song that was playing has its listen closed
     * first, so its time still counts. A second borrow before [giveBack] keeps the first queue.
     */
    fun borrow(songs: List<Song>, startMs: Long) = command {
        if (songs.isEmpty()) return@command
        gate.withLock {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                if (lent == null) {
                    val m = meta.value
                    lent = Lent(
                        entries, original, m.shuffleMode, m.smartMode, engine.currentIndex.value.coerceAtLeast(0),
                        engine.positionMs.value, shouldPreservePlaying(), privateSession,
                    )
                    finishListening()
                    listening = null
                    privateSession = true
                }
                pausedByHand = false
                queueGen++
                suppressNextTrackOutcome = true
                original = songs
                applyEntriesLocked(songs.map { QueueEntry(it) }, 0, startMs, playWhenReady = true, reason = "borrow", shuffleMode = ShuffleMode.OFF)
            }
        }
    }

    /** Puts back what [borrow] put aside: the same queue in the same order, the song, the place in it, and playing or paused as it was. */
    fun giveBack() = command {
        gate.withLock {
            withContext(NonCancellable) {
                val l = endLoanLocked() ?: return@withContext
                queueGen++
                suppressNextTrackOutcome = true
                original = l.original
                if (l.entries.isEmpty()) {
                    engine.pause()
                    entries = emptyList()
                    resolver.retain(emptyList())
                    meta.value = Meta(emptyList(), l.shuffleMode, l.smartMode, emptyList(), meta.value.repeat, null)
                } else {
                    pausedByHand = !l.playing
                    applyEntriesLocked(
                        l.entries, l.index.coerceIn(l.entries.indices), l.positionMs, playWhenReady = l.playing, reason = "giveBack",
                        shuffleMode = l.shuffleMode, smartMode = l.smartMode,
                    )
                }
            }
        }
    }

    /** Ends a loan without putting the queue back: the borrowed song's listen is dropped while still private, then the flag goes back. */
    private fun endLoanLocked(): Lent? {
        val l = lent ?: return null
        finishListening()
        listening = null
        lent = null
        privateSession = l.privateSession
        return l
    }

    /** Puts back the queue, song and position from the last time, paused. Does nothing when something already plays. */
    fun restoreSession() = command {
        if (meta.value.queue.isNotEmpty()) return@command
        val ids = repo.pref(SESSION_QUEUE)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        val songs = ids.mapNotNull { repo.songByUniqueId(it) }
        if (songs.isEmpty()) return@command
        val idx = (repo.pref(SESSION_INDEX)?.toIntOrNull() ?: 0).coerceIn(songs.indices)
        val song = songs[idx]
        val rawPos = repo.pref(SESSION_POS)?.toLongOrNull() ?: 0L
        val pos = clampSessionPosition(rawPos, song.duration_sec * 1000L)
        original = songs
        val restoredEntries = songs.map { QueueEntry(it) }
        entries = restoredEntries
        gate.withLock {
            resolver.retain(songs)
            val m = meta.value
            meta.value = Meta(songs, m.shuffleMode, m.smartMode, List(songs.size) { SmartPickKind.NONE }, Repeat.OFF, null)
            engine.restoreQueue(songs.map(resolver::resolve), idx, pos)
        }
        scope.launch { runCatching { resolver.warm(song) } }
    }

    /** Persists the current queue index and clamped playback position immediately (e.g. on pause, track switch, or app backgrounding). */
    fun saveSession(positionOverrideMs: Long? = null) {
        if (lent != null) return
        val q = meta.value.queue
        if (q.isEmpty()) return
        val idx = engine.currentIndex.value.coerceIn(q.indices)
        val song = q.getOrNull(idx)
        val durMs = engine.durationMs.value.takeIf { it > 0L } ?: ((song?.duration_sec ?: 0L) * 1000L)
        val rawPos = positionOverrideMs ?: engine.positionMs.value
        val clampedPos = clampSessionPosition(rawPos, durMs)
        runCatching {
            repo.setPref(SESSION_INDEX, idx.toString())
            repo.setPref(SESSION_POS, clampedPos.toString())
        }
    }

    private fun clampSessionPosition(posMs: Long, durationMs: Long): Long {
        val nonNeg = posMs.coerceAtLeast(0L)
        if (durationMs <= 2_000L) return nonNeg
        return if (nonNeg >= durationMs - 2_000L) 0L else nonNeg
    }

    @kotlin.concurrent.Volatile private var playIntent = false

    fun next() = command {
        gate.withLock {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                val beforeState = engine.state.value
                val beforeIdx = engine.currentIndex.value
                val beforeSize = entries.size
                playIntent = true
                pausedByHand = false
                val m = meta.value
                val wrap = m.repeat == Repeat.ALL && beforeIdx == m.queue.lastIndex && entries.isNotEmpty()
                if (wrap) {
                    applyEntriesLocked(entries, 0, 0, playWhenReady = true, reason = "user_next_wrap")
                } else {
                    engine.next()
                    engine.play()
                    logQueueMutation("user_next", beforeState, beforeIdx, beforeSize)
                }
            }
        }
    }

    @kotlin.concurrent.Volatile private var lastPreviousAt = 0L

    // The songs played before this one, oldest first: rewinding goes back along it, not along the (possibly shuffled) queue.
    private val history = ArrayDeque<Song>()
    @kotlin.concurrent.Volatile private var goingBack = false

    /** The queue index of the song played last, taken off the history; songs no longer in the queue are skipped. Null when none is left. */
    private fun takeFromHistory(): Int? {
        val q = meta.value.queue
        val cur = q.getOrNull(engine.currentIndex.value)?.unique_id
        synchronized(history) {
            while (history.isNotEmpty()) {
                val s = history.removeLast()
                if (s.unique_id == cur) continue
                val i = q.indexOfFirst { it.unique_id == s.unique_id }
                if (i >= 0) return i
            }
        }
        return null
    }

    /**
     * Rewind. One press always plays this song again from the start. A second press within [PREVIOUS_AGAIN_MS] goes to the song before it;
     * with no song before it (the first one of the list) every press just plays the song again from the start.
     */
    fun previous() = command {
        gate.withLock {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                val beforeState = engine.state.value
                val beforeIdx = engine.currentIndex.value
                val beforeSize = entries.size
                playIntent = true
                pausedByHand = false
                val now = clock()
                val again = lastPreviousAt != 0L && now - lastPreviousAt in 0..PREVIOUS_AGAIN_MS
                lastPreviousAt = now
                val back = if (again) takeFromHistory() else null
                if (back != null) {
                    lastPreviousAt = 0L
                    goingBack = true
                    applyEntriesLocked(entries, back, 0, playWhenReady = true, reason = "user_previous_history")
                } else if (again && beforeIdx > 0) {
                    lastPreviousAt = 0L
                    goingBack = true
                    engine.seek(0)
                    engine.previous()
                    engine.play()
                    logQueueMutation("user_previous", beforeState, beforeIdx, beforeSize)
                } else {
                    engine.seek(0)
                    engine.play()
                }
            }
        }
    }

    /** Cycles Shuffle mode: Off -> Shuffle -> Smart Shuffle -> Off. */
    fun cycleShuffleMode() {
        val next = when (meta.value.shuffleMode) {
            ShuffleMode.OFF -> ShuffleMode.SHUFFLE
            ShuffleMode.SHUFFLE -> ShuffleMode.SMART
            ShuffleMode.SMART -> ShuffleMode.OFF
        }
        setShuffleMode(next)
    }

    /** Reorders the rest of the queue around the song now playing, without restarting it. */
    fun setShuffle(on: Boolean) = setShuffleMode(if (on) ShuffleMode.SHUFFLE else ShuffleMode.OFF)

    fun setShuffleMode(mode: ShuffleMode) = command {
        val snapshotMode = meta.value.shuffleMode
        if (snapshotMode == mode) return@command
        runCatching { repo.setPref(PREF_SHUFFLE_MODE, mode.prefValue) }

        // Pre-compute Smart Shuffle picks off-thread before acquiring the mutation gate.
        val preIdx = engine.currentIndex.value
        val preSong = entries.getOrNull(preIdx)?.song
        val preSmartPicks = if (mode == ShuffleMode.SMART && preSong != null) {
            val head = entries.take(preIdx + 1)
            val pinnedUpcoming = entries.drop(preIdx + 1).filter { it.userPinned }
            val exclude = (head + pinnedUpcoming).map { it.song.unique_id }.toSet()
            val need = (SMART_TARGET_LOOKAHEAD - pinnedUpcoming.size).coerceAtLeast(1)
            smartCompute { smartBridge?.onEnable(preSong, meta.value.smartMode, exclude, need) }.orEmpty()
        } else {
            emptyList()
        }

        gate.withLock {
            currentCoroutineContext().ensureActive()
            val m = meta.value
            if (m.shuffleMode == mode) return@withLock
            val idx = engine.currentIndex.value
            val curEntry = entries.getOrNull(idx)
            val song = curEntry?.song
            if (song == null) {
                meta.update { Meta(it.queue, mode, it.smartMode, it.tags, it.repeat, it.error) }
                return@withLock
            }
            withContext(NonCancellable) {
                queueGen++
                dismissedUndo = null
                val preservePlay = shouldPreservePlaying()
                val posMs = engine.positionMs.value
                when (mode) {
                    ShuffleMode.OFF -> {
                        val pinnedUpcoming = entries.drop(idx + 1).filter { it.userPinned }
                        val curOrigIdx = original.indexOfFirst { it.unique_id == song.unique_id }
                        val nextEntries = if (curOrigIdx >= 0 && pinnedUpcoming.isEmpty()) {
                            original.map { QueueEntry(it) }
                        } else if (curOrigIdx >= 0) {
                            val pinnedIds = pinnedUpcoming.map { it.song.unique_id }.toSet()
                            val before = original.take(curOrigIdx).filter { it.unique_id !in pinnedIds }.map { QueueEntry(it) }
                            val after = original.drop(curOrigIdx + 1).filter { it.unique_id !in pinnedIds }.map { QueueEntry(it) }
                            before + listOf(QueueEntry(song)) + pinnedUpcoming + after
                        } else {
                            val playedIds = entries.take(idx).map { it.song.unique_id }.toSet() + pinnedUpcoming.map { it.song.unique_id }
                            val restOriginal = original.filter { it.unique_id !in playedIds }.map { QueueEntry(it) }
                            listOf(QueueEntry(song)) + pinnedUpcoming + restOriginal
                        }
                        val newIdx = nextEntries.indexOfFirst { it.song.unique_id == song.unique_id }.coerceAtLeast(0)
                        val samePrefix = newIdx == idx && nextEntries.take(idx + 1).map { it.song.unique_id } == entries.take(idx + 1).map { it.song.unique_id }
                        if (!samePrefix || !applyUpcomingEntriesLocked("shuffle_off_incremental", idx + 1, nextEntries, ShuffleMode.OFF, m.smartMode)) {
                            applyEntriesLocked(nextEntries, newIdx, posMs, playWhenReady = preservePlay, reason = "shuffle_off", shuffleMode = ShuffleMode.OFF)
                        }
                    }
                    ShuffleMode.SHUFFLE -> {
                        val pinnedUpcoming = entries.drop(idx + 1).filter { it.userPinned }
                        val pinnedIds = pinnedUpcoming.map { it.song.unique_id }.toSet()
                        val rest = original.toMutableList()
                        rest.removeAll { it.unique_id == song.unique_id || it.unique_id in pinnedIds }
                        val nextEntries = entries.take(idx + 1) + pinnedUpcoming + rest.shuffled().map { QueueEntry(it) }
                        if (!applyUpcomingEntriesLocked("shuffle_on_incremental", idx + 1, nextEntries, ShuffleMode.SHUFFLE, m.smartMode)) {
                            val fallbackEntries = listOf(QueueEntry(song)) + pinnedUpcoming + rest.shuffled().map { QueueEntry(it) }
                            applyEntriesLocked(fallbackEntries, 0, posMs, playWhenReady = preservePlay, reason = "shuffle_on", shuffleMode = ShuffleMode.SHUFFLE)
                        }
                    }
                    ShuffleMode.SMART -> {
                        if (preSmartPicks.isEmpty()) {
                            meta.update { Meta(it.queue, ShuffleMode.SMART, it.smartMode, it.tags, it.repeat, it.error) }
                            logQueueMutation("shuffle_smart_empty_fallback", engine.state.value, idx, entries.size)
                        } else {
                            val head = entries.take(idx + 1).map { QueueEntry(it.song, it.tag, it.userPinned) }
                            val pinnedUpcoming = entries.drop(idx + 1).filter { it.userPinned }
                            val nextEntries = head + pinnedUpcoming + preSmartPicks.map { QueueEntry(it.song, it.kind) }
                            // Smart Shuffle never calls setQueue on toggle; if the engine lacks incremental ops, degrade safely without interrupting playback.
                            if (!applyUpcomingEntriesLocked("shuffle_smart_incremental", idx + 1, nextEntries, ShuffleMode.SMART, m.smartMode)) {
                                meta.update { Meta(it.queue, ShuffleMode.SMART, it.smartMode, it.tags, it.repeat, it.error) }
                                logQueueMutation("shuffle_smart_degraded", engine.state.value, idx, entries.size)
                            }
                        }
                    }
                }
            }
        }
    }

    /** Changes Flow / Rediscovery mode and re-picks upcoming smart entries when Smart Shuffle is active. */
    fun setSmartShuffleMode(mode: SmartShuffleMode) = command {
        runCatching { repo.setPref(PREF_SMART_MODE, mode.prefValue) }
        val preIdx = engine.currentIndex.value
        val preCur = entries.getOrNull(preIdx)?.song
        val preShuffle = meta.value.shuffleMode
        val picks = if (preShuffle == ShuffleMode.SMART && preCur != null && smartBridge != null) {
            val head = entries.take(preIdx + 1)
            val pinnedUpcoming = entries.drop(preIdx + 1).filter { it.userPinned }
            val exclude = (head + pinnedUpcoming).map { it.song.unique_id }.toSet()
            val need = (SMART_TARGET_LOOKAHEAD - pinnedUpcoming.size).coerceAtLeast(1)
            smartCompute { smartBridge?.onEnable(preCur, mode, exclude, need) }.orEmpty()
        } else null

        gate.withLock {
            currentCoroutineContext().ensureActive()
            val m = meta.value
            if (m.smartMode == mode) return@withLock
            val idx = engine.currentIndex.value
            val cur = entries.getOrNull(idx)?.song
            if (m.shuffleMode != ShuffleMode.SMART || cur == null || picks.isNullOrEmpty()) {
                meta.update { Meta(it.queue, it.shuffleMode, mode, it.tags, it.repeat, it.error) }
                return@withLock
            }
            withContext(NonCancellable) {
                queueGen++
                dismissedUndo = null
                val head = entries.take(idx + 1)
                val pinnedUpcoming = entries.drop(idx + 1).filter { it.userPinned }
                val nextEntries = head + pinnedUpcoming + picks.map { QueueEntry(it.song, it.kind) }
                if (!applyUpcomingEntriesLocked("smart_mode_incremental", idx + 1, nextEntries, ShuffleMode.SMART, mode)) {
                    meta.update { Meta(it.queue, it.shuffleMode, mode, it.tags, it.repeat, it.error) }
                }
            }
        }
    }

    /** Dismisses an upcoming smart pick at [index], records soft negative feedback, adapts session, and replaces unplayed smart picks. */
    fun dismissSmartPick(index: Int) = command {
        val preIdx = engine.currentIndex.value
        if (index !in entries.indices || index <= preIdx) return@command
        val target = entries[index]
        if (target.tag == SmartPickKind.NONE) return@command
        val m = meta.value
        val prevUpcoming = entries.drop(preIdx + 1).toList()
        val anchorId = entries.getOrNull(preIdx)?.song?.unique_id
        val without = entries.toMutableList().also { it.removeAt(index) }
        val head = without.take(preIdx + 1)
        val pinnedUpcoming = without.drop(preIdx + 1).filter { it.userPinned }
        val exclude = (head + pinnedUpcoming).map { it.song.unique_id }.toSet() + target.song.unique_id
        val anchor = pinnedUpcoming.lastOrNull()?.song ?: head.lastOrNull()?.song
        val need = (SMART_TARGET_LOOKAHEAD - pinnedUpcoming.size).coerceAtLeast(1)
        val picks = smartCompute {
            smartBridge?.onDismiss(target.song, privateSession, m.smartMode, anchor, need, exclude)
        }

        gate.withLock {
            currentCoroutineContext().ensureActive()
            val idx = engine.currentIndex.value
            if (idx != preIdx || entries.getOrNull(idx)?.song?.unique_id != anchorId) return@withLock
            withContext(NonCancellable) {
                queueGen++
                dismissedUndo = DismissUndo(anchorId, prevUpcoming)
                val nextEntries = if (picks != null) {
                    head + pinnedUpcoming + picks.map { QueueEntry(it.song, it.kind) }
                } else {
                    without
                }
                applyUpcomingEntriesLocked("smart_dismiss_incremental", idx + 1, nextEntries, m.shuffleMode, m.smartMode)
            }
        }
    }

    /** Restores the exact pre-dismiss upcoming queue and calls [SmartShuffleBridge.onUndoDismiss]. */
    fun undoDismissSmartPick() = command {
        val undo = dismissedUndo ?: return@command
        smartCompute { smartBridge?.onUndoDismiss(privateSession) }
        gate.withLock {
            currentCoroutineContext().ensureActive()
            val idx = engine.currentIndex.value
            if (idx !in entries.indices) return@withLock
            if (undo.anchorSongId != null && entries[idx].song.unique_id != undo.anchorSongId) return@withLock
            withContext(NonCancellable) {
                dismissedUndo = null
                queueGen++
                val nextEntries = entries.take(idx + 1) + undo.previousUpcoming
                applyUpcomingEntriesLocked("smart_undo_dismiss_incremental", idx + 1, nextEntries, meta.value.shuffleMode, meta.value.smartMode)
            }
        }
    }

    /** Puts [song] right after the one playing, or starts it when nothing is. Keeps the position and pause state. */
    fun playNext(song: Song) = command {
        gate.withLock {
            currentCoroutineContext().ensureActive()
            val beforeState = engine.state.value
            val idx = engine.currentIndex.value
            val beforeSize = entries.size
            val cur = entries.getOrNull(idx)?.song
            withContext(NonCancellable) {
                queueGen++
                dismissedUndo = null
                if (cur == null) {
                    original = listOf(song)
                    val nextEntries = listOf(QueueEntry(song, SmartPickKind.NONE, userPinned = true))
                    applyEntriesLocked(nextEntries, 0, 0, playWhenReady = true, reason = "playNext_empty")
                    return@withContext
                }
                val preservePlay = shouldPreservePlaying()
                val nextEntries = entries.toMutableList().also {
                    it.add(idx + 1, QueueEntry(song, SmartPickKind.NONE, userPinned = true))
                }
                original = original.toMutableList().also {
                    val at = it.indexOfFirst { s -> s.unique_id == cur.unique_id }
                    it.add(if (at >= 0) at + 1 else it.size, song)
                }
                if (engine.insertAfter(idx, listOf(resolver.resolve(song)))) {
                    val order = nextEntries.map { it.song }
                    entries = nextEntries
                    resolver.retain(order)
                    meta.value = Meta(order, meta.value.shuffleMode, meta.value.smartMode, nextEntries.map { it.tag }, meta.value.repeat, null)
                    logQueueMutation("playNext_incremental", beforeState, idx, beforeSize)
                    return@withContext
                }
                applyEntriesLocked(nextEntries, idx, engine.positionMs.value, playWhenReady = preservePlay, reason = "playNext")
            }
        }
    }

    /** Swaps in a newer copy of a queued song (same unique id) without touching playback, e.g. tags read from a preview's file. */
    fun refreshQueued(song: Song) = command {
        original = original.map { if (it.unique_id == song.unique_id) song else it }
        entries = entries.map { if (it.song.unique_id == song.unique_id) QueueEntry(song, it.tag, it.userPinned) else it }
        meta.update { m -> Meta(m.queue.map { if (it.unique_id == song.unique_id) song else it }, m.shuffleMode, m.smartMode, m.tags, m.repeat, m.error) }
    }

    /**
     * Takes the newer rows ([rows], by unique id) of queued songs whose title, artist or cover changed (song info, a new cover, a sync),
     * and gives the engine the new ones, so the media notification shows what the player screen shows. Playback is not touched, and
     * no running command is cancelled (unlike [refreshQueued], this does not go through [command]).
     */
    fun refreshFrom(rows: Map<String, Song>) {
        scope.launch {
            gate.withLock {
                val changed = HashMap<String, Song>()
                for (e in entries) {
                    val now = rows[e.song.unique_id] ?: continue
                    if (now.title != e.song.title || now.artist != e.song.artist || now.cover_path != e.song.cover_path) changed[now.unique_id] = now
                }
                if (changed.isEmpty()) return@withLock
                original = original.map { changed[it.unique_id] ?: it }
                entries = entries.map { e -> changed[e.song.unique_id]?.let { QueueEntry(it, e.tag, e.userPinned) } ?: e }
                meta.update { m -> Meta(m.queue.map { changed[it.unique_id] ?: it }, m.shuffleMode, m.smartMode, m.tags, m.repeat, m.error) }
                entries.forEachIndexed { i, e -> if (e.song.unique_id in changed) engine.updateItem(i, resolver.resolve(e.song)) }
            }
        }
    }

    fun setRepeat(repeat: Repeat) =meta.update { Meta(it.queue, it.shuffleMode, it.smartMode, it.tags, repeat, it.error) }

    private fun restart() = command {
        gate.withLock {
            currentCoroutineContext().ensureActive()
            if (entries.isEmpty()) return@withLock
            withContext(NonCancellable) {
                applyEntriesLocked(entries, 0, 0, playWhenReady = true, reason = "restart")
            }
        }
    }

    private fun command(block: suspend () -> Unit) {
        smartJob?.cancel()
        job?.cancel()
        job = scope.launch { block() }
    }

    private fun shouldPreservePlaying(): Boolean =
        engine.state.value == PlayerState.Playing || (engine.state.value == PlayerState.Loading && !pausedByHand)

    private fun logQueueMutation(reason: String, beforeState: PlayerState, beforeIdx: Int, beforeSize: Int) {
        val afterIdx = engine.currentIndex.value
        val metaSize = meta.value.queue.size
        val engineSize = engine.queueSize
        val songId = meta.value.queue.getOrNull(afterIdx)?.unique_id?.take(12)
        val mismatch = if (engineSize >= 0 && engineSize != metaSize) " INCONSISTENT(engineSize=$engineSize != metaSize=$metaSize)" else ""
        io.max.paperplay.player.PlayLog.log(
            "controller",
            "queue[$reason]: $beforeState@$beforeIdx($beforeSize) -> ${engine.state.value}@$afterIdx($metaSize) engineSize=$engineSize song=$songId$mismatch",
        )
    }

    private suspend inline fun <T> smartCompute(crossinline block: suspend () -> T): T? =
        withContext(computeDispatcher) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }

    private fun onSmartTrackTransition(before: Song?, beforeMs: Long, idx: Int, current: Song) {
        val bridge = smartBridge ?: return
        val gen = queueGen
        val expectedSongId = current.unique_id
        val m = meta.value
        if (m.repeat == Repeat.ONE) return
        smartJob?.cancel()
        smartJob = scope.launch {
            val head = entries.take(idx + 1)
            val pinnedUpcoming = entries.drop(idx + 1).filter { it.userPinned }
            val existingSmart = entries.drop(idx + 1).filter { !it.userPinned && it.tag != SmartPickKind.NONE }
            val exclude = (head + pinnedUpcoming).map { it.song.unique_id }.toSet()
            val anchor = (pinnedUpcoming.lastOrNull() ?: existingSmart.lastOrNull())?.song ?: current
            val needForRepick = (SMART_TARGET_LOOKAHEAD - pinnedUpcoming.size).coerceAtLeast(1)

            val repicked = if (before != null) {
                val durMs = before.duration_sec * 1000L
                val label = Recommender.labelOf(PlayEvent(before.unique_id, clock(), 0, beforeMs, durMs, null))
                val wasEarlySkip = (label == 0.0)
                smartCompute {
                    bridge.onTrackEnded(
                        song = before,
                        heardMs = beforeMs,
                        durMs = durMs,
                        wasEarlySkip = wasEarlySkip,
                        privateSession = privateSession,
                        mode = m.smartMode,
                        anchor = pinnedUpcoming.lastOrNull()?.song ?: current,
                        needCount = needForRepick,
                        excludeIds = exclude,
                    )
                }
            } else {
                null
            }

            if (repicked != null) {
                applySmartOverlayIfCurrent("smart_repick_incremental", gen, idx, expectedSongId, head + pinnedUpcoming + repicked.map { QueueEntry(it.song, it.kind) })
                return@launch
            }

            if (existingSmart.size < SMART_MIN_LOOKAHEAD) {
                val needRefill = (SMART_TARGET_LOOKAHEAD - pinnedUpcoming.size - existingSmart.size).coerceAtLeast(0)
                if (needRefill > 0) {
                    val excludeAll = exclude + existingSmart.map { it.song.unique_id }
                    val more = smartCompute {
                        bridge.refill(anchor, m.smartMode, needRefill, excludeAll)
                    }.orEmpty()
                    if (more.isNotEmpty()) {
                        applySmartOverlayIfCurrent(
                            "smart_refill_incremental",
                            gen,
                            idx,
                            expectedSongId,
                            head + pinnedUpcoming + existingSmart + more.map { QueueEntry(it.song, it.kind) },
                        )
                    }
                }
            }
        }
    }

    private suspend fun continueWithSmartShuffle(lastSong: Song?, endedMs: Long) {
        val bridge = smartBridge ?: return
        val gen = queueGen
        val m = meta.value
        val cur = lastSong ?: entries.lastOrNull()?.song ?: return
        val exclude = entries.map { it.song.unique_id }.toSet()
        val durMs = cur.duration_sec * 1000L
        val label = Recommender.labelOf(PlayEvent(cur.unique_id, clock(), 0, endedMs, durMs, null))
        val picks = smartCompute {
            bridge.onTrackEnded(
                song = cur,
                heardMs = endedMs,
                durMs = durMs,
                wasEarlySkip = (label == 0.0),
                privateSession = privateSession,
                mode = m.smartMode,
                anchor = cur,
                needCount = SMART_TARGET_LOOKAHEAD,
                excludeIds = exclude,
            ) ?: bridge.refill(cur, m.smartMode, SMART_TARGET_LOOKAHEAD, exclude)
        }.orEmpty()
        if (picks.isEmpty()) return
        gate.withLock {
            currentCoroutineContext().ensureActive()
            if (engine.state.value != PlayerState.Ended || gen != queueGen) return@withLock
            withContext(NonCancellable) {
                val nextIdx = entries.size
                val nextEntries = entries + picks.map { QueueEntry(it.song, it.kind) }
                applyEntriesLocked(nextEntries, nextIdx, 0, playWhenReady = true, reason = "smart_continue_ended")
            }
        }
    }

    private suspend fun applySmartOverlayIfCurrent(
        reason: String,
        gen: Long,
        expectedIdx: Int,
        expectedSongId: String,
        nextEntries: List<QueueEntry>,
    ) {
        if (gen != queueGen || meta.value.shuffleMode != ShuffleMode.SMART) return
        gate.withLock {
            currentCoroutineContext().ensureActive()
            if (gen != queueGen || meta.value.shuffleMode != ShuffleMode.SMART) return@withLock
            if (engine.currentIndex.value != expectedIdx) return@withLock
            if (entries.getOrNull(expectedIdx)?.song?.unique_id != expectedSongId) return@withLock
            withContext(NonCancellable) {
                applyUpcomingEntriesLocked(reason, expectedIdx + 1, nextEntries, meta.value.shuffleMode, meta.value.smartMode)
            }
        }
    }

    /**
     * Replaces only upcoming items from [fromIndex] (>= currentIndex + 1) using [PlayerEngine.replaceUpcoming].
     * Never calls `setQueue` and never touches the active item or play/pause state. Returns false if the engine
     * does not support incremental updates (leaving `entries` and `meta` untouched).
     */
    private suspend fun applyUpcomingEntriesLocked(
        reason: String,
        fromIndex: Int,
        nextEntries: List<QueueEntry>,
        shuffleMode: ShuffleMode,
        smartMode: SmartShuffleMode,
    ): Boolean {
        val upcomingItems = nextEntries.drop(fromIndex).map { resolver.resolve(it.song) }
        val beforeState = engine.state.value
        val beforeIdx = engine.currentIndex.value
        val beforeSize = entries.size
        if (!engine.replaceUpcoming(fromIndex, upcomingItems)) return false
        val order = nextEntries.map { it.song }
        val tags = nextEntries.map { it.tag }
        entries = nextEntries
        resolver.retain(order)
        meta.value = Meta(order, shuffleMode, smartMode, tags, meta.value.repeat, null)
        logQueueMutation(reason, beforeState, beforeIdx, beforeSize)
        return true
    }

    private suspend fun applyEntriesLocked(
        nextEntries: List<QueueEntry>,
        index: Int,
        seekMs: Long,
        playWhenReady: Boolean,
        reason: String,
        shuffleMode: ShuffleMode = meta.value.shuffleMode,
        smartMode: SmartShuffleMode = meta.value.smartMode,
    ) {
        val beforeState = engine.state.value
        val beforeIdx = engine.currentIndex.value
        val beforeSize = entries.size
        val order = nextEntries.map { it.song }
        val tags = nextEntries.map { it.tag }
        val song = order[index]
        entries = nextEntries
        resolver.retain(order)
        meta.value = Meta(order, shuffleMode, smartMode, tags, meta.value.repeat, null)
        try {
            engine.setQueue(order.map(resolver::resolve), index, seekMs.coerceAtLeast(0L), playWhenReady = playWhenReady)
        } catch (t: Throwable) {
            val msg = (t as? AudioEngineUnavailableException)?.message ?: NO_AUDIO_ENGINE_MESSAGE
            meta.update { Meta(it.queue, it.shuffleMode, it.smartMode, it.tags, it.repeat, msg) }
            return
        }
        if (engine.currentIndex.value == index) queueChanges.update { it + 1 }
        logQueueMutation(reason, beforeState, beforeIdx, beforeSize)

        scope.launch {
            runCatching { resolver.fullyDownload(order.drop(index).take(3)) }
            val err = try { resolver.warm(song); null } catch (e: TdError) { e.message }
            if (err != null) {
                val played = kotlinx.coroutines.withTimeoutOrNull(8_000) { engine.state.first { it == PlayerState.Playing } } != null
                if (!played) meta.update { Meta(it.queue, it.shuffleMode, it.smartMode, it.tags, it.repeat, err) }
            }
        }
    }

    internal fun recordPositionSample(pos: Long) = synchronized(this) {
        val step = pos - lastPosMs
        if (step in 1..MAX_LISTEN_STEP_MS) listenedMs += step
        val l = listening
        if (l != null && listenedMs >= RECENT_AFTER_MS && markedFor != l.unique_id && l.remote_id != NETPLAY_REMOTE && !privateSession) {
            markedFor = l.unique_id
            runCatching { repo.markPlayedNow(l) }
        }
        lastPosMs = pos
    }

    internal suspend fun awaitIdleForTest() {
        while (true) {
            val j = job
            val sj = smartJob
            val jActive = j != null && j.isActive
            val sjActive = sj != null && sj.isActive
            if (!jActive && !sjActive) break
            j?.join()
            sj?.join()
        }
    }

    /** Stops playback and releases the player. */
    suspend fun release() {
        smartJob?.cancel()
        saveSession()
        finishListening()
        engine.release()
        resolver.retain(emptyList())
    }
}
