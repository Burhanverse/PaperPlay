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
        val noop = NoopHost()
        assertFalse(noop.supportsTray)
        assertFalse(noop.supportsAutostart)
        assertFalse(noop.isAutostartEnabled())
        assertFalse(noop.setAutostartEnabled(true))
        assertNull(noop.installTray({}, {}))

        val linux = LinuxHost()
        assertTrue(linux.supportsAutostart)

        for (host in listOf(linux, noop)) {
            assertFalse(host.supportsBorderlessFullscreen)
            assertNull(host.workAreaBottom(1.0))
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

    @Test
    fun linuxPackagingIncludesJdkSecurityAuthForDbusSasl() {
        val gradleFile = listOf(
            java.io.File("build.gradle.kts"),
            java.io.File("desktopApp/build.gradle.kts"),
        ).firstOrNull { it.isFile } ?: error("desktopApp/build.gradle.kts not found")
        val text = gradleFile.readText()
        assertTrue(
            text.contains("jdk.security.auth"),
            "desktopApp/build.gradle.kts must include jdk.security.auth for dbus-java SASL UnixSystem on Linux",
        )
    }
}
