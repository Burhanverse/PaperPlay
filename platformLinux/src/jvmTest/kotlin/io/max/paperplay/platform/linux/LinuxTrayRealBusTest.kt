package io.max.paperplay.platform.linux

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.junit.Assume.assumeTrue
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LinuxTrayRealBusTest {

    private class PrivateSessionBus : AutoCloseable {
        val process: Process
        val address: String

        init {
            val pb = ProcessBuilder("dbus-daemon", "--session", "--nofork", "--nopidfile", "--print-address")
            pb.redirectErrorStream(true)
            process = pb.start()
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            address = reader.readLine()?.trim().orEmpty()
            require(address.isNotBlank()) { "dbus-daemon did not print an address" }
        }

        override fun close() {
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
            }
        }
    }

    private fun dbusDaemonAvailable(): Boolean = runCatching {
        val p = ProcessBuilder("dbus-daemon", "--version").start()
        p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    private fun sampleIcon(): BufferedImage {
        val img = BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.color = Color(0x67, 0x50, 0xA4, 0xFF)
            g.fillRect(0, 0, 512, 512)
        } finally {
            g.dispose()
        }
        return img
    }

    private class TestWatcher(
        private val registered: CopyOnWriteArrayList<String>,
        private val latch: CountDownLatch,
    ) : StatusNotifierWatcher {
        override fun isRemote(): Boolean = false
        override fun getObjectPath(): String = DbusTrayBus.WATCHER_PATH
        override fun RegisterStatusNotifierItem(service: String) {
            registered += service
            latch.countDown()
        }
    }

    @Test
    fun realBusSniRegistrationPropertiesMenuAndLateWatcher() {
        assumeTrue("dbus-daemon is not available on PATH", dbusDaemonAvailable())

        PrivateSessionBus().use { busDaemon ->
            val registered = CopyOnWriteArrayList<String>()
            val firstRegLatch = CountDownLatch(1)
            val secondRegLatch = CountDownLatch(1)

            // 1. Client / watcher connection on the private session bus
            val hostConn = DBusConnectionBuilder.forAddress(busDaemon.address).withShared(false).build()
            try {
                // Start without a watcher: service must fall back to NONE, then register when watcher appears.
                LinuxDbus(busAddressOverride = busDaemon.address, callTimeoutMs = 3_000L).use { svcDbus ->
                    val playPauseCount = AtomicInteger(0)
                    val availEvents = CopyOnWriteArrayList<Boolean>()
                    val trayService = LinuxTrayService(
                        bus = DbusTrayBus(svcDbus),
                        awtTraySupported = { false },
                        iconImage = { sampleIcon() },
                        onPlayPause = { playPauseCount.incrementAndGet() },
                    )
                    trayService.use { tray ->
                        tray.addAvailabilityListener { availEvents += it }
                        assertEquals(TrayKind.NONE, tray.start())
                        assertFalse(tray.isAvailable)

                        // Export the StatusNotifierWatcher AFTER start()
                        val watcher = TestWatcher(registered, firstRegLatch)
                        hostConn.exportObject(DbusTrayBus.WATCHER_PATH, watcher)
                        val busIface = hostConn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
                        busIface.RequestName(DbusTrayBus.WATCHER_BUS, UInt32(0L))

                        assertTrue(firstRegLatch.await(5, TimeUnit.SECONDS), "Tray did not register when watcher appeared late")
                        // Wait briefly for refresh() to finish setting activeKind
                        val deadline = System.currentTimeMillis() + 3_000L
                        while (tray.activeKind != TrayKind.STATUS_NOTIFIER_ITEM && System.currentTimeMillis() < deadline) {
                            Thread.sleep(25)
                        }
                        assertEquals(TrayKind.STATUS_NOTIFIER_ITEM, tray.activeKind)
                        assertTrue(tray.isAvailable)
                        assertTrue(availEvents.contains(true))

                        val itemService = registered.first()
                        val sniProps = hostConn.getRemoteObject(itemService, DbusTrayBus.SNI_PATH, Properties::class.java)

                        // Verify GetAll returns all key SNI properties with valid types
                        val all = sniProps.GetAll("org.kde.StatusNotifierItem")
                        assertEquals("paperplay", all["Id"]?.value)
                        assertEquals("ApplicationStatus", all["Category"]?.value)
                        assertEquals("Active", all["Status"]?.value)
                        assertEquals("Paper Play", all["Title"]?.value)
                        assertEquals("", all["IconName"]?.value, "IconName should be empty when IconPixmap is provided")
                        assertEquals(false, all["ItemIsMenu"]?.value)
                        assertEquals(DBusPath(DbusTrayBus.MENU_PATH).path, (all["Menu"]?.value as? DBusPath)?.path)
                        assertNotNull(all["ToolTip"])

                        // Verify individual Properties.Get works for complex and simple properties (no unqualified Variant crash)
                        assertEquals("paperplay", sniProps.Get<String>("org.kde.StatusNotifierItem", "Id"))
                        assertEquals("ApplicationStatus", sniProps.Get<String>("org.kde.StatusNotifierItem", "Category"))
                        assertEquals("Active", sniProps.Get<String>("org.kde.StatusNotifierItem", "Status"))
                        assertEquals("", sniProps.Get<String>("org.kde.StatusNotifierItem", "IconName"))
                        assertEquals(DbusTrayBus.MENU_PATH, sniProps.Get<DBusPath>("org.kde.StatusNotifierItem", "Menu").path)
                        val pixmaps = sniProps.Get<List<Any>>("org.kde.StatusNotifierItem", "IconPixmap")
                        assertTrue(pixmaps.isNotEmpty(), "IconPixmap must not be empty")
                        assertNotNull(sniProps.Get<Any>("org.kde.StatusNotifierItem", "ToolTip"))

                        // Verify DBusMenu GetLayout + Event over the real wire
                        val menuRemote = hostConn.getRemoteObject(itemService, DbusTrayBus.MENU_PATH, DBusMenu::class.java)
                        val layout = menuRemote.GetLayout(0, -1, emptyList())
                        assertEquals(UInt32(1L), layout.revision)
                        assertEquals(0, layout.layout.id)
                        assertEquals(6, layout.layout.children.size)

                        menuRemote.Event(2, "clicked", Variant(""), UInt32(0L))
                        assertEquals(1, playPauseCount.get(), "Menu click on id=2 should trigger Play/Pause")

                        // Watcher disappearing flips availability to false
                        busIface.ReleaseName(DbusTrayBus.WATCHER_BUS)
                        val downDeadline = System.currentTimeMillis() + 3_000L
                        while (tray.isAvailable && System.currentTimeMillis() < downDeadline) {
                            Thread.sleep(25)
                        }
                        assertFalse(tray.isAvailable, "Tray must become unavailable when watcher disappears")
                        assertEquals(TrayKind.NONE, tray.activeKind)

                        // Watcher reappearing re-registers
                        val watcher2 = TestWatcher(registered, secondRegLatch)
                        runCatching { hostConn.unExportObject(DbusTrayBus.WATCHER_PATH) }
                        hostConn.exportObject(DbusTrayBus.WATCHER_PATH, watcher2)
                        busIface.RequestName(DbusTrayBus.WATCHER_BUS, UInt32(0L))
                        assertTrue(secondRegLatch.await(5, TimeUnit.SECONDS), "Tray did not re-register when watcher returned")
                    }
                }
            } finally {
                runCatching { hostConn.close() }
            }
        }
    }
}
