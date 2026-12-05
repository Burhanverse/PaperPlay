package io.max.paperplay.desktop.host.linux

import io.max.paperplay.desktop.host.DesktopHost
import io.max.paperplay.desktop.host.awtOpenFiles
import io.max.paperplay.desktop.host.awtSaveFile
import io.max.paperplay.desktop.host.swingPickFolder
import java.io.File

/**
 * Linux desktop host implementation.
 *
 * Initial minimal implementation: AWT/Swing surface tinting, xdg-open file reveal,
 * zenity/kdialog file/folder dialogs with AWT/Swing fallbacks, and safe no-ops for
 * MPRIS/tray/notifications/autostart (to be implemented in later tasks).
 */
class LinuxHost : DesktopHost {
    override val name: String = "linux"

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
