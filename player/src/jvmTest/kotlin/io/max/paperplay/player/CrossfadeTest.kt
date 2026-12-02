package io.max.paperplay.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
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

    /**
     * Two players, A active with song 0, B idle, as an engine has them. Every gain change is checked against what each player
     * plays at that moment, so a moment where both play the same song audibly (the old design's hand-over) fails the test.
     */
    private class FakePlayers(
        private val ready: Boolean = true,
        private val openMs: Long = 0,
        @Volatile var remaining: Long = 1_000,
        private val swapOk: Boolean = true,
    ) : CrossfadePlayers {
        inner class P(val name: String) {
            @Volatile var song = -1
            @Volatile var playing = false
            @Volatile var gain = 1f
        }
        val a = P("A").apply { song = 0; playing = true }
        val b = P("B")
        @Volatile var active = a
        val events = java.util.concurrent.CopyOnWriteArrayList<String>()
        val overlaps = java.util.concurrent.CopyOnWriteArrayList<String>()
        @Volatile var outgoing: P? = null
        @Volatile var incoming: P? = null
        @Volatile var started = 0

        private fun check() {
            val heard = listOf(a, b).filter { it.playing && it.gain > 0f }
            if (heard.size == 2 && heard[0].song == heard[1].song) overlaps.add("both play song ${heard[0].song}")
        }

        override suspend fun openIncoming(): Boolean {
            val idle = if (active === a) b else a
            idle.song = active.song + 1; idle.playing = false; idle.gain = 0f
            outgoing = active; incoming = idle
            events.add("open ${idle.name} song ${idle.song}")
            delay(openMs)
            return ready
        }

        override fun remainingMs(): Long = remaining

        override fun swap(onStart: () -> Unit): Boolean {
            if (!swapOk) return false
            onStart()
            val i = incoming!!
            i.playing = true
            active = i
            started++
            events.add("swap to ${i.name}")
            check()
            return true
        }

        override fun setGains(outgoing: Float, incoming: Float) {
            this.outgoing?.gain = outgoing
            this.incoming?.gain = incoming
            check()
        }

        override fun stopOutgoing() {
            val o = outgoing ?: return
            o.playing = false; o.song = -1
            incoming?.gain = 1f
            outgoing = null; incoming = null
            events.add("stop ${o.name}")
        }

        override fun dropIncoming() {
            val i = incoming ?: return
            if (i === active) return
            i.song = -1; i.playing = false
            outgoing?.gain = 1f
            outgoing = null; incoming = null
            events.add("drop ${i.name}")
        }
    }

    private fun withScope(block: suspend (CoroutineScope) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try { block(scope) } finally { scope.cancel() }
    }

    @Test
    fun theNextSongStartsOnTheOtherPlayerWhileTheOldOneFadesOutWhereItPlays() = withScope { scope ->
        val xf = Crossfader(scope)
        val p = FakePlayers(remaining = 600)
        var onStartCalls = 0
        assertTrue(xf.crossfade(p, fadeMs = 600, readyWithinMs = 1_000) { onStartCalls++ })
        assertEquals(1, onStartCalls)
        // The players swapped roles: B plays song 1 and is the active one; A still plays song 0, nothing moved it.
        assertEquals(p.b, p.active)
        assertEquals(1, p.b.song)
        assertEquals(0, p.a.song)
        assertTrue(p.a.playing)
        withTimeout(3_000) { while (p.events.last() != "stop A") delay(10) }
        assertEquals(listOf("open B song 1", "swap to B", "stop A"), p.events.toList())
        assertTrue(p.overlaps.isEmpty(), "the same song never plays twice: ${p.overlaps}")
        assertEquals(1f, p.b.gain, 1e-6f)
        assertFalse(p.a.playing)

        // The next crossfade goes the other way: A opens song 2 while B fades out.
        assertTrue(xf.crossfade(p, fadeMs = 600, readyWithinMs = 1_000))
        assertEquals(p.a, p.active)
        assertEquals(2, p.a.song)
        withTimeout(3_000) { while (p.events.last() != "stop B") delay(10) }
        assertTrue(p.overlaps.isEmpty(), "the same song never plays twice: ${p.overlaps}")
    }

    @Test
    fun theFadeWaitsUntilOnlyTheFadeTimeIsLeft() = withScope { scope ->
        val xf = Crossfader(scope)
        val p = FakePlayers(remaining = 1_000)
        val ticker = scope.launch { while (true) { delay(10); p.remaining -= 10 } }
        assertTrue(xf.crossfade(p, fadeMs = 600, readyWithinMs = 2_000))
        ticker.cancel()
        assertTrue(p.remaining in 500..600, "started with ${p.remaining} ms left")
    }

    @Test
    fun aNextSongNotReadyInTimeChangesNothing() = withScope { scope ->
        val xf = Crossfader(scope)
        val slow = FakePlayers(openMs = 2_000)
        assertFalse(xf.crossfade(slow, fadeMs = 400, readyWithinMs = 100))
        assertEquals(0, slow.started)
        assertEquals(slow.a, slow.active)
        assertEquals(1f, slow.a.gain, 1e-6f)
        assertEquals("drop B", slow.events.last())

        val failed = FakePlayers(ready = false)
        assertFalse(xf.crossfade(failed, fadeMs = 400, readyWithinMs = 1_000))
        assertEquals(0, failed.started)
        assertEquals(1f, failed.a.gain, 1e-6f)
    }

    @Test
    fun tooLittleLeftOrAChangedQueueGivesAPlainChange() = withScope { scope ->
        val xf = Crossfader(scope)
        val late = FakePlayers(remaining = 100)
        assertFalse(xf.crossfade(late, fadeMs = 4_000, readyWithinMs = 1_000))
        assertEquals(0, late.started)
        val changed = FakePlayers(swapOk = false, remaining = 600)
        assertFalse(xf.crossfade(changed, fadeMs = 600, readyWithinMs = 1_000))
        assertEquals(changed.a, changed.active)
        assertEquals(1f, changed.a.gain, 1e-6f)
    }

    @Test
    fun aPauseDuringTheFadeStopsTheOldSongAndLeavesTheNewOneAtFullGain() = withScope { scope ->
        val xf = Crossfader(scope)
        val p = FakePlayers(remaining = 2_000)
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        scope.launch(one) {
            runCatching {
                assertTrue(xf.crossfade(p, fadeMs = 2_000, readyWithinMs = 1_000))
                delay(400)
                assertTrue(p.a.gain in 0.01f..0.99f, "mid fade: ${p.a.gain}")
                xf.stop(ramp = false)
            }.fold({ done.complete(Unit) }, { done.completeExceptionally(it) })
        }
        withTimeout(3_000) { done.await() }
        assertFalse(p.a.playing)
        assertEquals(1f, p.b.gain, 1e-6f)
        assertEquals("stop A", p.events.last())
        val gainAfter = p.b.gain
        delay(200)
        assertEquals(gainAfter, p.b.gain, "nothing moves the gain after the fade was stopped")
    }

    @Test
    fun aStopWhileTheNextSongOpensKeepsTheOldSong() = withScope { scope ->
        val xf = Crossfader(scope)
        val p = FakePlayers(openMs = 300)
        val result = scope.async(one) { xf.crossfade(p, fadeMs = 500, readyWithinMs = 2_000) }
        delay(100)
        scope.launch(one) { xf.stop() }
        assertFalse(result.await())
        assertEquals(0, p.started)
        assertNotEquals(p.b, p.active)
        assertEquals("drop B", p.events.last())
    }

    /** The engines run a crossfade and its stop on one thread; so do these tests. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val one = Dispatchers.Default.limitedParallelism(1)
}
