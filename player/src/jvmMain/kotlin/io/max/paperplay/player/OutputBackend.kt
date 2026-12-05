package io.max.paperplay.player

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
    fun current(): DesktopOutputDevice?
    fun all(): List<DesktopOutputDevice>
    fun otherAppPlaying(): Boolean = false
    fun mpvDeviceSpec(device: DesktopOutputDevice): String = device.id
}

/** Fallback output backend when no OS-specific backend is available (e.g. Linux before PulseAudio/PipeWire backend, macOS). */
object NoopOutputBackend : OutputBackend {
    override val name: String = "noop"
    override fun current(): DesktopOutputDevice? = null
    override fun all(): List<DesktopOutputDevice> = emptyList()
}

object OutputBackends {
    fun select(osName: String = System.getProperty("os.name").orEmpty()): OutputBackend = when {
        osName.startsWith("Windows", ignoreCase = true) -> WindowsOutputBackend()
        else -> NoopOutputBackend
    }

    val current: OutputBackend by lazy { select() }
}
