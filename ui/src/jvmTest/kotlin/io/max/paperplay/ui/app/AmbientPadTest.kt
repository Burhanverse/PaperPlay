package io.max.paperplay.ui.app

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AmbientPadTest {
    @Test
    fun fadesInStaysUnderFullScaleAndEndsInSilence() {
        val rate = 44_100
        val pad = AmbientPad(rate)
        val buf = ShortArray(rate * 2)
        pad.render(buf, 100)
        assertTrue((0 until 200).all { abs(buf[it].toInt()) < 50 }, "the first samples are not faded in")
        var peak = 0
        repeat(40) { // 40 s: every chord and its glide
            pad.render(buf, rate)
            peak = maxOf(peak, buf.maxOf { abs(it.toInt()) })
        }
        assertTrue(peak in 3_000..(Short.MAX_VALUE * 9 / 10), "peak $peak")
        pad.release()
        pad.render(buf, rate)
        pad.render(buf, rate / 10)
        assertTrue(pad.done)
        assertEquals(0, (0 until rate / 10 * 2).maxOf { abs(buf[it].toInt()) })
    }
}
