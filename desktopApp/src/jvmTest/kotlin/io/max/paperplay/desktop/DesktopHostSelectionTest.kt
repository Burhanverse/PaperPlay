package io.max.paperplay.desktop

import io.max.paperplay.desktop.host.DesktopHosts
import io.max.paperplay.desktop.host.NoopHost
import io.max.paperplay.desktop.host.linux.LinuxHost
import io.max.paperplay.desktop.host.windows.WindowsHost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopHostSelectionTest {
    @Test
    fun selectsHostFromOsName() {
        val win = DesktopHosts.select("Windows 11")
        assertTrue(win is WindowsHost)
        assertEquals("windows", win.name)

        val linux = DesktopHosts.select("Linux")
        assertTrue(linux is LinuxHost)
        assertEquals("linux", linux.name)

        val mac = DesktopHosts.select("Mac OS X")
        assertTrue(mac is NoopHost)
        assertEquals("noop", mac.name)

        val other = DesktopHosts.select("FreeBSD")
        assertTrue(other is NoopHost)
    }

    @Test
    fun linuxAndNoopHostsHaveSafeDefaults() {
        for (host in listOf(LinuxHost(), NoopHost())) {
            assertFalse(host.supportsBorderlessFullscreen)
            assertFalse(host.supportsTray)
            assertFalse(host.supportsAutostart)
            assertFalse(host.isAutostartEnabled())
            assertFalse(host.setAutostartEnabled(true))
            assertNull(host.workAreaBottom(1.0))
            assertNull(host.installTray({}, {}))
            host.applySurfaceColor(null, 0xFF111318.toInt())
            host.applyWindowTheme(null, true, 0xFF111318.toInt(), 0xFFFFFFFF.toInt())
            host.reapplyWindowTheme(null)
            host.roundWindowCorners(null)
            host.updateMediaSessionSong("t", "a", "al", null)
            host.updateMediaSessionPlayback(playing = true, hasSong = true)
            host.updateTaskbarPlaying(true)
            host.releaseTaskbarButtons()
            host.showNotification("title", "body")
            host.trimMemory()
        }
    }
}
