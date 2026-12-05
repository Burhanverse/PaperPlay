package io.max.paperplay.player

import io.max.paperplay.player.linux.LinuxOutputBackend
import io.max.paperplay.player.windows.WindowsOutputBackend

/** Platform-neutral desktop audio output endpoint description. */
data class DesktopOutputDevice(
    val id: String,
    val name: String,
    val headphones: Boolean,
    val bluetooth: Boolean,
)

/**
 * OS seam for desktop audio output discovery and mpv device spec formatting.
 */
interface OutputBackend {
    val name: String
    val defaultDeviceLabel: String get() = "Windows default"
    val standardOutputNote: String get() = "Windows mixes sound at the format set in Sound settings."
    val bitPerfectUnavailableReason: String? get() = null

    fun current(): DesktopOutputDevice?
    fun all(): List<DesktopOutputDevice>
    fun otherAppPlaying(): Boolean = false
    fun mpvDeviceSpec(device: DesktopOutputDevice): String = device.id
    fun stableDeviceKey(device: DesktopOutputDevice): String = "desktop:${device.id}"
    fun refreshFromMpvJson(json: String) {}
}

/** Fallback output backend when no OS-specific backend is available (e.g. macOS). */
object NoopOutputBackend : OutputBackend {
    override val name: String = "noop"
    override val defaultDeviceLabel: String = "System default"
    override val standardOutputNote: String = "The system audio mixer controls output rate and format."
    override fun current(): DesktopOutputDevice? = null
    override fun all(): List<DesktopOutputDevice> = emptyList()
}

object OutputBackends {
    fun select(osName: String = System.getProperty("os.name").orEmpty()): OutputBackend = when {
        osName.startsWith("Windows", ignoreCase = true) -> WindowsOutputBackend()
        osName.contains("Linux", ignoreCase = true) -> LinuxOutputBackend()
        else -> NoopOutputBackend
    }

    val current: OutputBackend by lazy { select() }
}
