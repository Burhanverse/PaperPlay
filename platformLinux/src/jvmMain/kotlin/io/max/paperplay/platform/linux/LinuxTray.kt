package io.max.paperplay.platform.linux

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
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
) : TrayBus {
    override fun isWatcherPresent(): Boolean = dbus.hasOrCanActivateName(WATCHER_BUS)

    override fun registerSni(sniObject: Any, menuObject: Any, serviceName: String): Boolean {
        if (!dbus.isAvailable() || !isWatcherPresent()) return false
        return runCatching {
            dbus.withConnection(timeoutMs = 3_000L) { conn ->
                conn.exportObject(SNI_PATH, sniObject as DBusInterface)
                conn.exportObject(MENU_PATH, menuObject as DBusInterface)
                val bus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", org.freedesktop.dbus.interfaces.DBus::class.java)
                bus.RequestName(serviceName, UInt32(0L))
                val watcher = conn.getRemoteObject(WATCHER_BUS, WATCHER_PATH, StatusNotifierWatcher::class.java)
                watcher.RegisterStatusNotifierItem(serviceName)
                true
            }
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
    @field:Position(0) val width: Int,
    @field:Position(1) val height: Int,
    @field:Position(2) val data: ByteArray,
) : Struct()

class MenuLayoutNode(
    @field:Position(0) val id: Int,
    @field:Position(1) val properties: Map<String, Variant<*>>,
    @field:Position(2) val children: List<Variant<*>>,
) : Struct()

class GetLayoutTuple(
    @field:Position(0) val revision: UInt32,
    @field:Position(1) val layout: MenuLayoutNode,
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
    fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): GetLayoutTuple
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
) : AutoCloseable {
    private val serviceName = "org.kde.StatusNotifierItem-${ProcessHandle.current().pid()}-1"
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()
    private var watcherHandle: AutoCloseable? = null
    private var sniRegistered = false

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

        private fun props(): Map<String, Any> {
            val pixmaps = iconImage()?.let { listOf(toSniPixmap(it)) } ?: emptyList()
            return mapOf(
                "Category" to "ApplicationStatus",
                "Id" to "paperplay",
                "Title" to "Paper Play",
                "Status" to "Active",
                "IconName" to "paperplay",
                "IconPixmap" to pixmaps,
                "ItemIsMenu" to false,
                "Menu" to DBusPath(DbusTrayBus.MENU_PATH),
            )
        }

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A = props()[propertyName] as A

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) {}

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> =
            props().mapValues { (k, v) ->
                if (k == "IconPixmap") {
                    @Suppress("UNCHECKED_CAST")
                    Variant(v as List<SniPixmap>, "a(iiay)")
                } else {
                    Variant(v)
                }
            }
    }

    private inner class MenuEndpoint : DBusMenu, Properties {
        override fun isRemote(): Boolean = false
        override fun getObjectPath(): String = DbusTrayBus.MENU_PATH

        override fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): GetLayoutTuple =
            GetLayoutTuple(UInt32(1L), buildMenuLayout())

        override fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32) {
            if (eventId == "clicked") handleMenuClick(id)
        }

        override fun AboutToShow(id: Int): Boolean = false

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A = when (propertyName) {
            "Version" -> UInt32(3L) as A
            "Status" -> "normal" as A
            else -> null as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) {}

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> = mapOf(
            "Version" to Variant(UInt32(3L)),
            "Status" to Variant("normal"),
        )
    }

    companion object {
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
