package io.max.paperplay.platform.linux

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LinuxPathsTest {
    @Test
    fun defaultsResolveUnderEnvHomeIgnoringUserHomeProperty() {
        val tempHome = Files.createTempDirectory("paperplay-home").toFile()
        try {
            val resolved = LinuxPaths.resolve(
                env = mapOf("HOME" to tempHome.absolutePath),
                userHomeProp = "/should/not/be/used",
                uid = 1234L,
            )
            assertEquals(tempHome, resolved.homeDir)
            assertEquals(File(tempHome, ".config/PaperPlay"), resolved.configDir)
            assertEquals(File(tempHome, ".local/share/PaperPlay"), resolved.dataDir)
            assertEquals(File(tempHome, ".cache/PaperPlay"), resolved.cacheDir)
            assertEquals(File(tempHome, ".local/state/PaperPlay"), resolved.stateDir)
            assertEquals(File("/tmp/paperplay-1234"), resolved.runtimeDir)
            assertEquals(File(tempHome, ".cache/PaperPlay/thumbs"), resolved.thumbsDir)
            assertEquals(File(tempHome, ".cache/PaperPlay/vlc-plugins"), resolved.vlcPluginsDir)
            assertEquals(File(tempHome, ".cache/PaperPlay/preview"), resolved.previewDir)
            assertEquals(File(tempHome, ".local/share/PaperPlay/secrets"), resolved.secretsDir)
            assertEquals(File(tempHome, "PaperPlay"), resolved.legacyDataDir)
            assertEquals(File(tempHome, ".paperplay/thumbs"), resolved.legacyThumbsDir)
        } finally {
            tempHome.deleteRecursively()
        }
    }

    @Test
    fun honoursExplicitXdgVariablesAndIgnoresRelativeOnes() {
        val tempRoot = Files.createTempDirectory("paperplay-xdg").toFile()
        try {
            val cfg = File(tempRoot, "cfg").absolutePath
            val data = File(tempRoot, "data").absolutePath
            val cache = File(tempRoot, "cache").absolutePath
            val state = File(tempRoot, "state").absolutePath
            val runtime = File(tempRoot, "run").absolutePath

            val resolved = LinuxPaths.resolve(
                env = mapOf(
                    "HOME" to File(tempRoot, "home").absolutePath,
                    "XDG_CONFIG_HOME" to cfg,
                    "XDG_DATA_HOME" to data,
                    "XDG_CACHE_HOME" to cache,
                    "XDG_STATE_HOME" to state,
                    "XDG_RUNTIME_DIR" to runtime,
                ),
                userHomeProp = "/ignored",
                uid = 1000L,
            )
            assertEquals(File(cfg, "PaperPlay"), resolved.configDir)
            assertEquals(File(data, "PaperPlay"), resolved.dataDir)
            assertEquals(File(cache, "PaperPlay"), resolved.cacheDir)
            assertEquals(File(state, "PaperPlay"), resolved.stateDir)
            assertEquals(File(runtime, "paperplay"), resolved.runtimeDir)

            // Relative XDG paths must be ignored per XDG Base Directory Spec.
            val home = File(tempRoot, "home")
            val withRelative = LinuxPaths.resolve(
                env = mapOf(
                    "HOME" to home.absolutePath,
                    "XDG_CONFIG_HOME" to "relative/cfg",
                    "XDG_DATA_HOME" to "relative/data",
                    "XDG_CACHE_HOME" to "",
                    "XDG_STATE_HOME" to "  ",
                    "XDG_RUNTIME_DIR" to "relative/run",
                ),
                userHomeProp = "/ignored",
                uid = 4321L,
            )
            assertEquals(File(home, ".config/PaperPlay"), withRelative.configDir)
            assertEquals(File(home, ".local/share/PaperPlay"), withRelative.dataDir)
            assertEquals(File(home, ".cache/PaperPlay"), withRelative.cacheDir)
            assertEquals(File(home, ".local/state/PaperPlay"), withRelative.stateDir)
            assertEquals(File("/tmp/paperplay-4321"), withRelative.runtimeDir)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun tmpRuntimeFallbackDirectoryGets0700Permissions() {
        val uid = LinuxPaths.currentUid()
        val tempHome = Files.createTempDirectory("paperplay-rt").toFile()
        val paths = LinuxPaths.resolve(
            env = mapOf("HOME" to tempHome.absolutePath),
            uid = uid,
        )
        try {
            PosixPermissions.ensurePrivateDir(paths.runtimeDir)
            assertTrue(paths.runtimeDir.isDirectory)
            assertEquals("rwx------", PosixPermissions.modeString(paths.runtimeDir))
        } finally {
            tempHome.deleteRecursively()
        }
    }
}
