package io.max.paperplay.desktop

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopSelfTestTest {
    @Test
    fun selfTestSucceedsHeadlessly() {
        val result = DesktopSelfTest.execute()
        assertEquals(0, result.exitCode, result.summary)
    }
}
