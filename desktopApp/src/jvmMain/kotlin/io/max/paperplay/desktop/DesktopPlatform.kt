package io.max.paperplay.desktop

import app.cash.sqldelight.db.SqlDriver
import io.max.paperplay.core.app.BackedSecrets
import io.max.paperplay.core.app.BackedSettings
import io.max.paperplay.core.app.Platform
import io.max.paperplay.core.app.SecretStore
import io.max.paperplay.core.app.Settings
import io.max.paperplay.core.backup.LinuxDesktopSecretStore
import io.max.paperplay.core.backup.desktopSecretStore
import io.max.paperplay.core.db.openLibraryDriver
import io.max.paperplay.core.telegram.TdJsonNative
import io.max.paperplay.core.telegram.TdNative
import io.max.paperplay.platform.linux.LinuxPaths
import io.max.paperplay.platform.linux.PosixPermissions
import io.max.paperplay.player.PlayerEngine
import io.max.paperplay.player.createPlayerEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.io.File
import java.util.concurrent.Executors

/** Resolved desktop directories: single folder on Windows/macOS, XDG Base Directories on Linux. */
data class DesktopDirs(
    val dataDir: File,
    val configDir: File,
    val cacheDir: File,
    val stateDir: File,
    val runtimeDir: File,
) {
    companion object {
        fun resolve(
            osName: String = System.getProperty("os.name").orEmpty(),
            env: Map<String, String> = System.getenv(),
            userHomeProp: String = System.getProperty("user.home").orEmpty(),
        ): DesktopDirs {
            if (LinuxPaths.isLinux(osName)) {
                val xdg = LinuxPaths.resolve(env = env, userHomeProp = userHomeProp)
                return DesktopDirs(
                    dataDir = xdg.dataDir,
                    configDir = xdg.configDir,
                    cacheDir = xdg.cacheDir,
                    stateDir = xdg.stateDir,
                    runtimeDir = xdg.runtimeDir,
                )
            }
            val single = File(env["APPDATA"] ?: userHomeProp, "PaperPlay")
            return DesktopDirs(
                dataDir = single,
                configDir = single,
                cacheDir = single,
                stateDir = single,
                runtimeDir = single,
            )
        }
    }
}

/** Library, TDLib state and secrets under [dir] (%APPDATA%\PaperPlay on Windows, XDG on Linux). */
class DesktopPlatform(
    dir: File,
    cacheDirFile: File = dir,
    stateDirFile: File = dir,
    configDirFile: File = dir,
    secretStoreOverride: io.max.paperplay.core.backup.SecretStore? = null,
) : Platform {
    private val store = secretStoreOverride ?: desktopSecretStore(File(dir, "secrets"))

    override val dataDir: String = dir.path.replace(File.separatorChar, '/')
    override val cacheDir: String = cacheDirFile.path.replace(File.separatorChar, '/')
    override val stateDir: String = stateDirFile.path.replace(File.separatorChar, '/')
    override val configDir: String = configDirFile.path.replace(File.separatorChar, '/')
    override val secretStoreNotice: String? get() = (store as? LinuxDesktopSecretStore)?.notice
    override val canPickSongFolder: Boolean get() = true
    override val secrets: SecretStore = BackedSecrets(store)
    override val settings: Settings = BackedSettings(store)
    override val native: TdNative = TdJsonNative
    override val receiveDispatcher: CoroutineDispatcher =
        Executors.newSingleThreadExecutor { Thread(it, "td-receive").apply { isDaemon = true } }.asCoroutineDispatcher()

    override fun openDriver(path: String): SqlDriver = openLibraryDriver(path)
    override fun createPlayer(): PlayerEngine {
        io.max.paperplay.player.PcEngine.useMpv = settings.get("pc_engine") != "vlc"
        return createPlayerEngine()
    }
    override val deviceModel: String get() = System.getProperty("os.name") ?: "Desktop"
    // The computer's own name ("MAX-PC"), which is what the owner recognises; the system name only when it cannot be read.
    override val deviceName: String get() = System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() }
        ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()?.takeIf { it.isNotBlank() } ?: deviceModel
    override fun deleteAllData() {
        // The lock and the port of the running app stay: a second start finds the window through them.
        if (LinuxPaths.isLinux()) {
            (store as? LinuxDesktopSecretStore)?.clearAll()
            listOf(dataDir, cacheDir, stateDir, configDir).distinct().forEach { root ->
                File(root).listFiles()?.filter { it.name != "app.lock" && it.name != "app.port" }?.forEach { it.deleteRecursively() }
            }
            PosixPermissions.ensurePrivateDir(File(dataDir))
        } else {
            File(dataDir).listFiles()?.filter { it.name != "app.lock" && it.name != "app.port" }?.forEach { it.deleteRecursively() }
        }
    }

    override val appVersion: String get() = System.getProperty("paperplay.version") ?: "dev"
    private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
    override val updatePlatform = if (windows) io.max.paperplay.core.update.UpdatePlatform.Windows else io.max.paperplay.core.update.UpdatePlatform.Linux
    // Linux has no installer to run: the About page opens the release page instead.
    override val updateInstaller: io.max.paperplay.core.update.UpdateInstaller? = if (windows) DesktopUpdateInstaller() else null
}
