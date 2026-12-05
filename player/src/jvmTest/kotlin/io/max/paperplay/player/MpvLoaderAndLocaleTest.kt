package io.max.paperplay.player

import io.max.paperplay.platform.linux.LinuxLocale
import org.junit.Assume
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MpvLoaderAndLocaleTest {
    private val isLinux = System.getProperty("os.name", "").lowercase().startsWith("linux")

    private fun tempDir(): File = Files.createTempDirectory("mpvloader-test").toFile()

    @Test
    fun findsLinuxMpvInPriorityOrderAndAcceptsOnlySo2() {
        val root = tempDir()
        try {
            val envDir = File(root, "env").apply { mkdirs() }
            val resDir = File(root, "res").apply { mkdirs() }
            val resLinux = File(resDir, "mpv/linux").apply { mkdirs() }
            val sysUsrLib = File(root, "usr/lib").apply { mkdirs() }
            val sysUsrLib64 = File(root, "usr/lib64").apply { mkdirs() }
            val sysMultiarch = File(root, "usr/lib/x86_64-linux-gnu").apply { mkdirs() }
            val sysLocal = File(root, "usr/local/lib").apply { mkdirs() }

            // Nothing present -> null
            assertNull(findLinuxMpvFile(null, resDir, devDirs = emptyList(), systemDirs = listOf(sysUsrLib, sysUsrLib64, sysMultiarch, sysLocal)))

            // Unversioned libmpv.so or libmpv.so.1 must NOT be accepted
            File(sysUsrLib, "libmpv.so").writeText("so")
            File(sysUsrLib, "libmpv.so.1").writeText("so1")
            assertNull(findLinuxMpvFile(null, resDir, devDirs = emptyList(), systemDirs = listOf(sysUsrLib)))

            // Multiarch /usr/lib/x86_64-linux-gnu/libmpv.so.2 found
            val multiSo2 = File(sysMultiarch, "libmpv.so.2").apply { writeText("so2") }
            assertEquals(
                multiSo2.absolutePath,
                findLinuxMpvFile(null, resDir, devDirs = emptyList(), systemDirs = listOf(sysUsrLib, sysUsrLib64, sysMultiarch, sysLocal))?.absolutePath,
            )

            // resources/mpv/linux wins over system dirs
            val resSo2 = File(resLinux, "libmpv.so.2").apply { writeText("res") }
            assertEquals(
                resSo2.absolutePath,
                findLinuxMpvFile(null, resDir, devDirs = emptyList(), systemDirs = listOf(sysUsrLib, sysMultiarch))?.absolutePath,
            )

            // PAPERPLAY_MPV dir wins over resources/mpv/linux
            val envSo2 = File(envDir, "libmpv.so.2").apply { writeText("env") }
            assertEquals(
                envSo2.absolutePath,
                findLinuxMpvFile(envDir.absolutePath, resDir, devDirs = emptyList(), systemDirs = listOf(sysUsrLib))?.absolutePath,
            )

            // PAPERPLAY_MPV pointing directly to libmpv.so.1 is rejected; pointing to libmpv.so.2 is accepted
            val badEnvFile = File(root, "libmpv.so.1").apply { writeText("bad") }
            assertEquals(
                resSo2.absolutePath,
                findLinuxMpvFile(badEnvFile.absolutePath, resDir, devDirs = emptyList(), systemDirs = emptyList())?.absolutePath,
            )
            assertEquals(
                envSo2.absolutePath,
                findLinuxMpvFile(envSo2.absolutePath, resDir, devDirs = emptyList(), systemDirs = emptyList())?.absolutePath,
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun mpvApiVersionFormattingAndV2Check() {
        assertEquals("2.6", formatMpvApiVersion((2L shl 16) or 6L))
        assertTrue(isMpvApiV2((2L shl 16) or 6L))
        assertTrue(!isMpvApiV2((1L shl 16) or 109L))
    }

    @Test
    fun createsMpvEngineEvenWhenEnvironmentHasNonCLocale() {
        Assume.assumeTrue("Linux-only test", isLinux)
        val lib = MpvLoader.lib
        Assume.assumeNotNull("libmpv.so.2 not installed", lib)

        // Force C runtime LC_NUMERIC from environment / non-C UTF-8 locale before creating engine.
        val prev = LinuxLocale.setNumericLocale("")
        LinuxLocale.setNumericLocale("en_IN.utf8")
        println("MpvLoaderAndLocaleTest: before MpvPlayerEngine LC_NUMERIC=${LinuxLocale.currentNumericLocale()} (env=$prev)")

        val engine = MpvPlayerEngine(lib!!, mapOf("ao" to "null"))
        try {
            assertEquals("C", LinuxLocale.currentNumericLocale())
            assertNotNull(engine.state.value)
        } finally {
            engine.release()
        }
    }

    @Test
    fun awtToolkitDoesNotBreakMpvLocaleEnforcement() {
        Assume.assumeTrue("Linux-only test", isLinux)
        val lib = MpvLoader.lib
        Assume.assumeNotNull("libmpv.so.2 not installed", lib)

        LinuxLocale.ensureNumericLocaleC()
        assertEquals("C", LinuxLocale.currentNumericLocale())
        // Touch AWT Toolkit (if display is available) to observe whether AWT resets LC_NUMERIC away from "C".
        runCatching { java.awt.Toolkit.getDefaultToolkit() }
        val afterAwt = LinuxLocale.currentNumericLocale()
        println("MpvLoaderAndLocaleTest: after AWT Toolkit.getDefaultToolkit() LC_NUMERIC=$afterAwt")

        val engine = MpvPlayerEngine(lib!!, mapOf("ao" to "null"))
        try {
            assertEquals("C", LinuxLocale.currentNumericLocale())
        } finally {
            engine.release()
        }
    }
}
