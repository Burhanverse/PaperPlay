package io.max.paperplay.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import kotlinx.coroutines.delay
import kotlin.time.TimeSource

/** About 30 steps a second: smooth to the eye, half or a quarter of the frames a 60 or 120 Hz screen would draw. */
private const val SMOOTH_STEP_MS = 33L

/**
 * The playing position in ms, moved on between the player's own updates while [playing], so a seek bar glides instead of
 * jumping. Every update from the player puts it back on the real position. Waits for a frame before each step, so nothing
 * runs while the screen is off or the app is hidden. Read it inside a draw or progress lambda, not in composition.
 */
@Composable
internal fun rememberSmoothPositionMs(backend: PlayerControls, playing: Boolean): State<Long> {
    val pos by backend.position.collectAsState()
    val speed by backend.speed.collectAsState()
    val shown = remember { mutableLongStateOf(pos.positionMs) }
    LaunchedEffect(pos.positionMs, playing, speed) {
        val reported = pos.positionMs
        val gap = shown.longValue - reported
        // The player's position arrives a little late, so the bar is often slightly ahead of it. Snapping back to it made the bar
        // jump back every few seconds; instead a small lead is kept and run off by moving a little slower until the player catches up.
        // A big difference is a seek or a new song and is taken at once; being behind is taken at once too (a forward step is not seen).
        val keepLead = playing && gap in 1..1_500
        val start = if (keepLead) shown.longValue else reported
        val rate = speed * (if (keepLead) 0.85f else 1f)
        shown.longValue = start
        if (!playing) return@LaunchedEffect
        val t0 = TimeSource.Monotonic.markNow()
        while (true) {
            delay(SMOOTH_STEP_MS)
            withFrameMillis { }
            shown.longValue = start + (t0.elapsedNow().inWholeMilliseconds * rate).toLong()
        }
    }
    return shown
}

/** [ms] as a fraction of [durationMs], 0 when the length is unknown. */
internal fun fractionOf(ms: Long, durationMs: Long): Float = if (durationMs > 0) (ms.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
