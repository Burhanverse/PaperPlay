package io.max.paperplay.platform.linux

import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

@DBusInterfaceName("org.freedesktop.Notifications")
interface FreedesktopNotifications : DBusInterface {
    fun Notify(
        appName: String,
        replacesId: UInt32,
        appIcon: String,
        summary: String,
        body: String,
        actions: List<String>,
        hints: Map<String, Variant<*>>,
        expireTimeout: Int,
    ): UInt32
}

/**
 * Sends desktop notifications via `org.freedesktop.Notifications` over [LinuxDbus].
 * Quiet no-op if the session bus or notification daemon is unavailable.
 */
object LinuxNotifications {
    fun show(
        title: String,
        body: String,
        dbus: LinuxDbus = LinuxDbus.shared,
    ) {
        if (!dbus.hasOrCanActivateName("org.freedesktop.Notifications")) return
        runCatching {
            dbus.withConnection(timeoutMs = 2_000L) { conn ->
                val n = conn.getRemoteObject(
                    "org.freedesktop.Notifications",
                    "/org/freedesktop/Notifications",
                    FreedesktopNotifications::class.java,
                )
                n.Notify(
                    appName = "PaperPlay",
                    replacesId = UInt32(0L),
                    appIcon = "paperplay",
                    summary = title,
                    body = body,
                    actions = emptyList(),
                    hints = emptyMap(),
                    expireTimeout = -1,
                )
            }
        }
    }
}
