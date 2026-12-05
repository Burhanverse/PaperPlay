package io.max.paperplay.player

import kotlin.test.Test
import kotlin.test.assertTrue

class WindowsOutputDeviceTest {
    @Test fun readsTheDefaultOutputWithItsIdAndBus() {
        org.junit.Assume.assumeTrue("Windows-only test", System.getProperty("os.name").orEmpty().startsWith("Windows"))
        val out = WindowsOutputDevice.current()
        println("default output: ${out?.name} id=${out?.id} headphones=${out?.headphones} bluetooth=${out?.bluetooth}")
        assertTrue(out == null || (out.name.isNotBlank() && out.id.startsWith("{")))
        println("other app playing: ${WindowsOutputDevice.otherAppPlaying()}")
    }
}
