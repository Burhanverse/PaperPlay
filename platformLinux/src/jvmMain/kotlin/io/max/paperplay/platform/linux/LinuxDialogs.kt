package io.max.paperplay.platform.linux

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@DBusInterfaceName("org.freedesktop.portal.FileChooser")
interface PortalFileChooser : DBusInterface {
    fun OpenFile(parentWindow: String, title: String, options: Map<String, Variant<*>>): DBusPath
    fun SaveFile(parentWindow: String, title: String, options: Map<String, Variant<*>>): DBusPath
}

@DBusInterfaceName("org.freedesktop.portal.Request")
interface PortalRequest : DBusInterface {
    class Response(
        path: String,
        val response: org.freedesktop.dbus.types.UInt32,
        val results: Map<String, Variant<*>>,
    ) : DBusSignal(path, response, results)
}

@DBusInterfaceName("org.freedesktop.FileManager1")
interface FreedesktopFileManager1 : DBusInterface {
    fun ShowItems(uris: List<String>, startupId: String)
}

enum class ToolDialogStatus {
    SELECTED,
    CANCELED,
    UNAVAILABLE,
}

data class ToolDialogOutcome(
    val status: ToolDialogStatus,
    val lines: List<String> = emptyList(),
)

/**
 * Linux desktop dialogs and file reveal:
 * 1. `org.freedesktop.portal.FileChooser` via [LinuxDbus]
 * 2. `zenity` (v3 and v4 arg builders + exit codes)
 * 3. `kdialog`
 * (Caller falls back to AWT/Swing when all return UNAVAILABLE.)
 */
object LinuxDialogs {
    fun buildPortalOpenOptions(
        token: String,
        multiple: Boolean,
        directory: Boolean,
    ): Map<String, Variant<*>> = buildMap {
        put("handle_token", Variant(token))
        if (multiple) put("multiple", Variant(true))
        if (directory) put("directory", Variant(true))
    }

    fun buildPortalSaveOptions(
        token: String,
        currentName: String,
    ): Map<String, Variant<*>> = buildMap {
        put("handle_token", Variant(token))
        if (currentName.isNotBlank()) put("current_name", Variant(currentName))
    }

    fun parseZenityMajorVersion(versionOutput: String): Int =
        versionOutput.trim().substringBefore('.').toIntOrNull() ?: 3

    fun buildZenityOpenArgs(
        title: String,
        patterns: String?,
        multiple: Boolean,
    ): List<String> = buildList {
        add("zenity")
        add("--file-selection")
        add("--title=$title")
        if (multiple) {
            add("--multiple")
            add("--separator=\n")
        }
        val globs = patterns?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (globs.isNotEmpty()) {
            add("--file-filter=${globs.joinToString(" ")}")
        }
    }

    fun buildZenitySaveArgs(
        title: String,
        name: String,
        zenityMajor: Int,
    ): List<String> = buildList {
        add("zenity")
        add("--file-selection")
        add("--save")
        // zenity 4 removed --confirm-overwrite (portal/GTK handles overwrite confirmation).
        if (zenityMajor < 4) add("--confirm-overwrite")
        add("--title=$title")
        if (name.isNotBlank()) add("--filename=$name")
    }

    fun buildZenityFolderArgs(title: String): List<String> = listOf(
        "zenity", "--file-selection", "--directory", "--title=$title",
    )

    fun classifyExitCode(exitCode: Int, stdoutLines: List<String>): ToolDialogOutcome = when (exitCode) {
        0 -> ToolDialogOutcome(ToolDialogStatus.SELECTED, stdoutLines.filter { it.isNotBlank() })
        1, 5 -> ToolDialogOutcome(ToolDialogStatus.CANCELED)
        else -> ToolDialogOutcome(ToolDialogStatus.UNAVAILABLE)
    }

    /** Parses `text/uri-list` payload (`file://` URIs with percent-escapes, ignoring `#` comments). */
    fun parseUriList(text: String): List<File> = text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .mapNotNull { line ->
            runCatching {
                if (line.startsWith("file://", ignoreCase = true)) File(URI(line)) else File(line)
            }.getOrNull()
        }
        .toList()

    fun openFilesViaPortalOrTools(
        title: String,
        patterns: String?,
        multiple: Boolean,
        dbus: LinuxDbus = LinuxDbus.shared,
    ): ToolDialogOutcome {
        portalChoose(
            method = "OpenFile",
            title = title,
            options = buildPortalOpenOptions("pp_${UUID.randomUUID().toString().replace("-", "")}", multiple, directory = false),
            dbus = dbus,
        )?.let { return it }

        val zOut = execTool(buildZenityOpenArgs(title, patterns, multiple))
        if (zOut.status != ToolDialogStatus.UNAVAILABLE) return zOut

        val kArgs = buildList {
            add("kdialog"); add("--getopenfilename"); add("."); add(patterns?.replace(';', ' ') ?: "*")
            add("--title"); add(title)
            if (multiple) { add("--multiple"); add("--separate-output") }
        }
        return execTool(kArgs)
    }

    fun saveFileViaPortalOrTools(
        title: String,
        name: String,
        dbus: LinuxDbus = LinuxDbus.shared,
    ): ToolDialogOutcome {
        portalChoose(
            method = "SaveFile",
            title = title,
            options = buildPortalSaveOptions("pp_${UUID.randomUUID().toString().replace("-", "")}", name),
            dbus = dbus,
        )?.let { return it }

        val zVer = execTool(listOf("zenity", "--version"))
        if (zVer.status == ToolDialogStatus.SELECTED) {
            val major = parseZenityMajorVersion(zVer.lines.firstOrNull().orEmpty())
            val zOut = execTool(buildZenitySaveArgs(title, name, major))
            if (zOut.status != ToolDialogStatus.UNAVAILABLE) return zOut
        }
        return execTool(listOf("kdialog", "--getsavefilename", name, "--title", title))
    }

    fun pickFolderViaPortalOrTools(
        title: String,
        dbus: LinuxDbus = LinuxDbus.shared,
    ): ToolDialogOutcome {
        portalChoose(
            method = "OpenFile",
            title = title,
            options = buildPortalOpenOptions("pp_${UUID.randomUUID().toString().replace("-", "")}", multiple = false, directory = true),
            dbus = dbus,
        )?.let { return it }

        val zOut = execTool(buildZenityFolderArgs(title))
        if (zOut.status != ToolDialogStatus.UNAVAILABLE) return zOut

        return execTool(listOf("kdialog", "--getexistingdirectory", ".", "--title", title))
    }

    fun showInFolder(file: File, dbus: LinuxDbus = LinuxDbus.shared) {
        if (dbus.hasOrCanActivateName("org.freedesktop.FileManager1")) {
            val ok = runCatching {
                dbus.withConnection(timeoutMs = 2_000L) { conn ->
                    val fm = conn.getRemoteObject(
                        "org.freedesktop.FileManager1",
                        "/org/freedesktop/FileManager1",
                        FreedesktopFileManager1::class.java,
                    )
                    fm.ShowItems(listOf(file.toURI().toString()), "")
                    true
                }
            }.getOrDefault(false)
            if (ok) return
        }
        val target = if (file.isDirectory) file else file.parentFile ?: file
        runCatching { ProcessBuilder("xdg-open", target.absolutePath).start() }
    }

    private fun portalChoose(
        method: String,
        title: String,
        options: Map<String, Variant<*>>,
        dbus: LinuxDbus,
    ): ToolDialogOutcome? {
        if (!dbus.hasOrCanActivateName("org.freedesktop.portal.Desktop")) return null
        return runCatching {
            val future = CompletableFuture<ToolDialogOutcome>()
            val token = (options["handle_token"]?.value as? String).orEmpty()
            val conn = dbus.ensureConnected()
            val sender = conn.uniqueName.removePrefix(":").replace('.', '_')
            val expectedPath = "/org/freedesktop/portal/desktop/request/$sender/$token"
            val handle = dbus.addSignalHandler(PortalRequest.Response::class.java, expectedPath) { sig ->
                val code = sig.response.toInt()
                if (code == 0) {
                    @Suppress("UNCHECKED_CAST")
                    val uris = sig.results["uris"]?.value as? List<String> ?: emptyList()
                    val paths = uris.mapNotNull { u -> runCatching { File(URI(u)).absolutePath }.getOrNull() }
                    future.complete(ToolDialogOutcome(ToolDialogStatus.SELECTED, paths))
                } else {
                    future.complete(ToolDialogOutcome(ToolDialogStatus.CANCELED))
                }
            }
            try {
                val chooser = conn.getRemoteObject(
                    "org.freedesktop.portal.Desktop",
                    "/org/freedesktop/portal/desktop",
                    PortalFileChooser::class.java,
                )
                if (method == "SaveFile") chooser.SaveFile("", title, options) else chooser.OpenFile("", title, options)
                future.get(120, TimeUnit.SECONDS)
            } finally {
                handle.close()
            }
        }.getOrNull()
    }

    private fun execTool(cmd: List<String>): ToolDialogOutcome = try {
        val p = ProcessBuilder(cmd).redirectErrorStream(false).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val lines = p.inputStream.bufferedReader(Charsets.UTF_8).readLines()
        val code = p.waitFor()
        classifyExitCode(code, lines)
    } catch (_: Throwable) {
        ToolDialogOutcome(ToolDialogStatus.UNAVAILABLE)
    }
}
