package io.max.paperplay.platform.linux

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.awt.Image
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.concurrent.CopyOnWriteArrayList

enum class TrayKind {
    STATUS_NOTIFIER_ITEM,
    AWT_TRAY,
    NONE,
}

object TraySelection {
    fun select(hasSniWatcher: Boolean, awtTraySupported: Boolean): TrayKind = when {
        hasSniWatcher -> TrayKind.STATUS_NOTIFIER_ITEM
        awtTraySupported -> TrayKind.AWT_TRAY
        else -> TrayKind.NONE
    }
}

data class TrayMenuAction(val id: Int, val label: String, val isSeparator: Boolean = false)

interface TrayBus : AutoCloseable {
    fun isWatcherPresent(): Boolean
    fun registerSni(sniObject: Any, menuObject: Any, serviceName: String): Boolean
    fun watchWatcherOwner(onChanged: (present: Boolean) -> Unit): AutoCloseable
    fun unregister(serviceName: String)
    override fun close() {}
}

class DbusTrayBus(
    private val dbus: LinuxDbus = LinuxDbus.shared,
    private val log: (String) -> Unit = {},
) : TrayBus {
    override fun isWatcherPresent(): Boolean = dbus.hasOrCanActivateName(WATCHER_BUS)

    override fun registerSni(sniObject: Any, menuObject: Any, serviceName: String): Boolean {
        if (!dbus.isAvailable()) {
            log("SNI skipped: D-Bus session bus unavailable (${dbus.lastError ?: "unknown error"})")
            return false
        }
        if (!isWatcherPresent()) {
            log("SNI skipped: StatusNotifierWatcher not present")
            return false
        }
        return runCatching {
            dbus.withConnection(timeoutMs = 3_000L) { conn ->
                runCatching { conn.unExportObject(SNI_PATH) }
                runCatching { conn.unExportObject(MENU_PATH) }
                conn.exportObject(SNI_PATH, sniObject as DBusInterface)
                conn.exportObject(MENU_PATH, menuObject as DBusInterface)
                val bus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", org.freedesktop.dbus.interfaces.DBus::class.java)
                bus.RequestName(serviceName, UInt32(0L))
                val watcher = conn.getRemoteObject(WATCHER_BUS, WATCHER_PATH, StatusNotifierWatcher::class.java)
                watcher.RegisterStatusNotifierItem(serviceName)
                true
            }
        }.onFailure { t ->
            log("SNI registration failed for $serviceName: ${t::class.simpleName}: ${t.message}")
        }.getOrDefault(false)
    }

    override fun watchWatcherOwner(onChanged: (present: Boolean) -> Unit): AutoCloseable {
        return runCatching {
            dbus.watchNameOwner(WATCHER_BUS) { _, newOwner ->
                onChanged(newOwner.isNotBlank())
            }
        }.getOrDefault(AutoCloseable {})
    }

    override fun unregister(serviceName: String) {
        runCatching {
            val conn = dbus.ensureConnected()
            runCatching { conn.unExportObject(SNI_PATH) }
            runCatching { conn.unExportObject(MENU_PATH) }
            val bus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", org.freedesktop.dbus.interfaces.DBus::class.java)
            bus.ReleaseName(serviceName)
        }
    }

    companion object {
        const val WATCHER_BUS = "org.kde.StatusNotifierWatcher"
        const val WATCHER_PATH = "/StatusNotifierWatcher"
        const val SNI_PATH = "/StatusNotifierItem"
        const val MENU_PATH = "/MenuBar"
    }
}

class SniPixmap(
    @JvmField @field:Position(0) val width: Int,
    @JvmField @field:Position(1) val height: Int,
    @JvmField @field:Position(2) val data: ByteArray,
) : Struct()

class SniToolTip(
    @JvmField @field:Position(0) val iconName: String,
    @JvmField @field:Position(1) val iconPixmap: List<SniPixmap>,
    @JvmField @field:Position(2) val title: String,
    @JvmField @field:Position(3) val description: String,
) : Struct()

class MenuLayoutNode(
    @JvmField @field:Position(0) val id: Int,
    @JvmField @field:Position(1) val properties: Map<String, Variant<*>>,
    @JvmField @field:Position(2) val children: List<Variant<*>>,
) : Struct()

class GetLayoutTuple<A, B>(
    @JvmField @field:Position(0) val revision: A,
    @JvmField @field:Position(1) val layout: B,
) : Tuple()

@DBusInterfaceName("org.kde.StatusNotifierWatcher")
interface StatusNotifierWatcher : DBusInterface {
    fun RegisterStatusNotifierItem(service: String)
}

@DBusInterfaceName("org.kde.StatusNotifierItem")
interface StatusNotifierItem : DBusInterface {
    fun Activate(x: Int, y: Int)
    fun SecondaryActivate(x: Int, y: Int)
    fun ContextMenu(x: Int, y: Int)
    fun Scroll(delta: Int, orientation: String)
}

@DBusInterfaceName("com.canonical.dbusmenu")
interface DBusMenu : DBusInterface {
    fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): GetLayoutTuple<UInt32, MenuLayoutNode>
    fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32)
    fun AboutToShow(id: Int): Boolean
}

/**
 * Linux StatusNotifierItem + DBusMenu controller with runtime `StatusNotifierWatcher` tracking
 * and AWT `SystemTray` fallback awareness.
 */
class LinuxTrayService(
    private val bus: TrayBus = DbusTrayBus(),
    private val awtTraySupported: () -> Boolean = { false },
    private val iconImage: () -> BufferedImage? = { null },
    private val onToggleWindow: () -> Unit = {},
    private val onPlayPause: () -> Unit = {},
    private val onNext: () -> Unit = {},
    private val onPrevious: () -> Unit = {},
    private val onQuit: () -> Unit = {},
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val serviceName = "org.kde.StatusNotifierItem-${ProcessHandle.current().pid()}-1"
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()
    private var watcherHandle: AutoCloseable? = null
    private var sniRegistered = false
    private val cachedPixmaps: List<SniPixmap> by lazy {
        val img = iconImage() ?: return@lazy emptyList()
        listOf(32, 64).map { sz -> toSniPixmap(scaleIcon(img, sz, sz)) }
    }

    @Volatile
    var activeKind: TrayKind = TrayKind.NONE
        private set

    val isAvailable: Boolean
        get() = activeKind != TrayKind.NONE

    fun start(): TrayKind {
        refresh()
        if (watcherHandle == null) {
            watcherHandle = bus.watchWatcherOwner { present ->
                if (present) {
                    refresh()
                } else {
                    sniRegistered = false
                    activeKind = if (awtTraySupported()) TrayKind.AWT_TRAY else TrayKind.NONE
                    listeners.forEach { it(isAvailable) }
                }
            }
        }
        return activeKind
    }

    fun refresh(): TrayKind {
        val kind = TraySelection.select(bus.isWatcherPresent(), awtTraySupported())
        if (kind == TrayKind.STATUS_NOTIFIER_ITEM && !sniRegistered) {
            sniRegistered = bus.registerSni(SniEndpoint(), MenuEndpoint(), serviceName)
            activeKind = if (sniRegistered) TrayKind.STATUS_NOTIFIER_ITEM else if (awtTraySupported()) TrayKind.AWT_TRAY else TrayKind.NONE
            if (!sniRegistered) {
                log("SNI tray unavailable; falling back to $activeKind")
            }
        } else {
            activeKind = kind
        }
        listeners.forEach { it(isAvailable) }
        return activeKind
    }

    fun addAvailabilityListener(listener: (Boolean) -> Unit): AutoCloseable {
        listeners += listener
        listener(isAvailable)
        return AutoCloseable { listeners -= listener }
    }

    fun menuItems(): List<TrayMenuAction> = listOf(
        TrayMenuAction(1, "Show / Hide"),
        TrayMenuAction(2, "Play / Pause"),
        TrayMenuAction(3, "Next"),
        TrayMenuAction(4, "Previous"),
        TrayMenuAction(5, "", isSeparator = true),
        TrayMenuAction(6, "Quit"),
    )

    fun handleMenuClick(id: Int) {
        when (id) {
            1 -> onToggleWindow()
            2 -> onPlayPause()
            3 -> onNext()
            4 -> onPrevious()
            6 -> onQuit()
        }
    }

    fun buildMenuLayout(): MenuLayoutNode {
        val children = menuItems().map { item ->
            val props = if (item.isSeparator) {
                mapOf("type" to Variant("separator"))
            } else {
                mapOf("label" to Variant(item.label), "enabled" to Variant(true), "visible" to Variant(true))
            }
            Variant(MenuLayoutNode(item.id, props, emptyList()))
        }
        return MenuLayoutNode(0, mapOf("children-display" to Variant("submenu")), children)
    }

    override fun close() {
        runCatching { watcherHandle?.close() }
        watcherHandle = null
        if (sniRegistered) {
            bus.unregister(serviceName)
            sniRegistered = false
        }
        activeKind = TrayKind.NONE
        bus.close()
    }

    private inner class SniEndpoint : StatusNotifierItem, Properties {
        override fun isRemote(): Boolean = false
        override fun getObjectPath(): String = DbusTrayBus.SNI_PATH

        override fun Activate(x: Int, y: Int) = onToggleWindow()
        override fun SecondaryActivate(x: Int, y: Int) = onPlayPause()
        override fun ContextMenu(x: Int, y: Int) {}
        override fun Scroll(delta: Int, orientation: String) {}

        private fun props(): Map<String, Variant<*>> {
            val pixmaps = cachedPixmaps
            val emptyPixmaps = emptyList<SniPixmap>()
            return linkedMapOf(
                "Category" to Variant("ApplicationStatus"),
                "Id" to Variant("paperplay"),
                "Title" to Variant("Paper Play"),
                "Status" to Variant("Active"),
                "WindowId" to Variant(0),
                // When IconPixmap is provided, IconName is empty so hosts render the bundled pixmap
                // even when running from an unpacked tarball without system hicolor icons installed.
                "IconName" to Variant(if (pixmaps.isEmpty()) "paperplay" else ""),
                "IconThemePath" to Variant(""),
                "IconPixmap" to Variant(pixmaps, "a(iiay)"),
                "OverlayIconName" to Variant(""),
                "OverlayIconPixmap" to Variant(emptyPixmaps, "a(iiay)"),
                "AttentionIconName" to Variant(""),
                "AttentionIconPixmap" to Variant(emptyPixmaps, "a(iiay)"),
                "AttentionMovieName" to Variant(""),
                "ToolTip" to Variant(SniToolTip("", emptyPixmaps, "Paper Play", ""), "(sa(iiay)ss)"),
                "ItemIsMenu" to Variant(false),
                "Menu" to Variant(DBusPath(DbusTrayBus.MENU_PATH)),
            )
        }

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            val v = props()[propertyName]
                ?: throw DBusExecutionException("Unknown property $interfaceName.$propertyName")
            return v as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) {}

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> = props()
    }

    private inner class MenuEndpoint : DBusMenu, Properties {
        override fun isRemote(): Boolean = false
        override fun getObjectPath(): String = DbusTrayBus.MENU_PATH

        override fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): GetLayoutTuple<UInt32, MenuLayoutNode> =
            GetLayoutTuple(UInt32(1L), buildMenuLayout())

        override fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32) {
            if (eventId == "clicked") handleMenuClick(id)
        }

        override fun AboutToShow(id: Int): Boolean = false

        private fun menuProps(): Map<String, Variant<*>> = mapOf(
            "Version" to Variant(UInt32(3L)),
            "TextDirection" to Variant("ltr"),
            "Status" to Variant("normal"),
            "IconThemePath" to Variant(emptyList<String>(), "as"),
        )

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            val v = menuProps()[propertyName]
                ?: throw DBusExecutionException("Unknown property $interfaceName.$propertyName")
            return v as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) {}

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> = menuProps()
    }

    companion object {
        fun scaleIcon(img: BufferedImage, targetW: Int, targetH: Int): BufferedImage {
            if (img.width == targetW && img.height == targetH) return img
            val out = BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB)
            val g = out.createGraphics()
            try {
                val scaled = img.getScaledInstance(targetW, targetH, Image.SCALE_SMOOTH)
                g.drawImage(scaled, 0, 0, null)
            } finally {
                g.dispose()
            }
            return out
        }

        fun toSniPixmap(img: BufferedImage): SniPixmap {
            val w = img.width
            val h = img.height
            val baos = ByteArrayOutputStream(w * h * 4)
            val dos = DataOutputStream(baos)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    dos.writeInt(img.getRGB(x, y))
                }
            }
            return SniPixmap(w, h, baos.toByteArray())
        }
    }
}
