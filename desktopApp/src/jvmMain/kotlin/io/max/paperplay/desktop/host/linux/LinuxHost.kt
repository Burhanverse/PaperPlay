package io.max.paperplay.desktop.host.linux

import io.max.paperplay.core.metadata.splitArtists
import io.max.paperplay.desktop.host.DesktopHost
import io.max.paperplay.desktop.host.awtOpenFiles
import io.max.paperplay.desktop.host.awtSaveFile
import io.max.paperplay.desktop.host.swingPickFolder
import io.max.paperplay.platform.linux.DbusTrayBus
import io.max.paperplay.platform.linux.LinuxAutostart
import io.max.paperplay.platform.linux.LinuxDialogs
import io.max.paperplay.platform.linux.LinuxMprisService
import io.max.paperplay.platform.linux.LinuxNotifications
import io.max.paperplay.platform.linux.LinuxTrayService
import io.max.paperplay.platform.linux.MprisCallbacks
import io.max.paperplay.platform.linux.MprisLoopStatus
import io.max.paperplay.platform.linux.MprisPlaybackStatus
import io.max.paperplay.platform.linux.MprisSnapshot
import io.max.paperplay.platform.linux.ToolDialogStatus
import io.max.paperplay.platform.linux.TrayKind
import io.max.paperplay.platform.linux.TraySelection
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
 * Linux desktop host implementation.
 *
 * Provides MPRIS (`org.mpris.MediaPlayer2.paperplay`), StatusNotifierItem + DBusMenu tray
 * (with AWT fallback), freedesktop notifications, portal/zenity/kdialog dialogs,
 * FileManager1/xdg-open reveal, and XDG autostart.
 */
class LinuxHost : DesktopHost {
    override val name: String = "linux"

    @Volatile
    private var mpris: LinuxMprisService? = null

    @Volatile
    private var trayService: LinuxTrayService? = null

    override val supportsTray: Boolean
        get() = isTrayCurrentlyAvailable()

    override val usesNativeTrayMenu: Boolean
        get() = trayService?.activeKind == TrayKind.STATUS_NOTIFIER_ITEM

    override fun isTrayCurrentlyAvailable(): Boolean {
        trayService?.let { return it.isAvailable }
        return TraySelection.select(
            hasSniWatcher = DbusTrayBus(log = { io.max.paperplay.core.app.appLog("tray", it) }).isWatcherPresent(),
            awtTraySupported = runCatching { SystemTray.isSupported() }.getOrDefault(false),
        ) != TrayKind.NONE
    }

    override fun installTray(
        onOpen: () -> Unit,
        onPopup: (Point) -> Unit,
        onAvailabilityChanged: (Boolean) -> Unit,
        onPlayPause: () -> Unit,
        onNext: () -> Unit,
        onPrevious: () -> Unit,
        onQuit: () -> Unit,
    ): (() -> Unit)? {
        var awtTrayIcon: TrayIcon? = null
        val trayLog: (String) -> Unit = { io.max.paperplay.core.app.appLog("tray", it) }
        val svc = LinuxTrayService(
            bus = DbusTrayBus(log = trayLog),
            awtTraySupported = { runCatching { SystemTray.isSupported() }.getOrDefault(false) },
            iconImage = {
                Thread.currentThread().contextClassLoader.getResource("icon.png")?.let { runCatching { ImageIO.read(it) }.getOrNull() }
            },
            onToggleWindow = onOpen,
            onPlayPause = onPlayPause,
            onNext = onNext,
            onPrevious = onPrevious,
            onQuit = onQuit,
            log = trayLog,
        )
        trayService = svc
        val kind = svc.start()
        if (kind == TrayKind.AWT_TRAY) {
            runCatching {
                val url = Thread.currentThread().contextClassLoader.getResource("icon.png")
                if (url != null) {
                    val icon = TrayIcon(ImageIO.read(url), "Paper Play").apply {
                        isImageAutoSize = true
                        addMouseListener(object : MouseAdapter() {
                            override fun mouseReleased(e: MouseEvent) {
                                if (e.isPopupTrigger || e.button == MouseEvent.BUTTON3) onPopup(e.point)
                                else if (e.button == MouseEvent.BUTTON1) SwingUtilities.invokeLater { onOpen() }
                            }
                        })
                    }
                    SystemTray.getSystemTray().add(icon)
                    awtTrayIcon = icon
                }
            }
        }
        val watch = svc.addAvailabilityListener(onAvailabilityChanged)
        return {
            runCatching { watch.close() }
            awtTrayIcon?.let { runCatching { SystemTray.getSystemTray().remove(it) } }
            svc.close()
            if (trayService === svc) trayService = null
        }
    }

    override val supportsAutostart: Boolean get() = true
    override fun isAutostartEnabled(): Boolean = LinuxAutostart.isEnabled()
    override fun setAutostartEnabled(enabled: Boolean): Boolean = LinuxAutostart.setEnabled(enabled)

    override val mediaSessionNeedsWindow: Boolean get() = false

    override fun installMediaSessionV2(window: Window?, callbacks: DesktopHost.MediaSessionCallbacks): Boolean {
        if (mpris != null) return true
        val mprisLog: (String) -> Unit = { io.max.paperplay.core.app.appLog("mpris", it) }
        val svc = LinuxMprisService(
            callbacks = MprisCallbacks(
                onRaise = callbacks.onRaise,
                onQuit = callbacks.onQuit,
                onPlay = { callbacks.onAction("play") },
                onPause = { callbacks.onAction("pause") },
                onPlayPause = { callbacks.onAction("playpause") },
                onStop = { callbacks.onAction("stop") },
                onNext = { callbacks.onAction("next") },
                onPrevious = { callbacks.onAction("previous") },
                onSeekDeltaUs = callbacks.onSeekDeltaUs,
                onSetPositionUs = callbacks.onSetPositionUs,
                onSetLoopStatus = { callbacks.onSetLoopMode(it.wire) },
                onSetShuffle = callbacks.onSetShuffle,
                onSetVolume = callbacks.onSetVolume,
            ),
            bus = io.max.paperplay.platform.linux.DbusMprisBus(log = mprisLog),
            log = mprisLog,
        )
        if (!svc.start()) {
            svc.close()
            return false
        }
        mpris = svc
        return true
    }

    override fun updateMediaSessionState(snapshot: DesktopHost.MediaSessionSnapshot) {
        val svc = mpris ?: return
        val status = when {
            !snapshot.hasSong -> MprisPlaybackStatus.Stopped
            snapshot.playing -> MprisPlaybackStatus.Playing
            else -> MprisPlaybackStatus.Paused
        }
        val loop = MprisLoopStatus.entries.firstOrNull { it.wire == snapshot.loopMode } ?: MprisLoopStatus.None
        val artists = splitArtists(snapshot.artist).ifEmpty {
            listOfNotNull(snapshot.artist.takeIf { it.isNotBlank() })
        }
        svc.update(
            MprisSnapshot(
                trackKey = snapshot.trackKey,
                title = snapshot.title,
                artists = artists,
                album = snapshot.album,
                coverPathOrUrl = snapshot.coverPathOrUrl,
                durationUs = snapshot.durationUs,
                positionUs = snapshot.positionUs,
                playbackStatus = status,
                loopStatus = loop,
                shuffle = snapshot.shuffle,
                volume = snapshot.volume,
                canGoNext = snapshot.canGoNext,
                canGoPrevious = snapshot.canGoPrevious,
                canSeek = snapshot.durationUs > 0L,
            ),
        )
    }

    override fun notifyMediaSessionSeeked(positionUs: Long) {
        mpris?.notifySeeked(positionUs)
    }

    override fun releaseMediaSession() {
        mpris?.close()
        mpris = null
    }

    override fun showNotification(title: String, body: String) {
        LinuxNotifications.show(title, body)
    }

    override fun showInFolder(file: File) {
        LinuxDialogs.showInFolder(file)
    }

    override fun shareTextFile(fileName: String, text: String) {
        runCatching {
            val dir = File(System.getProperty("java.io.tmpdir"), "paperplay-shared").apply { mkdirs() }
            val f = File(dir, fileName).apply { writeText(text) }
            showInFolder(f)
        }
    }

    override fun openFiles(title: String, patterns: String?, multiple: Boolean): List<File> {
        val res = LinuxDialogs.openFilesViaPortalOrTools(title, patterns, multiple)
        return when (res.status) {
            ToolDialogStatus.SELECTED -> res.lines.map(::File).filter { it.exists() }
            ToolDialogStatus.CANCELED -> emptyList()
            ToolDialogStatus.UNAVAILABLE -> awtOpenFiles(title, patterns, multiple)
        }
    }

    override fun saveFile(title: String, name: String): File? {
        val res = LinuxDialogs.saveFileViaPortalOrTools(title, name)
        return when (res.status) {
            ToolDialogStatus.SELECTED -> res.lines.firstOrNull()?.let(::File)
            ToolDialogStatus.CANCELED -> null
            ToolDialogStatus.UNAVAILABLE -> awtSaveFile(title, name)
        }
    }

    override fun pickFolder(title: String): File? {
        val res = LinuxDialogs.pickFolderViaPortalOrTools(title)
        return when (res.status) {
            ToolDialogStatus.SELECTED -> res.lines.firstOrNull()?.let(::File)
            ToolDialogStatus.CANCELED -> null
            ToolDialogStatus.UNAVAILABLE -> swingPickFolder(title)
        }
    }
}
