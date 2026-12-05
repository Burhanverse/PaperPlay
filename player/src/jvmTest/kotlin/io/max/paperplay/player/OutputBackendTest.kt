package io.max.paperplay.player

import io.max.paperplay.player.windows.WindowsOutputBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutputBackendTest {
    @Test
    fun selectsWindowsBackendForWindowsAndNoopElsewhere() {
        val win = OutputBackends.select("Windows 11")
        assertTrue(win is WindowsOutputBackend)
        assertEquals("windows", win.name)
        assertEquals("wasapi/{abc}", win.mpvDeviceSpec(DesktopOutputDevice("{abc}", "Speakers", false, false)))

        val linux = OutputBackends.select("Linux")
        assertTrue(linux is io.max.paperplay.player.linux.LinuxOutputBackend)
        assertEquals("linux", linux.name)

        val mac = OutputBackends.select("Mac OS X")
        assertTrue(mac is NoopOutputBackend)
    }

    @Test
    fun noopOutputBackendReturnsEmptyAndSafeDefaults() {
        assertNull(NoopOutputBackend.current())
        assertTrue(NoopOutputBackend.all().isEmpty())
        assertFalse(NoopOutputBackend.otherAppPlaying())
        assertEquals("alsa/default", NoopOutputBackend.mpvDeviceSpec(DesktopOutputDevice("alsa/default", "ALSA", false, false)))
    }
}
