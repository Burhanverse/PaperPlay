package io.max.paperplay.platform.linux

import java.io.File

/**
 * Manages `$XDG_CONFIG_HOME/autostart/paperplay.desktop` on Linux.
 */
object LinuxAutostart {
    private const val FILE_NAME = "paperplay.desktop"

    fun desktopFile(paths: LinuxPaths = LinuxPaths.current): File {
        val xdgConfigRoot = paths.configDir.parentFile ?: File(paths.homeDir, ".config")
        return File(File(xdgConfigRoot, "autostart"), FILE_NAME)
    }

    fun isEnabled(paths: LinuxPaths = LinuxPaths.current): Boolean = desktopFile(paths).isFile

    fun setEnabled(
        enabled: Boolean,
        paths: LinuxPaths = LinuxPaths.current,
        execPath: String = defaultExecCommand(),
    ): Boolean {
        val target = desktopFile(paths)
        return runCatching {
            if (enabled) {
                target.parentFile?.mkdirs()
                target.writeText(renderDesktopEntry(execPath))
            } else {
                if (target.exists()) target.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun renderDesktopEntry(execPath: String): String = buildString {
        appendLine("[Desktop Entry]")
        appendLine("Type=Application")
        appendLine("Name=Paper Play")
        appendLine("Comment=Telegram-backed music player")
        appendLine("Exec=$execPath --minimized")
        appendLine("Icon=paperplay")
        appendLine("Terminal=false")
        appendLine("Categories=Audio;Music;Player;AudioVideo;")
        appendLine("X-GNOME-Autostart-enabled=true")
    }

    fun defaultExecCommand(): String {
        val cmd = ProcessHandle.current().info().command().orElse(null)
        if (!cmd.isNullOrBlank() && !cmd.endsWith("/java")) {
            return if (' ' in cmd) "\"$cmd\"" else cmd
        }
        return "paperplay"
    }
}
