package io.max.paperplay.player.windows

import io.max.paperplay.player.DesktopOutputDevice
import io.max.paperplay.player.OutputBackend
import io.max.paperplay.player.WindowsOutputDevice

/** Windows WASAPI output backend delegating to [WindowsOutputDevice]. */
class WindowsOutputBackend : OutputBackend {
    override val name: String = "windows"

    override fun current(): DesktopOutputDevice? =
        WindowsOutputDevice.current()?.toDesktop()

    override fun all(): List<DesktopOutputDevice> =
        WindowsOutputDevice.all().map { it.toDesktop() }

    override fun otherAppPlaying(): Boolean =
        WindowsOutputDevice.otherAppPlaying()

    override fun mpvDeviceSpec(device: DesktopOutputDevice): String =
        "wasapi/${device.id}"

    private fun WindowsOutputDevice.toDesktop() =
        DesktopOutputDevice(id = id, name = name, headphones = headphones, bluetooth = bluetooth)
}
