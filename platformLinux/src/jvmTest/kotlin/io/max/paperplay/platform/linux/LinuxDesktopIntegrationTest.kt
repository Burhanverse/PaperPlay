package io.max.paperplay.platform.linux

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakeTrayBus(
    var watcherPresent: Boolean = true,
) : TrayBus {
    var registered = false
    var unregistered = false
    private var ownerListener: ((Boolean) -> Unit)? = null

    override fun isWatcherPresent(): Boolean = watcherPresent

    override fun registerSni(sniObject: Any, menuObject: Any, serviceName: String): Boolean {
        if (!watcherPresent) return false
        registered = true
        return true
    }

    override fun watchWatcherOwner(onChanged: (present: Boolean) -> Unit): AutoCloseable {
        ownerListener = onChanged
        return AutoCloseable { ownerListener = null }
    }

    override fun unregister(serviceName: String) {
        registered = false
        unregistered = true
    }

    fun fireWatcherChanged(present: Boolean) {
        watcherPresent = present
        ownerListener?.invoke(present)
    }
}

class LinuxDesktopIntegrationTest {
    @Test
    fun traySelectionChainAndRuntimeWatcherChanges() {
        assertEquals(TrayKind.STATUS_NOTIFIER_ITEM, TraySelection.select(hasSniWatcher = true, awtTraySupported = true))
        assertEquals(TrayKind.AWT_TRAY, TraySelection.select(hasSniWatcher = false, awtTraySupported = true))
        assertEquals(TrayKind.NONE, TraySelection.select(hasSniWatcher = false, awtTraySupported = false))

        val bus = FakeTrayBus(watcherPresent = true)
        val states = mutableListOf<Boolean>()
        val tray = LinuxTrayService(bus = bus, awtTraySupported = { false })
        tray.addAvailabilityListener { states += it }
        assertEquals(TrayKind.STATUS_NOTIFIER_ITEM, tray.start())
        assertTrue(tray.isAvailable)
        assertTrue(bus.registered)

        // Watcher disappears at runtime -> tray becomes unavailable so close-to-tray won't strand app
        bus.fireWatcherChanged(false)
        assertEquals(TrayKind.NONE, tray.activeKind)
        assertFalse(tray.isAvailable)

        // Watcher returns -> re-registers automatically
        bus.fireWatcherChanged(true)
        assertEquals(TrayKind.STATUS_NOTIFIER_ITEM, tray.activeKind)
        assertTrue(tray.isAvailable)

        tray.close()
        assertTrue(bus.unregistered)
        assertTrue(states.contains(false) && states.contains(true))
    }

    @Test
    fun dbusMenuLayoutAndClickDispatchWork() {
        var toggled = false
        var played = false
        var quit = false
        val tray = LinuxTrayService(
            bus = FakeTrayBus(false),
            onToggleWindow = { toggled = true },
            onPlayPause = { played = true },
            onQuit = { quit = true },
        )
        val layout = tray.buildMenuLayout()
        assertEquals(6, layout.children.size)
        tray.handleMenuClick(1)
        tray.handleMenuClick(2)
        tray.handleMenuClick(6)
        assertTrue(toggled && played && quit)
    }

    @Test
    fun autostartWritesAndRemovesDesktopEntryWithMinimizedFlag() {
        val root = Files.createTempDirectory("paperplay-autostart").toFile()
        try {
            val paths = LinuxPaths.resolve(
                env = mapOf("HOME" to root.absolutePath, "XDG_CONFIG_HOME" to File(root, "cfg").absolutePath),
                uid = 1000L,
            )
            assertFalse(LinuxAutostart.isEnabled(paths))
            assertTrue(LinuxAutostart.setEnabled(true, paths, execPath = "/opt/paperplay/bin/PaperPlay"))
            assertTrue(LinuxAutostart.isEnabled(paths))
            val content = LinuxAutostart.desktopFile(paths).readText()
            assertTrue("Exec=/opt/paperplay/bin/PaperPlay --minimized" in content)
            assertTrue("X-GNOME-Autostart-enabled=true" in content)

            assertTrue(LinuxAutostart.setEnabled(false, paths))
            assertFalse(LinuxAutostart.isEnabled(paths))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun dialogBuildersHandleZenityV3V4ExitCodesAndUriLists() {
        val openArgs = LinuxDialogs.buildZenityOpenArgs("Choose songs", "*.mp3;*.flac", multiple = true)
        assertEquals(1, openArgs.count { it.startsWith("--title=") })
        assertTrue("--multiple" in openArgs)
        assertTrue("--file-filter=*.mp3 *.flac" in openArgs)

        val saveV3 = LinuxDialogs.buildZenitySaveArgs("Save backup", "backup.zip", zenityMajor = 3)
        val saveV4 = LinuxDialogs.buildZenitySaveArgs("Save backup", "backup.zip", zenityMajor = 4)
        assertTrue("--confirm-overwrite" in saveV3)
        assertFalse("--confirm-overwrite" in saveV4)
        assertEquals(4, LinuxDialogs.parseZenityMajorVersion("4.0.2"))

        assertEquals(ToolDialogStatus.SELECTED, LinuxDialogs.classifyExitCode(0, listOf("/tmp/a.mp3")).status)
        assertEquals(ToolDialogStatus.CANCELED, LinuxDialogs.classifyExitCode(1, emptyList()).status)
        assertEquals(ToolDialogStatus.CANCELED, LinuxDialogs.classifyExitCode(5, emptyList()).status)
        assertEquals(ToolDialogStatus.UNAVAILABLE, LinuxDialogs.classifyExitCode(127, emptyList()).status)

        val parsed = LinuxDialogs.parseUriList(
            "# comment\r\nfile:///tmp/My%20Music/01%20%E5%A4%9C.flac\r\nfile:///tmp/b.wav\r\n",
        )
        assertEquals(listOf(File("/tmp/My Music/01 夜.flac"), File("/tmp/b.wav")), parsed)
    }
}
