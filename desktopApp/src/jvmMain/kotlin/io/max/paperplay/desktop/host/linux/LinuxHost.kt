package io.max.paperplay.desktop.host.linux

import io.max.paperplay.core.metadata.splitArtists
import io.max.paperplay.desktop.host.DesktopHost
import io.max.paperplay.desktop.host.awtOpenFiles
import io.max.paperplay.desktop.host.awtSaveFile
import io.max.paperplay.desktop.host.swingPickFolder
import io.max.paperplay.platform.linux.LinuxMprisService
import io.max.paperplay.platform.linux.LinuxNotifications
import io.max.paperplay.platform.linux.MprisCallbacks
import io.max.paperplay.platform.linux.MprisLoopStatus
import io.max.paperplay.platform.linux.MprisPlaybackStatus
import io.max.paperplay.platform.linux.MprisSnapshot
import java.awt.Window
import java.io.File

/**
 * Linux desktop host implementation.
 *
 * Provides MPRIS (`org.mpris.MediaPlayer2.paperplay`), freedesktop notifications,
 * AWT/Swing surface tinting, xdg-open file reveal, and zenity/kdialog dialogs.
 */
class LinuxHost : DesktopHost {
    override val name: String = "linux"

    @Volatile
    private var mpris: LinuxMprisService? = null

    override fun installMediaSessionV2(window: Window, callbacks: DesktopHost.MediaSessionCallbacks): Boolean {
        if (mpris != null) return true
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
            log = { io.max.paperplay.core.app.appLog("mpris", it) },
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
        val target = if (file.isDirectory) file else file.parentFile ?: file
        runCatching { ProcessBuilder("xdg-open", target.absolutePath).start() }
    }

    override fun shareTextFile(fileName: String, text: String) {
        runCatching {
            val dir = File(System.getProperty("java.io.tmpdir"), "paperplay-shared").apply { mkdirs() }
            val f = File(dir, fileName).apply { writeText(text) }
            showInFolder(f)
        }
    }

    override fun openFiles(title: String, patterns: String?, multiple: Boolean): List<File> {
        val picked = runCmd(
            "zenity", "--file-selection", "--title=$title",
            if (multiple) "--multiple" else "--title=$title",
            "--separator=\n",
            *patterns?.let { arrayOf("--file-filter=" + it.replace(';', ' ')) } ?: emptyArray(),
        ) ?: runCmd(
            "kdialog", "--getopenfilename", ".", patterns?.replace(';', ' ') ?: "*", "--title", title,
            *(if (multiple) arrayOf("--multiple", "--separate-output") else emptyArray()),
        )
        if (picked != null) return picked.map(::File).filter { it.exists() }
        return awtOpenFiles(title, patterns, multiple)
    }

    override fun saveFile(title: String, name: String): File? {
        val picked = runCmd("zenity", "--file-selection", "--save", "--confirm-overwrite", "--title=$title", "--filename=$name")
            ?: runCmd("kdialog", "--getsavefilename", name, "--title", title)
        if (picked != null) return picked.firstOrNull()?.let(::File)
        return awtSaveFile(title, name)
    }

    override fun pickFolder(title: String): File? {
        val picked = runCmd("zenity", "--file-selection", "--directory", "--title=$title")
            ?: runCmd("kdialog", "--getexistingdirectory", ".", "--title", title)
        if (picked != null) return picked.firstOrNull()?.let(::File)
        return swingPickFolder(title)
    }

    private fun runCmd(vararg cmd: String): List<String>? = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(false).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = p.inputStream.bufferedReader(Charsets.UTF_8).readText().lines().filter { it.isNotBlank() }
        p.waitFor()
        out
    }.getOrNull()
}
