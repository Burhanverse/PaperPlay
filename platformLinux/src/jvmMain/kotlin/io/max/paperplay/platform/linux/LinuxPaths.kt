package io.max.paperplay.platform.linux

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * XDG Base Directory layout for PaperPlay on Linux.
 *
 * Always resolves `HOME` from the process environment first because OpenJDK on Linux
 * derives `user.home` from `/etc/passwd` and ignores `$HOME`.
 */
data class LinuxPaths(
    val homeDir: File,
    val configDir: File,
    val dataDir: File,
    val cacheDir: File,
    val stateDir: File,
    val runtimeDir: File,
) {
    val thumbsDir: File get() = File(cacheDir, "thumbs")
    val vlcPluginsDir: File get() = File(cacheDir, "vlc-plugins")
    val previewDir: File get() = File(cacheDir, "preview")

    val secretsDir: File get() = File(dataDir, "secrets")
    val profileDir: File get() = File(dataDir, "profile")
    val coversDir: File get() = File(dataDir, "covers")
    val libraryDbFile: File get() = File(dataDir, "library.sqlite")
    val onboardedMarker: File get() = File(configDir, "onboarded")

    val legacyDataDir: File get() = File(homeDir, "PaperPlay")
    val legacyThumbsDir: File get() = File(homeDir, ".paperplay/thumbs")

    companion object {
        private const val APP_DIR_NAME = "PaperPlay"
        private const val RUNTIME_DIR_NAME = "paperplay"

        /** Resolves the current process's XDG paths from environment variables. */
        val current: LinuxPaths
            get() = resolve()

        fun isLinux(osName: String = System.getProperty("os.name").orEmpty()): Boolean =
            osName.contains("linux", ignoreCase = true)

        /**
         * Resolves XDG directories using [env] (default [System.getenv]), [userHomeProp] as a
         * fallback when `HOME` is unset, and [uid] for the `/tmp/paperplay-<uid>` runtime fallback.
         */
        fun resolve(
            env: Map<String, String> = System.getenv(),
            userHomeProp: String = System.getProperty("user.home").orEmpty(),
            uid: Long = currentUid(),
        ): LinuxPaths {
            val homePath = env["HOME"]?.takeIf { it.isNotBlank() }
                ?: userHomeProp.takeIf { it.isNotBlank() }
                ?: "/tmp"
            val homeDir = File(homePath)

            val configBase = xdgDir(env["XDG_CONFIG_HOME"]) ?: File(homeDir, ".config")
            val dataBase = xdgDir(env["XDG_DATA_HOME"]) ?: File(homeDir, ".local/share")
            val cacheBase = xdgDir(env["XDG_CACHE_HOME"]) ?: File(homeDir, ".cache")
            val stateBase = xdgDir(env["XDG_STATE_HOME"]) ?: File(homeDir, ".local/state")

            val configDir = File(configBase, APP_DIR_NAME)
            val dataDir = File(dataBase, APP_DIR_NAME)
            val cacheDir = File(cacheBase, APP_DIR_NAME)
            val stateDir = File(stateBase, APP_DIR_NAME)

            val runtimeBase = xdgDir(env["XDG_RUNTIME_DIR"])
            val runtimeDir = if (runtimeBase != null) {
                File(runtimeBase, RUNTIME_DIR_NAME)
            } else {
                resolveTmpRuntimeDir(uid = uid, fallbackStateDir = stateDir)
            }

            return LinuxPaths(
                homeDir = homeDir,
                configDir = configDir,
                dataDir = dataDir,
                cacheDir = cacheDir,
                stateDir = stateDir,
                runtimeDir = runtimeDir,
            )
        }

        private fun xdgDir(raw: String?): File? {
            val trimmed = raw?.trim().orEmpty()
            // Per the XDG Base Directory Specification, relative paths MUST be ignored.
            if (trimmed.isEmpty() || !trimmed.startsWith('/')) return null
            return File(trimmed)
        }

        private fun resolveTmpRuntimeDir(uid: Long, fallbackStateDir: File): File {
            val candidate = File("/tmp/paperplay-$uid")
            val path = candidate.toPath()
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(path) || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    return File(fallbackStateDir, "runtime")
                }
                val ownerUid = runCatching {
                    Files.getAttribute(path, "unix:uid", LinkOption.NOFOLLOW_LINKS) as? Number
                }.getOrNull()?.toLong()
                if (ownerUid != null && ownerUid != uid) {
                    return File(fallbackStateDir, "runtime")
                }
            }
            return candidate
        }

        fun currentUid(): Long {
            runCatching {
                val status = File("/proc/self/status")
                if (status.isFile) {
                    val line = status.useLines { lines -> lines.firstOrNull { it.startsWith("Uid:") } }
                    val realUid = line?.removePrefix("Uid:")?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toLongOrNull()
                    if (realUid != null) return realUid
                }
            }
            return runCatching {
                (Files.getAttribute(File("/proc/self").toPath(), "unix:uid") as? Number)?.toLong()
            }.getOrNull() ?: 0L
        }
    }
}
