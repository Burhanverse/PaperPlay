package io.max.paperplay.desktop.host

import io.max.paperplay.desktop.host.linux.LinuxHost
import io.max.paperplay.desktop.host.windows.WindowsHost
import java.awt.Point
import java.awt.Window
import java.io.File

/**
 * OS host seam for desktopApp.
 *
 * Chosen once at startup by [DesktopHosts.current] so common desktop code never references
 * OS-specific classes (such as Win32/COM/WinRT helpers) directly.
 */
interface DesktopHost {
    val name: String

    // ---- media session & media keys ----
    fun installMediaSession(window: Window, onAction: (String) -> Unit): Boolean = false
    fun updateMediaSessionSong(title: String, artist: String, album: String, cover: String?) {}
    fun updateMediaSessionPlayback(playing: Boolean, hasSong: Boolean) {}

    data class MediaSessionCallbacks(
        val onAction: (String) -> Unit,
        val onRaise: () -> Unit = {},
        val onQuit: () -> Unit = {},
        val onSeekDeltaUs: (Long) -> Unit = {},
        val onSetPositionUs: (Long) -> Unit = {},
        val onSetLoopMode: (String) -> Unit = {},
        val onSetShuffle: (Boolean) -> Unit = {},
        val onSetVolume: (Double) -> Unit = {},
    )

    data class MediaSessionSnapshot(
        val trackKey: String = "",
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val coverPathOrUrl: String? = null,
        val durationUs: Long = 0L,
        val positionUs: Long = 0L,
        val playing: Boolean = false,
        val hasSong: Boolean = false,
        val canGoNext: Boolean = false,
        val canGoPrevious: Boolean = false,
        val loopMode: String = "None",
        val shuffle: Boolean = false,
        val volume: Double = 1.0,
    )

    val mediaSessionNeedsWindow: Boolean get() = true

    fun installMediaSessionV2(window: Window?, callbacks: MediaSessionCallbacks): Boolean =
        if (window != null) installMediaSession(window, callbacks.onAction) else false

    fun updateMediaSessionState(snapshot: MediaSessionSnapshot) {
        if (snapshot.hasSong) {
            updateMediaSessionSong(snapshot.title, snapshot.artist, snapshot.album, snapshot.coverPathOrUrl)
        }
        updateMediaSessionPlayback(snapshot.playing, snapshot.hasSong)
    }

    fun notifyMediaSessionSeeked(positionUs: Long) {}
    fun releaseMediaSession() {}

    fun startMediaKeys(isPlaying: () -> Boolean, onAction: (String) -> Unit) {}

    // ---- taskbar buttons ----
    fun installTaskbarButtons(window: Window, onAction: (String) -> Unit) {}
    fun updateTaskbarPlaying(playing: Boolean) {}
    fun releaseTaskbarButtons() {}

    // ---- window frame & title bar ----
    fun installWindowFrame(window: Window): Boolean = false
    fun applySurfaceColor(window: Window?, argb: Int) = applyAwtSurfaceColor(window, argb)
    fun applyWindowTheme(window: Window?, dark: Boolean, backgroundArgb: Int, textArgb: Int) {
        applyAwtSurfaceColor(window, backgroundArgb)
    }
    fun reapplyWindowTheme(window: Window?) {}
    fun roundWindowCorners(window: Window?) {}

    // ---- borderless fullscreen & work area ----
    val supportsBorderlessFullscreen: Boolean get() = false
    fun setFullscreen(window: Window, on: Boolean): Boolean = false
    fun workAreaBottom(scale: Double): Int? = null

    // ---- memory trim ----
    fun trimMemory() {
        System.gc()
    }

    // ---- share / show in folder ----
    fun copyTextToClipboard(text: String) = copyToAwtClipboard(text)
    fun showInFolder(file: File) {}
    fun shareTextFile(fileName: String, text: String) {}

    // ---- tray ----
    val supportsTray: Boolean get() = false
    val usesNativeTrayMenu: Boolean get() = false
    fun isTrayCurrentlyAvailable(): Boolean = supportsTray
    fun installTray(
        onOpen: () -> Unit,
        onPopup: (Point) -> Unit,
        onAvailabilityChanged: (Boolean) -> Unit = {},
        onPlayPause: () -> Unit = {},
        onNext: () -> Unit = {},
        onPrevious: () -> Unit = {},
        onQuit: () -> Unit = {},
    ): (() -> Unit)? = null
    fun installTray(onOpen: () -> Unit, onPopup: (Point) -> Unit): (() -> Unit)? =
        installTray(onOpen, onPopup, {})

    // ---- notifications ----
    fun showNotification(title: String, body: String) {}

    // ---- autostart ----
    val supportsAutostart: Boolean get() = false
    fun isAutostartEnabled(): Boolean = false
    fun setAutostartEnabled(enabled: Boolean): Boolean = false

    // ---- dialogs ----
    fun openFiles(title: String, patterns: String?, multiple: Boolean = false): List<File> =
        awtOpenFiles(title, patterns, multiple)

    fun saveFile(title: String, name: String): File? =
        awtSaveFile(title, name)

    fun pickFolder(title: String): File? =
        macPickFolder(title)
}

/** Safe fallback host for unsupported desktops (e.g. macOS or unknown OS). */
class NoopHost : DesktopHost {
    override val name: String = "noop"
}

object DesktopHosts {
    fun select(osName: String = System.getProperty("os.name").orEmpty()): DesktopHost = when {
        osName.startsWith("Windows", ignoreCase = true) -> WindowsHost()
        osName.startsWith("Linux", ignoreCase = true) -> LinuxHost()
        else -> NoopHost()
    }

    val current: DesktopHost by lazy { select() }
}
