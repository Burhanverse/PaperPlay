package io.max.paperplay.ui

import io.max.paperplay.platform.linux.LinuxPaths
import io.max.paperplay.player.OutputBackends

actual fun listOutputDevices(): List<Pair<String, String>> = OutputBackends.current.all().map { it.id to it.name }

actual fun defaultOutputLabel(): String = OutputBackends.current.defaultDeviceLabel

actual fun bitPerfectHardwareUnavailable(): String? = OutputBackends.current.bitPerfectUnavailableReason

actual fun isLinuxDesktopPlatform(): Boolean = LinuxPaths.isLinux()

actual fun supportsTaskbarButtons(): Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

actual fun mpvEngineSubtitle(): String = if (LinuxPaths.isLinux()) {
    "Equalizer with bass, direct ALSA bit-perfect output and earphone profiles. Uses system libmpv (libmpv2); without it the player stays on VLC. Restart to apply"
} else {
    "Equalizer with bass, exclusive output and earphone profiles. Needs libmpv next to the app; without it the player stays on VLC. Restart to apply"
}
