package io.max.paperplay.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopPathsTest {
    @Test
    fun windowsPathsStayUnderAppDataPaperPlay() {
        val dirs = DesktopDirs.resolve(
            osName = "Windows 11",
            env = mapOf("APPDATA" to "C:/Users/Max/AppData/Roaming"),
            userHomeProp = "C:/Users/Max",
        )
        val expected = File("C:/Users/Max/AppData/Roaming", "PaperPlay")
        assertEquals(expected, dirs.dataDir)
        assertEquals(expected, dirs.configDir)
        assertEquals(expected, dirs.cacheDir)
        assertEquals(expected, dirs.stateDir)
        assertEquals(expected, dirs.runtimeDir)
    }

    @Test
    fun linuxPathsUseXdgDirectories() {
        val dirs = DesktopDirs.resolve(
            osName = "Linux",
            env = mapOf(
                "HOME" to "/tmp/pp-home",
                "XDG_CONFIG_HOME" to "/tmp/pp-cfg",
                "XDG_DATA_HOME" to "/tmp/pp-data",
                "XDG_CACHE_HOME" to "/tmp/pp-cache",
                "XDG_STATE_HOME" to "/tmp/pp-state",
                "XDG_RUNTIME_DIR" to "/tmp/pp-run",
            ),
            userHomeProp = "/ignored",
        )
        assertEquals(File("/tmp/pp-data/PaperPlay"), dirs.dataDir)
        assertEquals(File("/tmp/pp-cfg/PaperPlay"), dirs.configDir)
        assertEquals(File("/tmp/pp-cache/PaperPlay"), dirs.cacheDir)
        assertEquals(File("/tmp/pp-state/PaperPlay"), dirs.stateDir)
        assertEquals(File("/tmp/pp-run/paperplay"), dirs.runtimeDir)
    }
}
