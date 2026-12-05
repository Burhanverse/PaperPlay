package io.max.paperplay.desktop.host.windows

import io.max.paperplay.desktop.host.awtOpenFiles
import io.max.paperplay.desktop.host.awtSaveFile
import io.max.paperplay.desktop.host.swingPickFolder
import java.io.File

/**
 * Explorer-style Windows file and folder dialogs (WinForms / IFileDialog via PowerShell),
 * falling back to AWT/Swing if PowerShell fails.
 */
internal object WindowsDialogs {
    private fun q(s: String) = "'" + s.replace("'", "''") + "'"

    private fun run(vararg cmd: String): List<String>? = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(false).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = p.inputStream.bufferedReader(Charsets.UTF_8).readText().lines().filter { it.isNotBlank() }
        p.waitFor()
        out
    }.getOrNull()

    private fun powershell(script: String): List<String>? {
        val full = "[Console]::OutputEncoding = [Text.Encoding]::UTF8\n" + script
        return run(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-STA", "-EncodedCommand",
            java.util.Base64.getEncoder().encodeToString(full.toByteArray(Charsets.UTF_16LE)),
        )
    }

    private fun winFilter(patterns: String?) = (if (patterns != null) "Files|$patterns|" else "") + "All files|*.*"

    private const val WIN_HOST = """
Add-Type -AssemblyName System.Windows.Forms
[System.Windows.Forms.Application]::EnableVisualStyles()
${'$'}host1 = New-Object System.Windows.Forms.Form
${'$'}host1.TopMost = ${'$'}true; ${'$'}host1.ShowInTaskbar = ${'$'}false; ${'$'}host1.Opacity = 0
${'$'}host1.StartPosition = 'CenterScreen'; ${'$'}host1.Width = 1; ${'$'}host1.Height = 1
${'$'}host1.Show()
"""

    fun openFiles(title: String, patterns: String?, multiple: Boolean = false): List<File> {
        val picked = powershell(WIN_HOST + """
${'$'}d = New-Object System.Windows.Forms.OpenFileDialog
${'$'}d.Title = ${q(title)}; ${'$'}d.Filter = ${q(winFilter(patterns))}; ${'$'}d.Multiselect = ${if (multiple) "${'$'}true" else "${'$'}false"}
if (${'$'}d.ShowDialog(${'$'}host1) -eq 'OK') { ${'$'}d.FileNames }
""")
        if (picked != null) return picked.map(::File).filter { it.exists() }
        return awtOpenFiles(title, patterns, multiple)
    }

    fun saveFile(title: String, name: String): File? {
        val ext = name.substringAfterLast('.', "")
        val picked = powershell(WIN_HOST + """
${'$'}d = New-Object System.Windows.Forms.SaveFileDialog
${'$'}d.Title = ${q(title)}; ${'$'}d.FileName = ${q(name)}; ${'$'}d.OverwritePrompt = ${'$'}true
${'$'}d.Filter = ${q(if (ext.isNotEmpty()) "${ext.uppercase()} file|*.$ext|All files|*.*" else "All files|*.*")}; ${'$'}d.DefaultExt = ${q(ext)}
if (${'$'}d.ShowDialog(${'$'}host1) -eq 'OK') { ${'$'}d.FileName }
""")
        if (picked != null) return picked.firstOrNull()?.let(::File)
        return awtSaveFile(title, name)
    }

    fun pickFolder(title: String): File? {
        val log = io.max.paperplay.player.PlayLog
        val outFile = File.createTempFile("paperplay-folder", ".txt")
        val script = ("\$ProgressPreference = 'SilentlyContinue'" + WIN_HOST + FOLDER_SCRIPT)
            .replace("__TITLE__", title.replace("'", "''"))
            .replace("__OUT__", outFile.path.replace("'", "''"))
        val t0 = System.currentTimeMillis()
        var console = ""
        val failed = try {
            val p = ProcessBuilder(
                "powershell.exe", "-NoProfile", "-NonInteractive", "-STA", "-ExecutionPolicy", "Bypass", "-EncodedCommand",
                java.util.Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE)),
            ).redirectErrorStream(true).start()
            console = p.inputStream.bufferedReader().readText().trim()
            p.waitFor()
            false
        } catch (e: Throwable) {
            log.log("upload", "folder dialog could not start: ${e::class.simpleName} ${e.message}")
            true
        }
        val answer = runCatching { outFile.readText(Charsets.UTF_8).trim() }.getOrDefault("")
        outFile.delete()
        log.log("upload", "folder dialog closed after ${System.currentTimeMillis() - t0} ms, answer \"$answer\"" + if (console.isNotEmpty()) ", console: ${console.take(300)}" else "")
        if (failed || (answer.isEmpty() && console.isNotEmpty())) return swingPickFolder(title)
        return answer.takeIf { it.isNotEmpty() && File(it).isDirectory }?.let(::File)
    }

    private val FOLDER_SCRIPT = """
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class FolderPick {
  [ComImport, Guid("DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7")] class FileOpenDialog {}
  [ComImport, Guid("43826d1e-e718-42ee-bc55-a1e261c37bfe"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
  interface IShellItem {
    void BindToHandler(IntPtr pbc, ref Guid bhid, ref Guid riid, out IntPtr ppv);
    void GetParent(out IShellItem ppsi);
    void GetDisplayName(uint sigdnName, [MarshalAs(UnmanagedType.LPWStr)] out string name);
    void GetAttributes(uint mask, out uint attrs);
    void Compare(IShellItem psi, uint hint, out int order);
  }
  [ComImport, Guid("42f85136-db7e-439c-85f1-e4075d135fc8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
  interface IFileDialog {
    [PreserveSig] int Show(IntPtr hwnd);
    void SetFileTypes(uint c, IntPtr t);
    void SetFileTypeIndex(uint i);
    void GetFileTypeIndex(out uint i);
    void Advise(IntPtr p, out uint cookie);
    void Unadvise(uint cookie);
    void SetOptions(uint o);
    void GetOptions(out uint o);
    void SetDefaultFolder(IShellItem s);
    void SetFolder(IShellItem s);
    void GetFolder(out IShellItem s);
    void GetCurrentSelection(out IShellItem s);
    void SetFileName([MarshalAs(UnmanagedType.LPWStr)] string n);
    void GetFileName([MarshalAs(UnmanagedType.LPWStr)] out string n);
    void SetTitle([MarshalAs(UnmanagedType.LPWStr)] string t);
    void SetOkButtonLabel([MarshalAs(UnmanagedType.LPWStr)] string t);
    void SetFileNameLabel([MarshalAs(UnmanagedType.LPWStr)] string t);
    void GetResult(out IShellItem s);
  }
  public static string Pick(string title, IntPtr owner) {
    var d = (IFileDialog)new FileOpenDialog();
    uint o; d.GetOptions(out o);
    d.SetOptions(o | 0x20 | 0x40);
    d.SetTitle(title);
    if (d.Show(owner) != 0) return "";
    IShellItem r; d.GetResult(out r);
    string path; r.GetDisplayName(0x80058000, out path);
    return path;
  }
}
'@
${'$'}r = [FolderPick]::Pick('__TITLE__', ${'$'}host1.Handle)
[IO.File]::WriteAllText('__OUT__', ${'$'}r, (New-Object Text.UTF8Encoding ${'$'}false))
""".trimIndent()
}
