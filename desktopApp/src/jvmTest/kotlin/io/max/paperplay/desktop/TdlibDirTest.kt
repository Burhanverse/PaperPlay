package io.max.paperplay.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TdlibDirTest {
    @Test
    fun findsTdlibInPriorityOrderForWindowsAndLinux() {
        val root = Files.createTempDirectory("tdlib-dir-test").toFile()
        try {
            val envDir = File(root, "env").apply { mkdirs() }
            val resDir = File(root, "res").apply { mkdirs() }
            val resNative = File(resDir, "native").apply { mkdirs() }
            val extraDir = File(root, "third_party/tdlib").apply { mkdirs() }

            // Nothing present -> null
            assertNull(findTdlibDir(envOverride = null, resourcesDir = resDir.path, isWindows = false, extraDirs = listOf(extraDir.path)))

            // Extra dir found
            File(extraDir, "libtdjson.so").writeText("so")
            assertEquals(
                extraDir.path,
                findTdlibDir(envOverride = null, resourcesDir = resDir.path, isWindows = false, extraDirs = listOf(extraDir.path)),
            )

            // resources/native wins over extraDirs
            File(resNative, "libtdjson.so").writeText("so")
            assertEquals(
                resNative.path,
                findTdlibDir(envOverride = null, resourcesDir = resDir.path, isWindows = false, extraDirs = listOf(extraDir.path)),
            )

            // PAPERPLAY_TDLIB wins over resources/native
            File(envDir, "libtdjson.so").writeText("so")
            assertEquals(
                envDir.path,
                findTdlibDir(envOverride = envDir.path, resourcesDir = resDir.path, isWindows = false, extraDirs = listOf(extraDir.path)),
            )

            // Windows checks tdjson.dll
            File(envDir, "tdjson.dll").writeText("dll")
            assertEquals(
                envDir.path,
                findTdlibDir(envOverride = envDir.path, resourcesDir = resDir.path, isWindows = true, extraDirs = listOf(extraDir.path)),
            )
        } finally {
            root.deleteRecursively()
        }
    }
}
