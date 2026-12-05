package io.max.paperplay.core.app

import kotlin.test.Test
import kotlin.test.assertTrue

class WindowsAudioTest {
    @Test fun readsTheDefaultOutputOnWindows() {
        org.junit.Assume.assumeTrue("Windows-only test", System.getProperty("os.name").orEmpty().startsWith("Windows"))
        val out = windowsOutput()
        println("default output: ${out?.name} headphones=${out?.headphones}")
        assertTrue(out == null || out.name.isNotBlank())
    }
}
