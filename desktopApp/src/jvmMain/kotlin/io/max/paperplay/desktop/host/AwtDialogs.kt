package io.max.paperplay.desktop.host

import java.awt.FileDialog
import java.awt.Toolkit
import java.awt.Window
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.swing.JFileChooser
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities

/**
 * Paints the underlying AWT/Swing window surface immediately so Windows/Linux never flashes a bright
 * white frame before Skia draws the first frame (on startup, tray restore, mini window, or theme change).
 */
internal fun applyAwtSurfaceColor(window: Window?, argb: Int) {
    val w = window ?: return
    val color = java.awt.Color(argb, false)
    runCatching {
        w.background = color
        if (w is RootPaneContainer) {
            w.rootPane?.background = color
            w.contentPane?.background = color
            w.layeredPane?.background = color
        }
    }
}

internal fun copyToAwtClipboard(text: String) {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
}

internal fun awtOpenFiles(title: String, patterns: String?, multiple: Boolean): List<File> {
    val d = FileDialog(null as java.awt.Frame?, title, FileDialog.LOAD)
    d.isMultipleMode = multiple
    if (patterns != null) d.file = patterns
    d.isVisible = true
    return d.files.toList()
}

internal fun awtSaveFile(title: String, name: String): File? {
    val d = FileDialog(null as java.awt.Frame?, title, FileDialog.SAVE)
    d.file = name
    d.isVisible = true
    return d.files.firstOrNull()
}

internal fun swingPickFolder(title: String): File? {
    var result: File? = null
    SwingUtilities.invokeAndWait {
        val c = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        }
        if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) result = c.selectedFile
    }
    return result
}

internal fun macPickFolder(title: String): File? {
    System.setProperty("apple.awt.fileDialogForDirectories", "true")
    return try {
        val d = FileDialog(null as java.awt.Frame?, title, FileDialog.LOAD)
        d.isVisible = true
        d.files.firstOrNull()
    } finally {
        System.setProperty("apple.awt.fileDialogForDirectories", "false")
    }
}
