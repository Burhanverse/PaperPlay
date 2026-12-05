package io.max.paperplay.player

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VlcLoaderTest {
    @Test
    fun buildVlcArgsIncludesMmdeviceOnlyOnWindows() {
        val winArgs = buildVlcArgs(isWindows = true, loaderArgs = listOf("--plugin-path=/w"), extraArgs = arrayOf("--aout=dummy"))
        assertTrue("--aout=mmdevice" in winArgs)
        assertTrue("--no-video" in winArgs)
        assertTrue("--audio-resampler=soxr" in winArgs)
        assertEquals("--aout=dummy", winArgs.last())

        val linuxArgs = buildVlcArgs(isWindows = false, loaderArgs = listOf("--plugin-path=/usr/lib/vlc/plugins"), extraArgs = emptyArray())
        assertFalse("--aout=mmdevice" in linuxArgs)
        assertTrue("--no-video" in linuxArgs)
        assertTrue("--audio-resampler=soxr" in linuxArgs)
        assertTrue("--plugin-path=/usr/lib/vlc/plugins" in linuxArgs)
    }

    @Test
    fun discoversArchDebianFedoraAndHonoursVlcPluginPath() {
        val root = Files.createTempDirectory("vlcloader-test").toFile()
        try {
            // 1. Missing everywhere -> null
            assertNull(
                discoverLinuxVlc(
                    bundledDirs = emptyList(),
                    paperplayVlcEnv = null,
                    vlcPluginPathEnv = null,
                    systemLibDirs = listOf(File(root, "none")),
                    systemPluginDirs = listOf(File(root, "none-plugins")),
                ),
            )

            // 2. Arch layout: /usr/lib/libvlc.so.5 + /usr/lib/vlc/plugins
            val archLib = File(root, "arch/usr/lib").apply { mkdirs() }
            val archPlugins = File(archLib, "vlc/plugins").apply { mkdirs() }
            File(archLib, "libvlc.so.5").writeText("5")
            val arch = discoverLinuxVlc(
                bundledDirs = emptyList(),
                paperplayVlcEnv = null,
                vlcPluginPathEnv = null,
                systemLibDirs = listOf(archLib),
                systemPluginDirs = listOf(archPlugins),
            )
            assertNotNull(arch)
            assertEquals(archLib, arch.libDir)
            assertEquals(archPlugins, arch.pluginsDir)

            // 3. Debian/Ubuntu layout: ONLY libvlc.so.5 (no libvlc.so) + /usr/lib/x86_64-linux-gnu/vlc/plugins
            val debLib = File(root, "deb/usr/lib/x86_64-linux-gnu").apply { mkdirs() }
            val debPlugins = File(debLib, "vlc/plugins").apply { mkdirs() }
            File(debLib, "libvlc.so.5").writeText("5")
            val deb = discoverLinuxVlc(
                bundledDirs = emptyList(),
                paperplayVlcEnv = null,
                vlcPluginPathEnv = null,
                systemLibDirs = listOf(debLib),
                systemPluginDirs = listOf(debPlugins),
            )
            assertNotNull(deb)
            assertEquals(debLib, deb.libDir)
            assertEquals(debPlugins, deb.pluginsDir)

            // 4. Fedora layout: /usr/lib64/libvlc.so.5 + /usr/lib64/vlc/plugins
            val fedLib = File(root, "fed/usr/lib64").apply { mkdirs() }
            val fedPlugins = File(fedLib, "vlc/plugins").apply { mkdirs() }
            File(fedLib, "libvlc.so.5").writeText("5")
            val fed = discoverLinuxVlc(
                bundledDirs = emptyList(),
                paperplayVlcEnv = null,
                vlcPluginPathEnv = null,
                systemLibDirs = listOf(fedLib),
                systemPluginDirs = listOf(fedPlugins),
            )
            assertNotNull(fed)
            assertEquals(fedLib, fed.libDir)
            assertEquals(fedPlugins, fed.pluginsDir)

            // 5. VLC_PLUGIN_PATH override wins over <libDir>/vlc/plugins
            val customPlugins = File(root, "custom-plugins").apply { mkdirs() }
            val overridden = discoverLinuxVlc(
                bundledDirs = emptyList(),
                paperplayVlcEnv = null,
                vlcPluginPathEnv = customPlugins.absolutePath,
                systemLibDirs = listOf(debLib),
                systemPluginDirs = listOf(debPlugins),
            )
            assertNotNull(overridden)
            assertEquals(customPlugins, overridden.pluginsDir)
        } finally {
            root.deleteRecursively()
        }
    }
}
