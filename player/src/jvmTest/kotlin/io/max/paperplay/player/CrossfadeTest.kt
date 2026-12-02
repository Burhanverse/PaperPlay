package io.max.paperplay.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrossfadeTest {
    @Test
    fun curveStartsAndEndsWithoutAJump() {
        assertEquals(1f, CrossfadeCurve.outGain(0f), 1e-6f)
        assertEquals(0f, CrossfadeCurve.outGain(1f), 1e-6f)
        assertEquals(0f, CrossfadeCurve.inGain(0f), 1e-6f)
        assertEquals(1f, CrossfadeCurve.inGain(1f), 1e-6f)
    }

    @Test
    fun curveIsSymmetricSmoothAndMonotonic() {
        var lastOut = 2f
        for (i in 0..200) {
            val t = i / 200f
            val out = CrossfadeCurve.outGain(t)
            assertEquals(out, CrossfadeCurve.inGain(1f - t), 1e-5f)
            assertTrue(out <= lastOut + 1e-6f, "out must only fall (t=$t)")
            // No step bigger than a smooth curve makes: a step would be heard as a click.
            if (i > 0) assertTrue(abs(out - lastOut) < 0.03f, "step at t=$t")
            lastOut = out
        }
    }

    @Test
    fun curveKeepsHeadroomAndLoudness() {
        for (i in 0..100) {
            val t = i / 100f
            val a = CrossfadeCurve.outGain(t); val b = CrossfadeCurve.inGain(t)
            // Two in-phase signals never sum past +1 dB, so nothing clips.
            assertTrue(a + b <= CrossfadeCurve.HEADROOM + 1e-5f, "sum ${a + b} at t=$t")
            // Two different songs keep their loudness within about 2 dB (a linear fade dips 3 dB).
            assertTrue(a * a + b * b >= 0.6f, "power ${a * a + b * b} at t=$t")
        }
        // Equal power, not linear: a quarter in, the old song is still clearly the louder one but already well down.
        assertTrue(CrossfadeCurve.outGain(0.25f) > 0.75f)
        assertTrue(CrossfadeCurve.inGain(0.25f) > 0.3f)
    }

    private class FakeTail(private val ready: Boolean, private val loadMs: Long = 0) : FadeTail {
        val volumes = java.util.concurrent.CopyOnWriteArrayList<Float>()
        @Volatile var started = false
        @Volatile var released = false
        var loadedAt = -1L
        override suspend fun load(positionMs: Long, timeoutMs: Long): Boolean { loadedAt = positionMs; delay(loadMs); return ready }
        override fun start() { started = true }
        override fun setVolume(volume: Float) { volumes.add(volume) }
        override fun release() { released = true }
    }

    @Test
    fun handoverMovesTheSoundToTheTailThenFadesItOut() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val xf = Crossfader(scope)
            val tail = FakeTail(ready = true)
            var pos = 10_000L
            val gains = java.util.concurrent.CopyOnWriteArrayList<Float>()
            val ticker = scope.launch { while (true) { delay(5); pos += 5 } }
            val ok = xf.handover({ tail }, volume = 0.8f, fadeMs = 400, leadMs = 100, mainPositionMs = { pos }, setMainGain = { gains.add(it) })
            ticker.cancel()
            assertTrue(ok)
            assertEquals(10_100L, tail.loadedAt)
            assertTrue(tail.started)
            assertEquals(0f, gains.last(), 1e-6f)
            withTimeout(3_000) { while (!tail.released) delay(10) }
            // Up to the listener's volume during the hand-over, then down to silence, never above it.
            assertTrue(tail.volumes.all { it <= 0.8f + 1e-5f })
            assertEquals(0f, tail.volumes.last(), 1e-5f)
        } finally { scope.cancel() }
    }

    @Test
    fun aTailThatIsNotReadyChangesNothing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val xf = Crossfader(scope)
            val tail = FakeTail(ready = false)
            val gains = mutableListOf<Float>()
            assertFalse(xf.handover({ tail }, 1f, 400, 100, { 5_000L }, { gains.add(it) }))
            assertTrue(tail.released)
            assertFalse(tail.started)
            assertTrue(gains.isEmpty(), "the main player keeps its volume")
        } finally { scope.cancel() }
    }

    @Test
    fun aTailReadyTooLateChangesNothing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val xf = Crossfader(scope)
            val tail = FakeTail(ready = true)
            var calls = 0
            // The main player is already well past the place the tail opened at when the tail is ready.
            val gains = mutableListOf<Float>()
            assertFalse(xf.handover({ tail }, 1f, 400, 100, { if (calls++ == 0) 5_000L else 5_400L }, { gains.add(it) }))
            assertTrue(tail.released)
            assertTrue(gains.isEmpty())
        } finally { scope.cancel() }
    }
}
