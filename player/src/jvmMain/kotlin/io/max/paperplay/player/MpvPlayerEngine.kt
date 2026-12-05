package io.max.paperplay.player

import com.sun.jna.Pointer
import io.max.paperplay.platform.linux.LinuxAlsaProbe
import io.max.paperplay.platform.linux.LinuxLocale
import io.max.paperplay.player.linux.LinuxOutputBackend
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * libmpv engine for the desktop: any format FFmpeg reads, a real equalizer and bass ([MpvFilters]), correction profiles
 * (an exact response through `firequalizer`) and optional exclusive WASAPI output for bit-perfect playback.
 *
 * mpv runs the queue as a two-entry playlist: the song that plays and, once it has started, the next one appended, so
 * the change from one song to the next has no gap. All decisions run on one thread ([cmd]); the event thread only reads
 * mpv's events and posts work. [options] are extra mpv options set before start (tests pass `ao=null`).
 */
internal class MpvPlayerEngine(
    private val lib: MpvLib,
    private val options: Map<String, String> = emptyMap(),
    private val outputBackend: OutputBackend = OutputBackends.current,
) : PlayerEngine {
    private val _state = MutableStateFlow(PlayerState.Idle)
    private val _positionMs = MutableStateFlow(0L)
    private val _durationMs = MutableStateFlow(0L)
    private val _bufferedMs = MutableStateFlow(0L)
    private val _currentIndex = MutableStateFlow(-1)
    private val _info = MutableStateFlow<OutputInfo?>(null)
    private val _bitPerfectStatus = MutableStateFlow<BitPerfectStatus>(BitPerfectStatus.Off)
    override val state: StateFlow<PlayerState> = _state
    override val positionMs: StateFlow<Long> = _positionMs
    override val durationMs: StateFlow<Long> = _durationMs
    override val bufferedMs: StateFlow<Long> = _bufferedMs
    override val currentIndex: StateFlow<Int> = _currentIndex
    override val outputInfo: StateFlow<OutputInfo?> = _info
    override val supportsBitPerfect: Boolean = true
    override val bitPerfectStatus: StateFlow<BitPerfectStatus> = _bitPerfectStatus

    private val eventThreads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
    /**
     * The mpv that plays the song the app shows. A crossfade opens the next song on [spare], starts it there while this one fades out
     * where it plays, and the two swap roles; everything below reads and drives [ctx] only.
     */
    @Volatile private var ctx: Pointer = newContext()
    /** The other mpv, made at the first crossfade and kept idle between them; null until then. */
    @Volatile private var spare: Pointer? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "mpv-cmd").apply { isDaemon = true } }
    private val http = lazy { StreamHttpServer() }
    @Volatile private var closed = false

    private var queue = emptyList<QueueItem>()
    @Volatile private var trackedQueueSize = 0
    override val queueSize: Int get() = trackedQueueSize
    /** Queue indices in the order mpv holds them: the song that plays, then the one appended after it. */
    private val playlist = ArrayList<Int>()
    private var loaded = false
    @Volatile private var paused = false
    private val tapFeeder = DesktopAudioTapFeeder("desktop-mpv") { url -> if (http.isInitialized()) http.value.localFileOf(url) else null }

    // After a seek the data for the new position may not be there yet (a song still downloading), and the stream can end early.
    // That is not the end of the song: it is opened again at the place that was asked for, twice at most.
    @Volatile private var resumeAtMs = 0L
    private var prematureRetries = 0
    @Volatile private var seekTarget = -1L
    @Volatile private var seekAt = 0L
    @Volatile private var startedAt = 0L
    private var lastPos = -1L

    @Volatile private var eqGains: List<Float>? = null
    @Volatile private var parametricEq: ParametricEqProfile? = null
    @Volatile private var parametricEnabled: Boolean = false
    @Volatile private var bass = 0f
    @Volatile private var normalize = false
    @Volatile private var width = 1f
    @Volatile private var crossfeed = false
    @Volatile private var volume = 1f
    @Volatile private var speed = 1f
    @Volatile private var exclusive = false
    @Volatile private var profile: List<Pair<Double, Double>>? = null
    @Volatile private var plan: MpvFilters.Plan? = null
    @Volatile private var graph: String? = null
    /** OS default output while mpv follows it (audio-device=auto). */
    @Volatile private var defaultOutput: DesktopOutputDevice? = null
    /** The output picked in the app, or null to follow the OS default. */
    @Volatile private var chosenOutput: DesktopOutputDevice? = null
    /** What mpv answered when the filter graph was last set (negative is an error), and the graph; for tests and the log. */
    @Volatile internal var filterResult = 0
    @Volatile internal var lastGraph: String? = null
    @Volatile private var linuxDirectTarget: LinuxAlsaProbe.DirectPcmDevice? = null
    @Volatile private var linuxReservationFailure: String? = null

    /** A configured, running mpv with its own event thread; its events count only while it is [ctx]. */
    private fun newContext(): Pointer {
        LinuxLocale.ensureNumericLocaleC { got ->
            PlayLog.log("mpv", "LC_NUMERIC expected 'C' before mpv_create, got '$got'")
        }
        val c = lib.mpv_create() ?: error("mpv_create failed")
        // No window, no config files or scripts; the player is audio only.
        val base = mapOf(
            "vo" to "null", "video" to "no", "audio-display" to "no", "idle" to "yes", "keep-open" to "no",
            "gapless-audio" to "yes", "audio-pitch-correction" to "yes", "replaygain" to "no", "volume-max" to "100",
            "audio-client-name" to "PaperPlay", "ytdl" to "no", "terminal" to "no", "input-default-bindings" to "no", "load-scripts" to "no",
            "cache-secs" to "30", "network-timeout" to "30",
        )
        (base + options).forEach { (k, v) -> val rc = lib.mpv_set_option_string(c, k, v); if (rc < 0) PlayLog.log("mpv", "option $k=$v: ${lib.mpv_error_string(rc)}") }
        LinuxLocale.ensureNumericLocaleC { got ->
            PlayLog.log("mpv", "LC_NUMERIC expected 'C' before mpv_initialize, got '$got'")
        }
        val rc = lib.mpv_initialize(c)
        if (rc < 0) {
            lib.mpv_terminate_destroy(c)
            error("mpv_initialize failed: ${lib.mpv_error_string(rc)}")
        }
        lib.mpv_request_log_messages(c, "warn")
        lib.mpv_observe_property(c, 1, "time-pos", MpvC.FORMAT_DOUBLE)
        lib.mpv_observe_property(c, 2, "duration", MpvC.FORMAT_DOUBLE)
        lib.mpv_observe_property(c, 3, "pause", MpvC.FORMAT_FLAG)
        lib.mpv_observe_property(c, 4, "demuxer-cache-time", MpvC.FORMAT_DOUBLE)
        eventThreads.add(Thread({ eventLoop(c) }, "mpv-events").apply { isDaemon = true; start() })
        return c
    }

    init {
        // OS default output & hotplug watcher: keeps output info, per-device EQ, and disappearing-device fallback in sync.
        Thread({
            while (!closed) {
                if (outputBackend is LinuxOutputBackend) {
                    cmd {
                        str("audio-device-list")?.let { outputBackend.refreshFromMpvJson(it) }
                        val picked = chosenOutput
                        if (picked != null && outputBackend.all().none { it.id == picked.id }) {
                            chosenOutput = null
                            if (!exclusive || linuxDirectTarget == null) {
                                setProp("audio-device", "auto")
                                spare?.let { setOn(it, "audio-device", "auto") }
                            }
                            PlayLog.log("mpv", "selected output disappeared (${picked.name}); falling back to System default")
                            publishInfo()
                        }
                    }
                }
                val now = outputBackend.current()
                if (now?.id != defaultOutput?.id) { defaultOutput = now; cmd { publishInfo() } }
                try { Thread.sleep(3_000) } catch (_: InterruptedException) { return@Thread }
            }
        }, "mpv-output-watch").apply { isDaemon = true; start() }
    }

    // ---- mpv access

    private fun command(vararg args: String): Boolean {
        val rc = lib.mpv_command(ctx, arrayOf<String?>(*args, null))
        if (rc < 0) PlayLog.log("mpv", "command ${args.firstOrNull()}: ${lib.mpv_error_string(rc)}")
        return rc >= 0
    }

    private fun setProp(name: String, value: String) {
        val rc = lib.mpv_set_property_string(ctx, name, value)
        if (rc < 0) PlayLog.log("mpv", "property $name=$value: ${lib.mpv_error_string(rc)}")
    }

    private fun str(name: String): String? {
        val p = lib.mpv_get_property_string(ctx, name) ?: return null
        return try { p.getString(0, "UTF-8") } finally { lib.mpv_free(p) }
    }

    private fun int(name: String): Int? = str(name)?.toIntOrNull()
    private fun audioDelayMs(): Long = ((str("audio-delay")?.toDoubleOrNull() ?: 0.0) * 1000.0).toLong()

    private fun cmd(block: () -> Unit) {
        if (closed || io.isShutdown) return
        try {
            io.execute { runCatching(block).onFailure { PlayLog.log("mpv", "error: $it") } }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    // ---- events

    /** Events of [c]. Only the active mpv's events move the engine; the other one is opening the next song or fading out. */
    private fun eventLoop(c: Pointer) {
        while (!closed) {
            val ev = lib.mpv_wait_event(c, -1.0)
            val type = ev.getInt(0)
            if (type == MpvC.EVENT_SHUTDOWN) return
            if (type == MpvC.EVENT_LOG_MESSAGE) { ev.getPointer(16)?.let { onLog(it) }; continue }
            if (c !== ctx) continue
            when (type) {
                MpvC.EVENT_NONE -> {}
                MpvC.EVENT_PROPERTY_CHANGE -> ev.getPointer(16)?.let { onProperty(it) }
                MpvC.EVENT_START_FILE -> cmd { if (c === ctx) onStartFile() }
                MpvC.EVENT_FILE_LOADED -> cmd { if (c === ctx) onFileLoaded() }
                MpvC.EVENT_AUDIO_RECONFIG -> cmd { if (c === ctx) onAudioReconfig() }
                MpvC.EVENT_PLAYBACK_RESTART -> cmd {
                    if (c !== ctx) return@cmd
                    // Fast seeking can leave the exclusive buffer corrupt without any under-run being logged (static until pause and play,
                    // which reopens it). Reopen it here, while still muted, once the burst has settled.
                    // The stream was paused across the seek, so the device is not left corrupt and needs no reopening (that took a second of noise).
                    // The seek is done while still paused and muted: open the device afresh (a clean buffer), then resume.
                    if (seekPaused) reloadOutput("seek")
                    endSeekMute(); publishInfo()
                }
                MpvC.EVENT_END_FILE -> { val reason = ev.getPointer(16)?.getInt(0) ?: MpvC.END_EOF; cmd { if (c === ctx) onEndFile(reason) } }
            }
        }
    }

    private val underruns = UnderrunWatch()
    private var lastFormat: String? = null

    /** Opens the sound output again. The `ao-reload` command if this mpv has it, otherwise the exclusive switch off and on. */
    private fun reloadOutput(reason: String) {
        if (!command("ao-reload")) { setProp("audio-exclusive", "no"); setProp("audio-exclusive", "yes") }
        PlayLog.log("mpv", "output reloaded ($reason)")
    }

    /** The output was (re)configured. Records what it is, and in exclusive mode opens it afresh once when the song's format changed. */
    private fun onAudioReconfig() {
        publishInfo()
        val fmt = "${str("audio-params/samplerate")}/${str("audio-params/format")}/${str("audio-params/hr-channels")}"
        PlayLog.log(
            "mpv",
            "output: file $fmt, device ${str("audio-out-params/samplerate")}/${str("audio-out-params/format")}, ao=${str("current-ao")}, " +
                "exclusive=${str("audio-exclusive")}, speed=${str("speed")}",
        )
        val previous = lastFormat
        lastFormat = fmt
        // A different rate or sample format means the exclusive stream was opened for another song: start it clean, once.
        if (exclusive && previous != null && previous != fmt) reloadOutput("format changed from $previous to $fmt")
    }

    private var logWindowStart = 0L
    private var logInWindow = 0
    private var lastLog = ""

    /** mpv_event_log_message: prefix at 0, level at 8, text at 16. Decoder and output warnings go to the activity log, at most a few a second. */
    private fun onLog(p: Pointer) {
        val prefix = p.getPointer(0)?.getString(0, "UTF-8") ?: return
        val text = p.getPointer(16)?.getString(0, "UTF-8")?.trim() ?: return
        // The output has fallen behind for good (heard as static and slow sound): open it again, the way switching bit-perfect off and on does.
        // Under-runs while a seek has the stream paused are expected and do not count.
        if (exclusive && prefix.startsWith("ao") && text.startsWith("Under-run") && !seekPaused && underruns.hit()) {
            cmd { reloadOutput("under-runs"); endSeekMute() }
        }
        val line = "$prefix: $text"
        if (line == lastLog) return
        lastLog = line
        val now = System.currentTimeMillis()
        if (now - logWindowStart > 1_000) { logWindowStart = now; logInWindow = 0 }
        if (++logInWindow <= 4) PlayLog.log("mpv", line.take(200))
    }

    /** mpv_event_property: name at 0, format at 8, data at 16. */
    private fun onProperty(p: Pointer) {
        val name = p.getPointer(0)?.getString(0, "UTF-8") ?: return
        val format = p.getInt(8)
        val data = p.getPointer(16) ?: return
        when (name) {
            "time-pos" -> if (format == MpvC.FORMAT_DOUBLE) {
                val ms = (data.getDouble(0) * 1000).toLong().coerceAtLeast(0)
                if (abs(ms - lastPos) >= 100 || paused) { lastPos = ms; _positionMs.value = ms }
                if (!paused && !seekPaused && loaded) tapFeeder.onPosition(ms, speed)
            }
            "duration" -> if (format == MpvC.FORMAT_DOUBLE) _durationMs.value = (data.getDouble(0) * 1000).toLong().coerceAtLeast(0)
            "demuxer-cache-time" -> if (format == MpvC.FORMAT_DOUBLE) _bufferedMs.value = (data.getDouble(0) * 1000).toLong().coerceAtLeast(0)
            "pause" -> if (format == MpvC.FORMAT_FLAG) {
                paused = data.getInt(0) != 0
                if (loaded && !seekPaused && (_state.value == PlayerState.Playing || _state.value == PlayerState.Paused)) {
                    _state.value = if (paused) PlayerState.Paused else PlayerState.Playing
                    if (paused) tapFeeder.onPause()
                    else tapFeeder.onPlaying(true, _positionMs.value, speed, 0L)
                }
            }
        }
    }

    private fun onStartFile() {
        endSeekMute()
        val pos = int("playlist-playing-pos") ?: 0
        // mpv moved on to the appended song by itself: drop what already played from its list.
        if (pos > 0 && pos < playlist.size) repeat(pos) { playlist.removeAt(0); command("playlist-remove", "0") }
        val first = playlist.firstOrNull() ?: return
        if (_currentIndex.value != first) {
            prematureRetries = 0; seekTarget = -1; resumeAtMs = 0
            _positionMs.value = 0; _durationMs.value = 0; lastPos = -1
            startedAt = System.currentTimeMillis()
        } else if (resumeAtMs > 0L) {
            _positionMs.value = resumeAtMs
        }
        _currentIndex.value = first
        loaded = false
        _state.value = PlayerState.Loading
        tapFeeder.onTrack(str("path") ?: if (first in queue.indices) mrlFor(first) else null)
    }

    private fun onFileLoaded() {
        loaded = true
        _state.value = if (paused) PlayerState.Paused else PlayerState.Playing
        val resume = resumeAtMs
        if (resume > 0) {
            resumeAtMs = 0
            _positionMs.value = resume
            command("seek", "%.3f".format(java.util.Locale.ROOT, resume / 1000.0), "absolute+exact")
        }
        publishInfo()
        prepareNext()
        tapFeeder.onPlaying(!paused, _positionMs.value, speed, audioDelayMs())
        PlayLog.log("mpv", "playing after ${System.currentTimeMillis() - startedAt}ms ${_info.value?.let { "codec=${it.codec} rate=${it.sampleRateHz}Hz" } ?: ""}")
    }

    private fun prepareNext() {
        val next = (playlist.firstOrNull() ?: return) + 1
        if (next !in queue.indices || playlist.size > 1) return
        command("loadfile", mrlFor(next), "append")
        playlist.add(next)
    }

    private fun onEndFile(reason: Int) {
        when (reason) {
            MpvC.END_STOP, MpvC.END_QUIT, MpvC.END_REDIRECT -> return
            MpvC.END_ERROR -> { _state.value = PlayerState.Error; tapFeeder.onStop(); return }
        }
        val now = System.currentTimeMillis()
        val dur = _durationMs.value
        val at = if (seekTarget >= 0 && now - seekAt < 8_000) seekTarget else _positionMs.value
        val cur = playlist.firstOrNull() ?: _currentIndex.value
        if (dur > 10_000 && at < dur - 5_000 && prematureRetries < 2 && cur in queue.indices) {
            prematureRetries++
            resumeAtMs = at
            start(cur, retry = true)
            return
        }
        // With a next song appended mpv carries on by itself. Without one, the end of the queue (or a song that did not get appended).
        if (playlist.size > 1) return
        if (cur + 1 in queue.indices) start(cur + 1) else { loaded = false; _positionMs.value = _durationMs.value; _state.value = PlayerState.Ended; tapFeeder.onStop() }
    }

    // ---- playback

    private fun mrlFor(index: Int): String {
        val item = queue[index]
        return item.source?.let { http.value.register(item.uri, it) } ?: item.uri
    }

    private fun start(index: Int, retry: Boolean = false, startPositionMs: Long = 0L, startPaused: Boolean = false, byHand: Boolean = false) {
        val safePos = startPositionMs.coerceAtLeast(0L)
        // A press or a new queue changes the song at once: a crossfade going on ends (the old song ramps out in a moment).
        endFade(ramp = true)
        // With gapless output the device stays open across `loadfile replace`, and the old song's audio already in its buffer
        // (up to about a second with Bluetooth) played on over the new one (owner, 2 Dec). A change made by hand drops it by
        // opening the output afresh; a song ending by itself keeps its gapless join (that path does not come here with byHand).
        if (byHand && loaded && !paused && !seekPaused && command("ao-reload")) PlayLog.log("mpv", "output reloaded (skip)")
        playlist.clear(); playlist.add(index)
        if (!retry) { prematureRetries = 0; resumeAtMs = safePos; seekTarget = if (safePos > 0L) safePos else -1L }
        _currentIndex.value = index
        startedAt = System.currentTimeMillis()
        _state.value = if (startPaused) PlayerState.Paused else PlayerState.Loading
        loaded = false
        if (!retry) { _positionMs.value = safePos; _durationMs.value = 0; lastPos = if (safePos > 0L) safePos else -1L }
        if (exclusive && !startPaused) setProp("audio-exclusive", "yes")
        paused = startPaused
        setProp("pause", if (startPaused) "yes" else "no")
        command("loadfile", mrlFor(index), "replace")
    }

    override fun setQueue(items: List<QueueItem>, startIndex: Int) = setQueue(items, startIndex, 0L)

    override fun setQueue(items: List<QueueItem>, startIndex: Int, startPositionMs: Long) =
        setQueue(items, startIndex, startPositionMs, playWhenReady = true)

    override fun setQueue(items: List<QueueItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
        val safePos = startPositionMs.coerceAtLeast(0L)
        trackedQueueSize = items.size
        if (items.isNotEmpty()) {
            _currentIndex.value = startIndex.coerceIn(items.indices)
            _positionMs.value = safePos
            if (!playWhenReady) _state.value = PlayerState.Paused
        }
        cmd {
            queue = items
            trackedQueueSize = items.size
            if (items.isEmpty()) {
                endFade(ramp = true)
                command("stop")
                playlist.clear()
                _currentIndex.value = -1
                _positionMs.value = 0L
                _state.value = PlayerState.Idle
                tapFeeder.onStop()
            } else start(startIndex.coerceIn(items.indices), startPositionMs = safePos, startPaused = !playWhenReady, byHand = true)
        }
    }

    override fun restoreQueue(items: List<QueueItem>, startIndex: Int, positionMs: Long) =
        setQueue(items, startIndex, positionMs, playWhenReady = false)

    override fun replaceUpcoming(fromIndex: Int, items: List<QueueItem>): Boolean {
        if (closed || fromIndex <= 0) return false
        trackedQueueSize = fromIndex + items.size
        cmd {
            val cur = _currentIndex.value
            if (queue.isEmpty() || cur !in queue.indices || fromIndex <= cur || fromIndex > queue.size) {
                trackedQueueSize = queue.size
                return@cmd
            }
            queue = queue.take(fromIndex) + items
            trackedQueueSize = queue.size
            if (playlist.size > 1 && playlist[1] >= fromIndex) {
                playlist.removeAt(1)
                command("playlist-remove", "1")
            }
            if (loaded) prepareNext()
        }
        return true
    }

    override fun removeUpcoming(index: Int): Boolean {
        if (closed || index <= 0) return false
        cmd {
            val cur = _currentIndex.value
            if (queue.isEmpty() || cur !in queue.indices || index <= cur || index !in queue.indices) {
                trackedQueueSize = queue.size
                return@cmd
            }
            queue = queue.toMutableList().also { it.removeAt(index) }
            trackedQueueSize = queue.size
            if (playlist.size > 1 && playlist[1] >= index) {
                playlist.removeAt(1)
                command("playlist-remove", "1")
            }
            if (loaded) prepareNext()
        }
        return true
    }

    override fun insertAfter(afterIndex: Int, items: List<QueueItem>): Boolean {
        if (closed || afterIndex < 0 || items.isEmpty()) return false
        cmd {
            val cur = _currentIndex.value
            if (queue.isEmpty() || cur !in queue.indices || afterIndex < cur || afterIndex !in queue.indices) {
                trackedQueueSize = queue.size
                return@cmd
            }
            queue = queue.toMutableList().also { it.addAll(afterIndex + 1, items) }
            trackedQueueSize = queue.size
            if (playlist.size > 1 && playlist[1] > afterIndex) {
                playlist.removeAt(1)
                command("playlist-remove", "1")
            }
            if (loaded) prepareNext()
        }
        return true
    }

    // Exclusive output holds the sound device for this app alone, so it is given back while paused and taken again on play.
    override fun play() = cmd {
        if (exclusive) {
            if (outputBackend is LinuxOutputBackend) applyLinuxDirectRoute(true)
            else setProp("audio-exclusive", "yes")
        }
        if (_state.value == PlayerState.Ended) start(_currentIndex.value) else {
            setProp("pause", "no")
            tapFeeder.onPlaying(true, _positionMs.value, speed, audioDelayMs())
        }
    }
    override fun pause() = cmd {
        // The controller has already faded the volume down: the old song of a crossfade stops at once, the new one keeps full gain.
        endFade(ramp = false)
        // A pause during a seek's own pause sets nothing new in mpv, so the state is set here.
        if (seekPaused) { seekPaused = false; if (loaded) _state.value = PlayerState.Paused }
        setProp("pause", "yes")
        tapFeeder.onPause()
        if (exclusive) {
            if (outputBackend is LinuxOutputBackend) {
                applyLinuxDirectRoute(false)
            } else {
                setProp("audio-exclusive", "no")
            }
            publishInfo()
        }
    }
    override fun next() = cmd { val i = _currentIndex.value; if (i + 1 in queue.indices) start(i + 1, byHand = true) }
    override fun previous() = cmd {
        val i = _currentIndex.value
        if (i > 0 && _positionMs.value <= RESTART_THRESHOLD_MS) start(i - 1, byHand = true)
        else if (i >= 0) { endFade(ramp = true); command("seek", "0", "absolute+exact") }
    }
    @Volatile private var pendingSeek = Long.MIN_VALUE
    @Volatile private var seekMuted = false

    override fun seek(positionMs: Long) {
        pendingSeek = positionMs
        cmd {
            // A burst of seeks (dragging, tapping lyrics) is cut to the last one: each seek in exclusive output restarts the device
            // buffer, and restarting it again and again is heard as static.
            if (pendingSeek != positionMs) return@cmd
            if (loaded && exclusive) Thread.sleep(SEEK_SETTLE_MS)
            if (pendingSeek != positionMs) return@cmd
            endFade(ramp = true)
            seekTarget = positionMs; seekAt = System.currentTimeMillis()
            // Nothing loaded yet (a session being restored): remember the place, the song is opened there once it has loaded.
            if (!loaded) { resumeAtMs = positionMs.coerceAtLeast(0); return@cmd }
            // Exclusive output has no mixer to hide the jump: mute across it, and unmute when playback has restarted.
            // The stream is also paused, so the device is not left starved while the seek decodes (that was the static).
            if (exclusive && !seekMuted) {
                setProp("mute", "yes"); seekMuted = true
                if (!paused) { seekPaused = true; setProp("pause", "yes") }
            }
            if (exclusive) {
                // Safety: never stay paused or muted if the restart event does not come.
                val at = seekAt
                Thread { Thread.sleep(SEEK_RESUME_LIMIT_MS); cmd { if (seekAt == at) endSeekMute() } }.apply { isDaemon = true; name = "seek-resume" }.start()
            }
            command("seek", "%.3f".format(java.util.Locale.ROOT, positionMs.coerceAtLeast(0) / 1000.0), "absolute+exact")
            tapFeeder.onSeek(positionMs.coerceAtLeast(0L))
        }
    }

    /** Paused only for the seek, so the player state shows no pause and the stream resumes when the seek is done. */
    @Volatile private var seekPaused = false

    private fun endSeekMute() {
        if (seekPaused) { seekPaused = false; setProp("pause", "no") }
        if (seekMuted) { seekMuted = false; setProp("mute", "no") }
    }

    // ---- sound settings

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        cmd { applyVolumes(); publishInfo() }
    }

    // ---- crossfade: the next song opens on the spare mpv and fades in there while this one fades out, then they swap (see Crossfader)

    /** The two mpvs of a crossfade, from the moment the next song starts opening until the old one has stopped; null otherwise. */
    @Volatile private var xfOut: Pointer? = null
    @Volatile private var xfIn: Pointer? = null
    @Volatile private var outGain = 1f
    @Volatile private var inGain = 1f
    /** The queue index and song the spare mpv opened. */
    @Volatile private var incoming = -1
    @Volatile private var incomingItem: QueueItem? = null
    private class Opening(val index: Int, val item: QueueItem, val mrl: String, val device: String)
    /** One thread for the crossfade steps, so opening, the fade and its end never run at the same time. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val fadeDispatcher = kotlinx.coroutines.Dispatchers.Default.limitedParallelism(1)
    private val fadeScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + fadeDispatcher)
    private val crossfader = Crossfader(fadeScope)

    /** mpv's volume is cubic (100 x the cube root of the amplitude), so fades are given as amplitudes and turned into it here. */
    private fun mpvVolume(amplitude: Float): String =
        "%.2f".format(java.util.Locale.ROOT, Math.cbrt(amplitude.coerceIn(0f, 1f).toDouble()) * 100)

    private fun speedText(): String = "%.3f".format(java.util.Locale.ROOT, speed)

    private fun setOn(c: Pointer, name: String, value: String) { if (!closed) lib.mpv_set_property_string(c, name, value) }

    private fun strOf(c: Pointer, name: String): String? {
        if (closed) return null
        val p = lib.mpv_get_property_string(c, name) ?: return null
        return try { p.getString(0, "UTF-8") } finally { lib.mpv_free(p) }
    }

    /**
     * The listener's volume on the mpv that plays or, during a crossfade, on both, each times its fade gain. Straight to mpv (it is
     * thread safe): a fade step must not wait behind a queued command.
     */
    private fun applyVolumes() {
        if (closed) return
        if (exclusive && outputBackend is LinuxOutputBackend && linuxDirectTarget != null) {
            setOn(ctx, "volume", "100")
            return
        }
        val o = xfOut; val i = xfIn
        if (o != null && i != null) {
            setOn(o, "volume", mpvVolume(volume * outGain))
            setOn(i, "volume", mpvVolume(volume * inGain))
        } else setOn(ctx, "volume", mpvVolume(volume))
    }

    /** Runs [block] on the command thread and waits for it; null when the engine is closing or the thread did not answer in time. */
    private fun <T> onCmd(block: () -> T?): T? {
        if (closed) return null
        val f = java.util.concurrent.CompletableFuture<T?>()
        cmd { f.complete(runCatching(block).onFailure { PlayLog.log("mpv", "error: $it") }.getOrNull()) }
        return runCatching { f.get(2, TimeUnit.SECONDS) }.getOrNull()
    }

    /** Ends a crossfade or one being prepared (on the command thread). Without [ramp] the old song stops at once (a pause). */
    private fun endFade(ramp: Boolean) {
        if (xfIn == null && xfOut == null) return
        if (!ramp) xfOut?.takeIf { it !== ctx }?.let { setOn(it, "pause", "yes") }
        fadeScope.launch { crossfader.stop(ramp) }
    }

    override suspend fun crossfadeToNext(fadeMs: Long, readyWithinMs: Long, onStart: () -> Unit): Boolean {
        if (closed || exclusive || paused || !loaded || volume <= 0f) return false
        return kotlinx.coroutines.withContext(fadeDispatcher) { crossfader.crossfade(players, fadeMs, readyWithinMs, onStart) }
    }

    private val players = object : CrossfadePlayers {
        override suspend fun openIncoming(): Boolean {
            if (xfOut != null || xfIn != null) return false
            val plan = onCmd {
                val cur = playlist.firstOrNull()
                if (cur == null || cur + 1 !in queue.indices || paused || !loaded || exclusive) null
                else Opening(cur + 1, queue[cur + 1], mrlFor(cur + 1), str("audio-device") ?: "auto")
            } ?: return false
            if (closed) return false
            val b = spare ?: newContext().also { spare = it }
            incoming = plan.index
            incomingItem = plan.item
            outGain = 1f; inGain = 0f
            xfOut = ctx; xfIn = b
            setOn(b, "volume", "0")
            setOn(b, "pause", "yes")
            setOn(b, "audio-device", plan.device)
            setOn(b, "speed", speedText())
            setOn(b, "af", MpvFilters.afValue(graph))
            if (closed || lib.mpv_command(b, arrayOf("loadfile", plan.mrl, "replace", null)) < 0) return false
            while (true) {
                if (strOf(b, "time-pos")?.toDoubleOrNull() != null && strOf(b, "seeking") == "no") return true
                kotlinx.coroutines.delay(10)
            }
        }

        override fun remainingMs(): Long {
            val o = xfOut ?: return -1
            val pos = strOf(o, "time-pos")?.toDoubleOrNull() ?: return -1
            val dur = strOf(o, "duration")?.toDoubleOrNull() ?: return -1
            return ((dur - pos) * 1000 / speed).toLong()
        }

        override fun swap(onStart: () -> Unit): Boolean = onCmd { swapNow(onStart) } ?: false

        override fun setGains(outgoing: Float, incoming: Float) { outGain = outgoing; inGain = incoming; applyVolumes() }

        override fun stopOutgoing() {
            val o = xfOut ?: return
            if (o !== ctx) { setOn(o, "volume", "0"); if (!closed) lib.mpv_command(o, arrayOf("stop", null)) }
            xfOut = null; xfIn = null; outGain = 1f; inGain = 1f
            applyVolumes()
        }

        override fun dropIncoming() {
            // Only a song that was opened and never started; a fade already going on is not touched.
            if (incoming < 0) return
            val b = xfIn
            if (b != null && b !== ctx) { setOn(b, "volume", "0"); if (!closed) lib.mpv_command(b, arrayOf("stop", null)) }
            xfOut = null; xfIn = null; outGain = 1f; inGain = 1f; incoming = -1; incomingItem = null
            applyVolumes()
        }
    }

    /** For tests: the file each mpv has open, the active one first (null for none). */
    internal fun openFiles(): List<String?> = listOf(strOf(ctx, "path"), spare?.let { strOf(it, "path") })

    /**
     * The players swap roles (command thread): the spare mpv, with the next song open and silent, becomes [ctx] and starts; the old
     * one keeps playing its song, which now ends there instead of running on into the next. False when anything changed meanwhile.
     */
    private fun swapNow(onStart: () -> Unit): Boolean {
        val a = xfOut; val b = xfIn; val n = incoming
        if (closed || a == null || b == null || a !== ctx || paused || seekPaused || !loaded || exclusive) return false
        if (playlist.firstOrNull()?.plus(1) != n || n !in queue.indices || queue[n] !== incomingItem) return false
        while (playlist.size > 1) { playlist.removeAt(1); command("playlist-remove", "1") }
        runCatching(onStart)
        spare = a
        ctx = b
        playlist.clear(); playlist.add(n)
        prematureRetries = 0; seekTarget = -1; resumeAtMs = 0; lastPos = -1; lastFormat = null
        startedAt = System.currentTimeMillis()
        _currentIndex.value = n
        _positionMs.value = 0
        _durationMs.value = ((str("duration")?.toDoubleOrNull() ?: 0.0) * 1000).toLong().coerceAtLeast(0)
        loaded = true
        paused = false
        _state.value = PlayerState.Playing
        setProp("pause", "no")
        publishInfo()
        prepareNext()
        tapFeeder.onTrack(str("path"))
        tapFeeder.onPlaying(true, 0L, speed, audioDelayMs())
        PlayLog.log("mpv", "crossfade: \"${queue[n].title}\" started on the other player")
        incoming = -1; incomingItem = null
        return true
    }

    override fun setSpeed(speed: Float) {
        this.speed = speed.coerceIn(0.5f, 2f)
        tapFeeder.onSpeed(this.speed)
        cmd { setProp("speed", speedText()); spare?.let { setOn(it, "speed", speedText()) }; publishInfo() }
    }

    override fun setEqualizer(gainsDb: List<Float>?) { eqGains = gainsDb; cmd { applyFilters() } }
    override fun setParametricEq(profile: ParametricEqProfile?, enabled: Boolean) {
        parametricEq = profile
        parametricEnabled = enabled
        cmd { applyFilters() }
    }
    override fun setBass(db: Float) { bass = db; cmd { applyFilters() } }
    override fun setNormalize(on: Boolean) { normalize = on; cmd { applyFilters() } }
    override fun setStereoWidth(width: Float) { this.width = width.coerceIn(0.5f, 1.6f); cmd { applyFilters() } }
    /** Only the crossfeed bit (4) means anything here; dynamic bass and the de-esser are phone engine options. */
    override fun setEngineOptions(bits: Int) { crossfeed = bits and 4 != 0; cmd { applyFilters() } }
    override fun setCorrectionProfile(text: String?) { profile = text?.let { CorrectionProfile.parse(it) }; cmd { applyFilters() } }

    override fun setOutputDevice(id: String?) {
        cmd {
            str("audio-device-list")?.let { outputBackend.refreshFromMpvJson(it) }
            val resolved = id?.let { want -> outputBackend.all().firstOrNull { it.id == want } }
            chosenOutput = resolved
            if (id != null && resolved == null) {
                PlayLog.log("mpv", "requested output $id not found; falling back to ${outputBackend.defaultDeviceLabel}")
            }
            if (exclusive && outputBackend is LinuxOutputBackend) {
                applyLinuxDirectRoute(true)
            } else {
                val spec = resolved?.let { outputBackend.mpvDeviceSpec(it) } ?: "auto"
                // A device that is gone (unpaired, unplugged) falls back to system default rather than to silence.
                setProp("audio-device", spec)
                spare?.let { setOn(it, "audio-device", spec) }
            }
            PlayLog.log("mpv", "output device: ${resolved?.name ?: outputBackend.defaultDeviceLabel}")
            publishInfo()
        }
    }

    override fun setBitPerfect(on: Boolean) {
        setExclusiveOutput(on)
    }

    override fun setExclusiveOutput(on: Boolean) {
        exclusive = on
        _bitPerfectStatus.value = if (on) BitPerfectStatus.Standby(reason = "Exclusive output requested") else BitPerfectStatus.Off
        // Bit-perfect needs the device opened at each song's own rate. "yes" would keep the first song's rate and convert every later song to it.
        cmd {
            if (on) endFade(ramp = true)
            setProp("gapless-audio", if (on) "weak" else "yes")
            if (outputBackend is LinuxOutputBackend) {
                applyLinuxDirectRoute(on)
            } else {
                setProp("audio-exclusive", if (on) "yes" else "no")
            }
            applyFilters()
            applyVolumes()
        }
    }

    private fun applyLinuxDirectRoute(enable: Boolean) {
        val linux = outputBackend as? LinuxOutputBackend ?: return
        if (options["ao"] == "null") return
        if (!enable) {
            linuxDirectTarget = null
            linuxReservationFailure = null
            linux.reservation.releaseAll()
            setProp("ao", "")
            val fallbackSpec = chosenOutput?.let { linux.mpvDeviceSpec(it) } ?: "auto"
            setProp("audio-device", fallbackSpec)
            setProp("audio-pitch-correction", "yes")
            return
        }
        val target = linux.resolveDirectAlsaDevice(chosenOutput?.id)
        if (target == null) {
            linuxDirectTarget = null
            linuxReservationFailure = "No direct hardware audio device found"
            return
        }
        val res = linux.reservation.acquire(target.cardIndex)
        if (!res.granted) {
            linuxDirectTarget = null
            linuxReservationFailure = res.reason ?: "Sound server refused to release device (device busy)"
            PlayLog.log("mpv", "bit-perfect reservation denied: $linuxReservationFailure")
            return
        }
        linuxDirectTarget = target
        linuxReservationFailure = null
        setProp("ao", "alsa")
        setProp("audio-device", target.mpvDeviceSpec)
        setProp("audio-pitch-correction", "no")
        setProp("volume", "100")
    }

    private fun buildParametricAf(profile: ParametricEqProfile): String? {
        if (!profile.hasActiveShaping()) return null
        val parts = ArrayList<String>()
        val effPreamp = NativeEqMath.evalResponse(48000, profile, floatArrayOf(1000f)).effectivePreampDb
        if (abs(effPreamp) >= 0.05f) {
            parts.add("volume=${"%.3f".format(java.util.Locale.ROOT, effPreamp)}dB")
        }
        for (raw in profile.bands.take(ParametricEqProfile.MAX_PEQ_BANDS)) {
            val b = raw.clamped()
            if (!b.enabled) continue
            if (b.type.usesGain && abs(b.gainDb) < 0.05f) continue
            val f = "%.2f".format(java.util.Locale.ROOT, b.freqHz)
            val q = "%.3f".format(java.util.Locale.ROOT, b.q)
            val g = "%.3f".format(java.util.Locale.ROOT, b.gainDb)
            val filter = when (b.type) {
                PeqFilterType.PK -> "equalizer=f=$f:t=q:w=$q:g=$g"
                PeqFilterType.LSC -> "lowshelf=f=$f:t=q:w=$q:g=$g"
                PeqFilterType.HSC -> "highshelf=f=$f:t=q:w=$q:g=$g"
                PeqFilterType.LP -> "lowpass=f=$f:t=q:w=$q:p=2"
                PeqFilterType.HP -> "highpass=f=$f:t=q:w=$q:p=2"
                PeqFilterType.BP -> "bandpass=f=$f:t=q:w=$q"
            }
            parts.add(filter)
        }
        if (parts.isEmpty()) return null
        if (profile.limiterEnabled) parts.add("alimiter=limit=0.944:attack=1:release=50:level=0")
        return parts.joinToString(",")
    }

    private fun applyFilters() {
        val g = if (exclusive) {
            plan = null
            null
        } else {
            val peq = parametricEq
            val peqActive = parametricEnabled && peq != null && peq.hasActiveShaping()
            if (peqActive && peq != null) {
                plan = null
                buildParametricAf(peq)
            } else {
                val p = MpvFilters.plan(eqGains, bass)
                plan = p
                MpvFilters.graph(p, normalize, profile, width, crossfeed)
            }
        }
        graph = g
        val rc = lib.mpv_set_property_string(ctx, "af", MpvFilters.afValue(g))
        // A song fading out on the other mpv keeps sounding like the rest.
        spare?.let { setOn(it, "af", MpvFilters.afValue(g)) }
        filterResult = rc; lastGraph = g
        if (rc < 0) PlayLog.log("mpv", "audio filters refused (${lib.mpv_error_string(rc)}): $g")
        publishInfo()
    }

    // ---- output info

    private fun deviceName(): String {
        val id = str("audio-device")
        if (id == null || id == "auto") return defaultOutput?.name ?: "System default output"
        chosenOutput?.takeIf { id == outputBackend.mpvDeviceSpec(it) }?.let { return it.name }
        val json = str("audio-device-list") ?: return id
        val m = Regex("\"name\":\"((?:[^\"\\\\]|\\\\.)*)\",\"description\":\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(json)
            .firstOrNull { it.groupValues[1].replace("\\\\", "\\") == id }
        return m?.groupValues?.get(2)?.takeIf { it.isNotBlank() } ?: if (id == "auto") "System default output" else id
    }

    private fun publishInfo() {
        val isLinux = outputBackend is LinuxOutputBackend
        if (isLinux) {
            str("audio-device-list")?.let { outputBackend.refreshFromMpvJson(it) }
        }
        val srcFmt = str("audio-params/format"); val srcRate = int("audio-params/samplerate"); val srcCh = int("audio-params/channel-count")
        val outFmt = str("audio-out-params/format"); val outRate = int("audio-out-params/samplerate"); val outCh = int("audio-out-params/channel-count")
        val ao = str("current-ao")
        val rawDevId = str("audio-device")?.takeIf { it.isNotBlank() } ?: "auto"
        // What mpv really has set, not what this class last asked for.
        val exclusiveNow = if (isLinux) {
            exclusive && ao == "alsa" && rawDevId.startsWith("alsa/hw:") && linuxDirectTarget != null
        } else {
            str("audio-exclusive") == "yes"
        }
        val linuxHwVerification = if (isLinux && exclusiveNow) {
            val target = linuxDirectTarget!!
            LinuxAlsaProbe.verifyActiveOwnership(
                targetCardIndex = target.cardIndex,
                targetPcmIndex = target.pcmIndex,
            )
        } else null
        val linuxUnverifiedReason = if (isLinux) {
            when {
                linuxReservationFailure != null -> linuxReservationFailure
                !exclusive -> outputBackend.standardOutputNote
                ao == "pipewire" || rawDevId.startsWith("pipewire") -> "PipeWire is mixing"
                ao == "pulse" || rawDevId.startsWith("pulse") -> "PulseAudio is mixing"
                linuxHwVerification != null && !linuxHwVerification.verified -> linuxHwVerification.reason
                ao != null && ao != "alsa" -> "Output driver ($ao) is not direct ALSA hardware"
                else -> outputBackend.standardOutputNote
            }
        } else null
        val effects = buildList {
            val peq = parametricEq
            if (!exclusiveNow && parametricEnabled && peq != null && peq.hasActiveShaping()) {
                add("Parametric EQ (${peq.bands.count { it.enabled }} bands)")
            }
            val p = plan
            if (p != null && p.bands.any { abs(it) >= 0.05 }) add("Equalizer")
            if (p != null && p.bassDb >= 0.05) add("Bass +${"%.1f".format(java.util.Locale.ROOT, p.bassDb)} dB")
            if (profile != null) add("Correction profile")
            if (normalize) add("Normalise")
            if (crossfeed) add("Crossfeed")
            if (abs(width - 1f) >= 0.02f) add("Stereo width ${(width * 100).toInt()}%")
            if (speed != 1f) add("Speed ${speed}x")
            if (volume < 0.995f && !(isLinux && exclusiveNow)) add("Volume ${(volume * 100).toInt()}%")
        }
        val devName = deviceName()
        val evaluated = MpvBitPerfectBridge.evaluate(
            codec = str("audio-codec-name")?.takeIf { it.isNotBlank() }?.uppercase(),
            bitrateKbps = str("audio-bitrate")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { (it / 1000).toInt() },
            srcFmt = srcFmt,
            srcRate = srcRate,
            srcCh = srcCh,
            outFmt = outFmt,
            outRate = outRate,
            outCh = outCh,
            ao = ao,
            exclusiveNow = exclusiveNow,
            exclusiveRequested = exclusive,
            deviceName = devName,
            effects = effects,
            curvePeakDb = plan?.peakDb,
            lowTrimDb = plan?.lowTrimDb,
            highTrimDb = plan?.highTrimDb,
            isLinux = isLinux,
            linuxAlsaDirectVerified = linuxHwVerification?.verified == true,
            linuxHwParams = linuxHwVerification?.hwParams,
            linuxUnverifiedReason = linuxUnverifiedReason,
            standardOutputNote = outputBackend.standardOutputNote,
        )
        val dev = if (rawDevId == "auto") defaultOutput else chosenOutput?.takeIf { rawDevId == outputBackend.mpvDeviceSpec(it) }
        val devKey = dev?.let { outputBackend.stableDeviceKey(it) } ?: "desktop:$rawDevId"
        _info.value = evaluated.outputInfo.copy(deviceKey = devKey, bluetooth = dev?.bluetooth == true)
        _bitPerfectStatus.value = evaluated.status
    }

    override fun release() {
        if (closed) return
        crossfader.releaseNow()
        players.dropIncoming()
        fadeScope.cancel()
        closed = true
        tapFeeder.release()
        if (outputBackend is LinuxOutputBackend) {
            outputBackend.reservation.releaseAll()
        }
        val all = listOfNotNull(ctx, spare)
        all.forEach { lib.mpv_wakeup(it) }
        eventThreads.forEach { it.join(2000) }
        io.shutdown()
        io.awaitTermination(2, TimeUnit.SECONDS)
        all.forEach { lib.mpv_terminate_destroy(it) }
        if (http.isInitialized()) http.value.close()
    }

    private companion object {
        const val RESTART_THRESHOLD_MS = 3000L
        /** Seeks closer together than this are one seek, to the last place. */
        const val SEEK_SETTLE_MS = 80L
        /** A seek never keeps the stream paused longer than this, even if the restart event does not come. */
        const val SEEK_RESUME_LIMIT_MS = 1_500L
    }
}

/** Pure JVM helper computing desktop [OutputInfo] + [BitPerfectStatus] via [BitPerfectEvaluator]. */
internal object MpvBitPerfectBridge {
    data class Result(val outputInfo: OutputInfo, val status: BitPerfectStatus)

    fun parsePcmFormat(fmt: String?, rateHz: Int?, ch: Int?): PcmFormat? {
        if (fmt.isNullOrBlank() || rateHz == null || rateHz <= 0 || ch == null || ch <= 0) return null
        val norm = fmt.lowercase()
        return when {
            norm == "u8" || norm == "u8p" -> PcmFormat(rateHz, 8, 8, 8, SampleEncoding.PCM_INT, ch)
            norm == "s16" || norm == "s16p" -> PcmFormat(rateHz, 16, 16, 16, SampleEncoding.PCM_INT, ch)
            norm == "s24" || norm == "s24p" -> PcmFormat(rateHz, 24, 24, 24, SampleEncoding.PCM_INT, ch)
            norm == "s32" || norm == "s32p" -> PcmFormat(rateHz, 32, 32, 32, SampleEncoding.PCM_INT, ch)
            norm == "float" || norm == "floatp" || norm == "flt" || norm == "fltp" ->
                PcmFormat(rateHz, 32, 32, 32, SampleEncoding.PCM_FLOAT, ch)
            norm == "double" || norm == "dblp" || norm == "dbl" ->
                PcmFormat(rateHz, 64, 64, 64, SampleEncoding.PCM_FLOAT, ch)
            else -> null
        }
    }

    fun evaluate(
        codec: String?,
        bitrateKbps: Int?,
        srcFmt: String?,
        srcRate: Int?,
        srcCh: Int?,
        outFmt: String?,
        outRate: Int?,
        outCh: Int?,
        ao: String?,
        exclusiveNow: Boolean,
        exclusiveRequested: Boolean,
        deviceName: String,
        effects: List<String>,
        curvePeakDb: Double? = null,
        lowTrimDb: Double? = null,
        highTrimDb: Double? = null,
        isLinux: Boolean = false,
        linuxAlsaDirectVerified: Boolean = false,
        linuxHwParams: LinuxAlsaProbe.AlsaHwParams? = null,
        linuxUnverifiedReason: String? = null,
        standardOutputNote: String = "Windows mixes sound at the format set in Sound settings.",
    ): Result {
        val srcPcm = parsePcmFormat(srcFmt, srcRate, srcCh)
        val linuxOutPcm = if (isLinux && linuxAlsaDirectVerified && linuxHwParams != null &&
            linuxHwParams.rateHz != null && linuxHwParams.channels != null && linuxHwParams.bitDepth != null && linuxHwParams.containerBits != null
        ) {
            PcmFormat(
                sampleRateHz = linuxHwParams.rateHz!!,
                sourceBitDepth = linuxHwParams.bitDepth!!,
                wireBitDepth = linuxHwParams.bitDepth!!,
                containerBits = linuxHwParams.containerBits!!,
                encoding = if (linuxHwParams.isFloat) SampleEncoding.PCM_FLOAT else SampleEncoding.PCM_INT,
                channels = linuxHwParams.channels!!,
            )
        } else null
        val outPcm = if (isLinux) linuxOutPcm else parsePcmFormat(outFmt, outRate, outCh)
        val effectiveOutRate = if (isLinux) linuxHwParams?.rateHz else outRate
        val effectiveOutCh = if (isLinux) linuxHwParams?.channels else outCh

        val transport = if (isLinux) {
            val verified = exclusiveNow && linuxAlsaDirectVerified && linuxOutPcm != null
            TransportInfo(
                kind = if (verified) TransportKind.LINUX_ALSA_DIRECT else TransportKind.NONE,
                verified = verified,
                deviceName = deviceName,
                protocolVersion = ao,
                confirmedRateHz = effectiveOutRate?.takeIf { it > 0 },
                confirmedBitDepth = outPcm?.wireBitDepth,
                confirmedContainerBits = outPcm?.containerBits,
                unverifiedReason = if (!verified) (linuxUnverifiedReason ?: standardOutputNote) else null,
            )
        } else {
            val isWasapi = ao?.startsWith("wasapi") == true
            val wasapiExclusive = exclusiveNow && isWasapi
            TransportInfo(
                kind = if (wasapiExclusive) TransportKind.WASAPI_EXCLUSIVE else TransportKind.NONE,
                verified = wasapiExclusive,
                deviceName = deviceName,
                protocolVersion = ao,
                confirmedRateHz = outRate?.takeIf { it > 0 },
                confirmedBitDepth = outPcm?.wireBitDepth,
                confirmedContainerBits = outPcm?.containerBits,
                unverifiedReason = when {
                    !exclusiveNow -> "Windows mixes sound at the format set in Sound settings. Turn on exclusive output for bit-perfect playback."
                    !isWasapi && ao != null -> "Output driver ($ao) is not WASAPI exclusive."
                    else -> null
                },
            )
        }
        val verdict = BitPerfectEvaluator.evaluate(
            transport = transport,
            source = srcPcm,
            output = outPcm,
            effects = effects,
            requestedOn = exclusiveRequested,
        )
        val details = buildList {
            if (srcFmt != null) add("Decoder output" to "$srcFmt, ${srcRate ?: "?"} Hz, ${srcCh ?: "?"} ch")
            if (isLinux) {
                if (linuxHwParams != null && !linuxHwParams.closed) {
                    add("ALSA hw_params" to "${linuxHwParams.formatRaw ?: "?"}, ${linuxHwParams.rateHz ?: "?"} Hz, ${linuxHwParams.channels ?: "?"} ch")
                } else if (outFmt != null) {
                    add("Device format" to "$outFmt, ${outRate ?: "?"} Hz, ${outCh ?: "?"} ch" + if (ao != null) " ($ao)" else "")
                }
            } else if (outFmt != null) {
                add("Device format" to "$outFmt, ${outRate ?: "?"} Hz, ${outCh ?: "?"} ch" + if (ao != null) " (${if (transport.kind == TransportKind.WASAPI_EXCLUSIVE) "WASAPI exclusive" else ao})" else "")
            }
            if (curvePeakDb != null && lowTrimDb != null && highTrimDb != null) {
                add("Curve peak" to "%+.1f dB".format(java.util.Locale.ROOT, curvePeakDb))
                add("Level trim" to "bass %+.1f dB, rest %+.1f dB".format(java.util.Locale.ROOT, lowTrimDb, highTrimDb))
            }
        }
        val info = OutputInfo(
            codec = codec,
            sampleRateHz = srcRate?.takeIf { it > 0 },
            channels = srcCh?.takeIf { it > 0 },
            bitrateKbps = bitrateKbps,
            bitDepth = srcPcm?.sourceBitDepth,
            device = deviceName,
            outputRateHz = effectiveOutRate?.takeIf { it > 0 } ?: outRate?.takeIf { it > 0 },
            effects = effects,
            bitPerfect = verdict.bitPerfect,
            note = verdict.note,
            details = details,
            transport = transport,
        )
        val transportLabel = if (isLinux) "ALSA direct" else "WASAPI exclusive"
        val status = when {
            !exclusiveRequested -> BitPerfectStatus.Off
            verdict.bitPerfect && effectiveOutRate != null && outPcm != null -> BitPerfectStatus.Active(
                transportLabel = transportLabel,
                sampleRateHz = effectiveOutRate,
                bitDepth = outPcm.wireBitDepth,
                deviceName = deviceName,
            )
            effects.isNotEmpty() -> BitPerfectStatus.Bypassed(verdict.note)
            else -> BitPerfectStatus.Fallback(verdict.note)
        }
        return Result(info, status)
    }
}
