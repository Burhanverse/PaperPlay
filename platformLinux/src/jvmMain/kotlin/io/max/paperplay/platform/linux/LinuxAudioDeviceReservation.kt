package io.max.paperplay.platform.linux

import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface

/**
 * Abstraction for acquiring/releasing exclusive access to an ALSA audio card on Linux
 * (e.g. via `org.freedesktop.ReserveDevice1` so PipeWire/WirePlumber releases the hardware node).
 */
interface AudioDeviceReservation : AutoCloseable {
    data class ReservationResult(val granted: Boolean, val reason: String? = null)

    fun acquire(cardIndex: Int, priority: Int = 10): ReservationResult
    fun release(cardIndex: Int)
    fun releaseAll()
    override fun close() = releaseAll()
}

@DBusInterfaceName("org.freedesktop.ReserveDevice1")
interface ReserveDevice1 : DBusInterface {
    fun RequestRelease(priority: Int): Boolean
}

class LinuxAudioDeviceReservation(
    private val dbus: LinuxDbus = LinuxDbus.shared,
) : AudioDeviceReservation {
    private val heldCards = linkedSetOf<Int>()
    private val lock = Any()

    override fun acquire(cardIndex: Int, priority: Int): AudioDeviceReservation.ReservationResult = synchronized(lock) {
        if (cardIndex in heldCards) return AudioDeviceReservation.ReservationResult(true)
        val busName = "org.freedesktop.ReserveDevice1.Audio$cardIndex"
        val objPath = "/org/freedesktop/ReserveDevice1/Audio$cardIndex"
        if (!dbus.isAvailable()) {
            // No session bus -> no PipeWire/WirePlumber D-Bus reservation needed/possible; ALSA open decides.
            return AudioDeviceReservation.ReservationResult(true)
        }
        return try {
            val granted = dbus.withConnection(timeoutMs = 2_500L) { conn ->
                val bus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
                if (bus.NameHasOwner(busName)) {
                    val dev = conn.getRemoteObject(busName, objPath, ReserveDevice1::class.java)
                    val released = runCatching { dev.RequestRelease(priority) }.getOrDefault(false)
                    if (!released) return@withConnection false
                }
                // RequestName(flags = 0: do not queue) to hold the reservation while playing direct ALSA.
                val rc = bus.RequestName(busName, org.freedesktop.dbus.types.UInt32(0L))
                rc.toInt() == 1 || rc.toInt() == 4 // PRIMARY_OWNER (1) or ALREADY_OWNER (4)
            }
            if (granted) {
                heldCards += cardIndex
                AudioDeviceReservation.ReservationResult(true)
            } else {
                AudioDeviceReservation.ReservationResult(
                    granted = false,
                    reason = "Sound server refused to release Audio$cardIndex (device busy)",
                )
            }
        } catch (t: Throwable) {
            AudioDeviceReservation.ReservationResult(
                granted = false,
                reason = "Could not reserve Audio$cardIndex: ${t.message ?: t::class.simpleName}",
            )
        }
    }

    override fun release(cardIndex: Int) = synchronized(lock) {
        if (cardIndex !in heldCards) return
        heldCards -= cardIndex
        val busName = "org.freedesktop.ReserveDevice1.Audio$cardIndex"
        runCatching {
            dbus.withConnection(timeoutMs = 1_500L) { conn ->
                val bus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
                bus.ReleaseName(busName)
            }
        }
        Unit
    }

    override fun releaseAll() = synchronized(lock) {
        for (card in heldCards.toList()) {
            release(card)
        }
    }
}
