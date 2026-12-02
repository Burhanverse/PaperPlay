package io.max.paperplay.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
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
 * The two players of an engine that crossfades. One is active (the rest of the app sees only it); the other is idle. For a
 * crossfade the next song opens on the idle one, it starts there while the song that is leaving keeps playing on the player it
 * is already on, and the two swap roles: the one with the new song becomes the active one. The same audio never plays twice.
 * All calls come from the engine's own thread.
 */
internal interface CrossfadePlayers {
    /** Opens the next song of the queue on the idle player, paused and silent. True once it can start at once; false when it failed. */
    suspend fun openIncoming(): Boolean
    /** Time left of the song that plays now, or a negative number when it is not known. */
    fun remainingMs(): Long
    /**
     * Starts the incoming player and makes it the active one: index, position, duration, state, output info and the visualizer now
     * follow it. The outgoing player keeps playing its own song, at the gains last set, and stops at its end. [onStart] runs just
     * before the index moves. False (and nothing changed) when the queue or the player changed since the song was opened.
     */
    fun swap(onStart: () -> Unit): Boolean
    /** Amplitudes 0 to 1 on top of the listener's volume. */
    fun setGains(outgoing: Float, incoming: Float)
    /** Stops the outgoing player once its fade is over or cut short; the incoming one stays at full gain. */
    fun stopOutgoing()
    /** Throws away an incoming player that was opened but never started. */
    fun dropIncoming()
}

/**
 * Runs crossfades on [CrossfadePlayers]. Nothing runs while no crossfade is going on; [stop] (pause, a skip, a new queue) ends one
 * cleanly at any point, also while the next song is still opening.
 */
internal class Crossfader(private val scope: CoroutineScope) {
    private var job: Job? = null
    private var fading: CrossfadePlayers? = null
    private var outGain = 0f
    @Volatile private var generation = 0

    val isFading: Boolean get() = fading != null

    /**
     * Fades the song that plays into the next one over [fadeMs]: the next song opens on the idle player (at most [readyWithinMs]),
     * starts when [fadeMs] of this one is left, and the players swap roles. True once the next song plays; false when it could not
     * be ready in time, or [stop] came first: nothing was changed and the song ends the usual way. [onStart] runs just before the swap.
     */
    suspend fun crossfade(p: CrossfadePlayers, fadeMs: Long, readyWithinMs: Long, onStart: () -> Unit = {}): Boolean {
        stop()
        val gen = generation
        val opened = try {
            kotlinx.coroutines.withTimeoutOrNull(readyWithinMs) { p.openIncoming() } ?: false
        } catch (e: kotlinx.coroutines.CancellationException) {
            withContext(NonCancellable) { runCatching { p.dropIncoming() } }
            throw e
        } catch (e: Exception) {
            PlayLog.log("crossfade", "next song failed: $e")
            false
        }
        if (!opened || gen != generation) return giveUp(p, if (opened) "stopped" else "next song not ready in time")
        // Started when the fade time is left, so the old song fades out to its own end.
        var waited = 0L
        while (true) {
            if (gen != generation) return giveUp(p, "stopped")
            if (p.remainingMs() <= fadeMs) break
            if (waited > readyWithinMs + STALL_MS) return giveUp(p, "the song stopped moving")
            delay(POLL_MS)
            waited += POLL_MS
        }
        val left = p.remainingMs()
        val fade = if (left > 0) minOf(fadeMs, left) else fadeMs
        if (fade < MIN_FADE_MS) return giveUp(p, "too little of the song left")
        if (gen != generation) return giveUp(p, "stopped")
        val swapped = withContext(NonCancellable) {
            outGain = 1f
            p.setGains(1f, 0f)
            runCatching { p.swap(onStart) }.getOrDefault(false)
        }
        if (!swapped) return giveUp(p, "the queue changed")
        fading = p
        job = scope.launch {
            val steps = (fade / STEP_MS).coerceAtLeast(1)
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                outGain = CrossfadeCurve.outGain(t)
                p.setGains(outGain, CrossfadeCurve.inGain(t))
                delay(STEP_MS)
            }
            if (fading === p) finish(p)
        }
        return true
    }

    /**
     * Ends a crossfade at once: the old song ramps down in [STOP_MS] (or stops straight away without [ramp], for a pause that has
     * already faded the sound out) and the new one is at full gain. Also stops one still opening.
     */
    fun stop(ramp: Boolean = true) {
        generation++
        val p = fading ?: return
        job?.cancel()
        job = null
        if (!ramp) { finish(p); return }
        val from = outGain
        scope.launch(NonCancellable) {
            if (fading !== p) return@launch
            for (i in 1..STOP_STEPS) {
                p.setGains(from * (1f - i.toFloat() / STOP_STEPS), 1f)
                delay(STOP_MS / STOP_STEPS)
            }
            if (fading === p) finish(p)
        }
    }

    /** For the engine's release: no ramp, the scope is about to end. */
    fun releaseNow() {
        generation++
        job?.cancel()
        job = null
        fading?.let { runCatching { it.stopOutgoing() } }
        fading = null
    }

    private fun finish(p: CrossfadePlayers) {
        fading = null
        outGain = 0f
        runCatching { p.setGains(0f, 1f) }
        runCatching { p.stopOutgoing() }
    }

    private fun giveUp(p: CrossfadePlayers, why: String): Boolean {
        PlayLog.log("crossfade", "$why, plain change of song")
        runCatching { p.dropIncoming() }
        return false
    }

    companion object {
        const val STEP_MS = 40L
        const val STOP_MS = 60L
        const val STOP_STEPS = 4
        const val POLL_MS = 20L
        const val STALL_MS = 2_000L
        /** A fade shorter than this is not worth it; the song then ends the usual (gapless) way. */
        const val MIN_FADE_MS = 500L
    }
}
