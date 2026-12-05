package io.max.paperplay.player

import io.max.paperplay.platform.linux.LinuxLibraryPaths
import java.io.File

internal data class LinuxVlcDiscovery(
    val libDir: File,
    val pluginsDir: File?,
)

private fun hasLinuxVlcLib(dir: File): Boolean =
    File(dir, "libvlc.so.5").isFile || File(dir, "libvlc.so").isFile

/**
 * Pure discovery helper for Linux libvlc (`libvlc.so.5` or `libvlc.so`) and its plugins directory.
 * Honours `VLC_PLUGIN_PATH`, then `<libDir>/plugins`, `<libDir>/vlc/plugins`, then distro plugin
 * paths for Arch, Debian/Ubuntu multiarch, and Fedora.
 */
internal fun discoverLinuxVlc(
    bundledDirs: List<File>,
    paperplayVlcEnv: String?,
    vlcPluginPathEnv: String?,
    systemLibDirs: List<File> = LinuxLibraryPaths.vlcSystemLibDirs.map(::File),
    systemPluginDirs: List<File> = LinuxLibraryPaths.vlcSystemPluginDirs.map(::File),
): LinuxVlcDiscovery? {
    val libDir = bundledDirs.firstOrNull(::hasLinuxVlcLib)
        ?: paperplayVlcEnv?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf(::hasLinuxVlcLib)
        ?: systemLibDirs.firstOrNull(::hasLinuxVlcLib)
        ?: return null

    val pluginsDir = vlcPluginPathEnv?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isDirectory }
        ?: File(libDir, "plugins").takeIf { it.isDirectory }
        ?: File(libDir, "vlc/plugins").takeIf { it.isDirectory }
        ?: systemPluginDirs.firstOrNull { it.isDirectory }

    return LinuxVlcDiscovery(libDir = libDir, pluginsDir = pluginsDir)
}

/**
 * Resolves a usable libvlc root directory for the current process.
 *
 * Priority:
 * 1. Bundled VLC shipped inside the app resources (`resources/vlc/<os>/`).
 * 2. `PAPERPLAY_VLC` environment variable (manual override / CI).
 * 3. Well-known system install locations (Windows Program Files, macOS /Applications,
 *    Linux `/usr/lib`, `/usr/lib64`, `/usr/lib/<multiarch>`, `/usr/local/lib`, `/snap/vlc/current/usr/lib`).
 *
 * Returns `null` if no libvlc binary can be found anywhere.
 */
object VlcLoader {

    private val os = System.getProperty("os.name", "").lowercase()
    private val isWindows = os.startsWith("windows")
    private val isMac = os.startsWith("mac")
    private val isLinux = os.startsWith("linux")

    /** The main library filename expected in the VLC root directory. */
    private val libName = when {
        isWindows -> "libvlc.dll"
        isMac     -> "libvlc.dylib"
        else      -> "libvlc.so"
    }

    /** Sub-folder name inside `resources/vlc/` for the current platform. */
    private val osDirName = when {
        isWindows -> "windows"
        isMac     -> "macos"
        else      -> "linux"
    }

    /**
     * Locates VLC, sets `jna.library.path` and the VLC plugin path argument,
     * then returns the `--plugin-path=…` argument to pass to [MediaPlayerFactory],
     * or an empty list if no plugin directory is needed or found.
     *
     * Must be called once before the first [MediaPlayerFactory] is created.
     */
    /**
     * A libvlc factory with [args]. On Linux vlcj's own search is not run: it walks every folder below /usr/lib, /usr/local/lib, the
     * PATH and the working folder with no limit (1.3 s here for 33k files, 3.5 s with 96k more; on the GitHub Linux machine it was
     * still walking after 8 minutes, 5 Dec). [init] already looked where libvlc is installed and put it on the JNA path, and JNA also
     * tries the system's library paths, so a missing VLC now fails at once instead.
     */
    fun factory(args: Array<String>): uk.co.caprica.vlcj.factory.MediaPlayerFactory =
        if (isLinux) uk.co.caprica.vlcj.factory.MediaPlayerFactory(null as uk.co.caprica.vlcj.factory.discovery.NativeDiscovery?, *args)
        else uk.co.caprica.vlcj.factory.MediaPlayerFactory(*args)

    fun init(): List<String> {
        if (isLinux) return initLinux()

        val dir = findVlcDir() ?: return emptyList()
        prependJnaLibraryPath(dir.path)
        var plugins = File(dir, "plugins")
        if (!plugins.isDirectory) return emptyList()
        plugins = writablePlugins(plugins)
        System.setProperty("VLC_PLUGIN_PATH", plugins.absolutePath)
        return listOf("--plugin-path=${plugins.absolutePath}")
    }

    private fun initLinux(): List<String> {
        val found = discoverLinuxVlc(
            bundledDirs = bundledCandidates(),
            paperplayVlcEnv = System.getenv("PAPERPLAY_VLC"),
            vlcPluginPathEnv = System.getenv("VLC_PLUGIN_PATH"),
        ) ?: return emptyList()

        prependJnaLibraryPath(found.libDir.path)
        val plugins = found.pluginsDir ?: return emptyList()
        System.setProperty("VLC_PLUGIN_PATH", plugins.absolutePath)
        return listOf("--plugin-path=${plugins.absolutePath}")
    }

    private fun prependJnaLibraryPath(dirPath: String) {
        val current = System.getProperty("jna.library.path")
        System.setProperty(
            "jna.library.path",
            if (current.isNullOrBlank()) dirPath else "$dirPath${File.pathSeparator}$current",
        )
    }

    /**
     * libvlc keeps its plugin cache (plugins.dat) inside the plugin folder. A build-time cache needs no writing; without
     * one, a read-only folder (Program Files) would rescan every plugin at each start, so a copy in the app data folder
     * is used instead.
     */
    private fun writablePlugins(plugins: File): File {
        if (File(plugins, "plugins.dat").exists() || plugins.canWrite()) return plugins
        return runCatching {
            val copy = if (isLinux) {
                io.max.paperplay.platform.linux.LinuxPaths.resolve().vlcPluginsDir
            } else {
                val base = System.getenv("APPDATA") ?: System.getProperty("user.home")
                File(base, "PaperPlay/vlc-plugins")
            }
            if (!File(copy, "plugins.dat").exists()) plugins.copyRecursively(copy, overwrite = true)
            if (copy.canWrite()) copy else plugins
        }.getOrDefault(plugins)
    }

    // ----- discovery --------------------------------------------------------

    private fun bundledCandidates(): List<File> {
        val resourcesDir = System.getProperty("compose.application.resources.dir")?.let { File(it) }
        return buildList {
            if (resourcesDir != null) {
                add(File(resourcesDir, "vlc/$osDirName"))
                add(File(resourcesDir, osDirName))
                add(resourcesDir)
            }
            add(File("desktopApp/src/jvmMain/resources/vlc/$osDirName"))
            add(File("../desktopApp/src/jvmMain/resources/vlc/$osDirName"))
        }
    }

    private fun findVlcDir(): File? =
        findBundled() ?: findEnvOverride() ?: findSystem()

    private fun findBundled(): File? =
        bundledCandidates().firstOrNull { File(it, libName).exists() }

    private fun findEnvOverride(): File? =
        System.getenv("PAPERPLAY_VLC")?.let { File(it) }?.takeIf { File(it, libName).exists() }

    private fun findSystem(): File? {
        val systemCandidates = when {
            isWindows -> listOf(
                "C:/Program Files/VideoLAN/VLC",
                "C:/Program Files (x86)/VideoLAN/VLC",
                System.getenv("ProgramFiles")?.let { "$it/VideoLAN/VLC" },
                System.getenv("ProgramFiles(x86)")?.let { "$it/VideoLAN/VLC" },
            )
            isMac -> listOf(
                "/Applications/VLC.app/Contents/MacOS",
                "/Applications/VLC.app/Contents/MacOS/lib",
            )
            else -> LinuxLibraryPaths.vlcSystemLibDirs
        }
        return systemCandidates
            .filterNotNull()
            .map(::File)
            .firstOrNull { File(it, libName).exists() }
    }
}
