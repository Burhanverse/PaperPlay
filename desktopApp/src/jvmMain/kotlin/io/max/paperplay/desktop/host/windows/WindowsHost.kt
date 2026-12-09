package io.max.paperplay.desktop.host.windows

import io.max.paperplay.desktop.host.DesktopHost
import io.max.paperplay.desktop.host.copyToAwtClipboard
import java.awt.Point
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/**
 * Windows desktop host wrapping the existing Win32/COM/WinRT/PowerShell helpers
 * without changing their behaviour. Constructor performs zero native work.
 */
class WindowsHost : DesktopHost {
    override val name: String = "windows"

    override fun installMediaSession(window: Window, onAction: (String) -> Unit): Boolean =
        WindowsSmtc.install(window, onAction)

    override fun updateMediaSessionSong(title: String, artist: String, album: String, cover: String?) =
        WindowsSmtc.setSong(title, artist, album, cover)

    override fun updateMediaSessionPlayback(playing: Boolean, hasSong: Boolean) =
        WindowsSmtc.setPlaying(playing, hasSong)

    override fun startMediaKeys(isPlaying: () -> Boolean, onAction: (String) -> Unit) =
        WindowsMedia.start(isPlaying, onAction)

    override fun installTaskbarButtons(window: Window, onAction: (String) -> Unit) =
        TaskbarButtons.install(window, onAction)

    override fun updateTaskbarPlaying(playing: Boolean) =
        TaskbarButtons.setPlaying(playing)

    override fun releaseTaskbarButtons() =
        TaskbarButtons.release()

    override fun installWindowFrame(window: Window): Boolean =
        WindowsFrame.install(window)

    override fun applySurfaceColor(window: Window?, argb: Int) =
        WindowsTitleBar.applySurfaceColor(window, argb)

    override fun applyWindowTheme(window: Window?, dark: Boolean, backgroundArgb: Int, textArgb: Int) =
        WindowsTitleBar.apply(window, dark, backgroundArgb, textArgb)

    override fun reapplyWindowTheme(window: Window?) =
        WindowsTitleBar.reapply(window)

    override fun roundWindowCorners(window: Window?) =
        WindowsTitleBar.roundCorners(window)

    override val supportsBorderlessFullscreen: Boolean
        get() = BorderlessFullscreen.supported

    override fun setFullscreen(window: Window, on: Boolean): Boolean =
        BorderlessFullscreen.set(window, on)

    override fun workAreaBottom(scale: Double): Int? =
        BorderlessFullscreen.workAreaBottom(scale)

    override fun trimMemory() =
        MemoryTrim.trim()

    override fun copyTextToClipboard(text: String) =
        copyToAwtClipboard(text)

    override fun showInFolder(file: File) {
        runCatching { ProcessBuilder("explorer.exe", "/select,", file.absolutePath).start() }
    }

    override fun shareTextFile(fileName: String, text: String) {
        runCatching {
            val dir = File(System.getProperty("java.io.tmpdir"), "paperplay-shared").apply { mkdirs() }
            val f = File(dir, fileName).apply { writeText(text) }
            ProcessBuilder("explorer.exe", "/select,", f.absolutePath).start()
        }
    }

    override val supportsTray: Boolean
        get() = SystemTray.isSupported()

    override fun installTray(
        onOpen: () -> Unit,
        onPopup: (Point) -> Unit,
        onAvailabilityChanged: (Boolean) -> Unit,
        onPlayPause: () -> Unit,
        onNext: () -> Unit,
        onPrevious: () -> Unit,
        onQuit: () -> Unit,
    ): (() -> Unit)? {
        if (!SystemTray.isSupported()) { onAvailabilityChanged(false); return null }
        val url = Thread.currentThread().contextClassLoader.getResource("icon.png") ?: run { onAvailabilityChanged(false); return null }
        val image = ImageIO.read(url)
        val trayIcon = TrayIcon(image, "Paper Play").apply {
            isImageAutoSize = true
            addMouseListener(object : MouseAdapter() {
                // Windows delivers a left click reliably only as press and release, not as mouseClicked.
                override fun mouseReleased(e: MouseEvent) {
                    if (e.isPopupTrigger || e.button == MouseEvent.BUTTON3) onPopup(e.point)
                    else if (e.button == MouseEvent.BUTTON1) SwingUtilities.invokeLater { onOpen() }
                }
            })
            addActionListener { SwingUtilities.invokeLater { onOpen() } }
        }
        if (runCatching { SystemTray.getSystemTray().add(trayIcon) }.isFailure) { onAvailabilityChanged(false); return null }
        onAvailabilityChanged(true)
        return { SystemTray.getSystemTray().remove(trayIcon) }
    }

    override fun openFiles(title: String, patterns: String?, multiple: Boolean): List<File> =
        WindowsDialogs.openFiles(title, patterns, multiple)

    override fun saveFile(title: String, name: String): File? =
        WindowsDialogs.saveFile(title, name)

    override fun pickFolder(title: String): File? =
        WindowsDialogs.pickFolder(title)
}
