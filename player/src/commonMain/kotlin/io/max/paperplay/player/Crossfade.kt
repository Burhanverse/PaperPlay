package io.max.paperplay.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Gains of a crossfade at progress t (0 to 1), as amplitudes. Equal power (cos/sin), so two different songs keep their loudness
 * through the middle, but the two gains together never pass [HEADROOM] (+1 dB): two in-phase signals cannot clip the output.
 * At the middle this sits about 2 dB under full power instead of 3 dB over it.
 */
object CrossfadeCurve {
    const val HEADROOM = 1.122f

    private fun scale(a: Float, b: Float): Float = (HEADROOM / (a + b)).coerceAtMost(1f)

    fun outGain(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        val a = cos(x * PI / 2).toFloat(); val b = sin(x * PI / 2).toFloat()
        return (a * scale(a, b)).coerceIn(0f, 1f)
    }

    fun inGain(t: Float): Float = outGain(1f - t)
}

/**
 * A second, short-lived player that keeps the song that is leaving sounding while it fades out. Engines that can crossfade make one
 * per change of song; it plays the same file from the same place, through the same filters, and is thrown away after the fade.
 */
internal interface FadeTail {
    /** Opens the song paused at [positionMs]; true once it can start at once, false when it could not within [timeoutMs]. */
    suspend fun load(positionMs: Long, timeoutMs: Long): Boolean
    fun start()
    /** Amplitude 0 to 1 (the listener's volume already in it). */
    fun setVolume(volume: Float)
    fun release()
}

/**
 * Runs the hand-over from the main player to a [FadeTail] and the tail's fade-out. Only one tail lives at a time; nothing runs while
 * no crossfade is going on.
 */
internal class Crossfader(private val scope: CoroutineScope) {
    private var job: Job? = null
    private var tail: FadeTail? = null
    private var tailVolume = 0f

    /**
     * Loads a tail of the song now playing a little ahead of the main player ([leadMs]), starts it when the main player gets there,
     * and moves the sound over to it in [HANDOVER_MS] (two copies of the same song, so a straight line keeps the level and nothing
     * clicks). The main player is left silent ([setMainGain] 0); the tail then fades out over [fadeMs]. False when the tail could not
     * be ready in time: nothing was changed.
     */
    suspend fun handover(
        make: () -> FadeTail?,
        volume: Float,
        fadeMs: Long,
        leadMs: Long,
        mainPositionMs: () -> Long,
        setMainGain: (Float) -> Unit,
    ): Boolean {
        stop()
        val t = runCatching(make).getOrNull() ?: return false
        val target = mainPositionMs() + leadMs
        val ready = try {
            t.load(target, leadMs + LOAD_SLACK_MS) && waitFor(target, leadMs, mainPositionMs)
        } catch (e: CancellationException) {
            runCatching { t.release() }
            throw e
        } catch (e: Exception) {
            PlayLog.log("crossfade", "tail failed: $e")
            false
        }
        if (!ready) {
            PlayLog.log("crossfade", "tail not ready in time, plain change of song")
            runCatching { t.release() }
            return false
        }
        withContext(NonCancellable) {
            t.setVolume(0f)
            t.start()
            for (i in 1..HANDOVER_STEPS) {
                val x = i.toFloat() / HANDOVER_STEPS
                setMainGain(1f - x)
                t.setVolume(volume * x)
                delay(HANDOVER_MS / HANDOVER_STEPS)
            }
        }
        tail = t
        tailVolume = volume
        job = scope.launch {
            try {
                val steps = (fadeMs / STEP_MS).coerceAtLeast(1)
                for (i in 1..steps) {
                    t.setVolume(volume * CrossfadeCurve.outGain(i.toFloat() / steps))
                    delay(STEP_MS)
                }
            } finally {
                withContext(NonCancellable) { if (tail === t) { tail = null; runCatching { t.release() } } }
            }
        }
        return true
    }

    /** Ends a running tail at once, with a short ramp so it does not click. */
    fun stop() {
        val t = tail ?: return
        tail = null
        job?.cancel()
        job = null
        val from = tailVolume
        scope.launch(NonCancellable) {
            runCatching {
                for (i in 1..STOP_STEPS) { t.setVolume(from * (1f - i.toFloat() / STOP_STEPS)); delay(STOP_MS / STOP_STEPS) }
            }
            runCatching { t.release() }
        }
    }

    /** For the engine's release: no ramp, the scope is about to end. */
    fun releaseNow() {
        job?.cancel()
        job = null
        tail?.let { runCatching { it.release() } }
        tail = null
    }

    /** Waits until the main player reaches the place the tail starts at; false when it went past (late) or stopped moving. */
    private suspend fun waitFor(target: Long, leadMs: Long, mainPositionMs: () -> Long): Boolean {
        var waited = 0L
        while (true) {
            val p = mainPositionMs()
            if (p > target + LATE_MS) return false
            if (p >= target - HANDOVER_MS / 2) return true
            if (waited > leadMs + STALL_MS) return false
            delay(POLL_MS)
            waited += POLL_MS
        }
    }

    companion object {
        const val HANDOVER_MS = 40L
        const val HANDOVER_STEPS = 4
        const val STEP_MS = 40L
        const val STOP_MS = 60L
        const val STOP_STEPS = 4
        const val POLL_MS = 5L
        const val LOAD_SLACK_MS = 300L
        const val LATE_MS = 120L
        const val STALL_MS = 1_000L
    }
}
