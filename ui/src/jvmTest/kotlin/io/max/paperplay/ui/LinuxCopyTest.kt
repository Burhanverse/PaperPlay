package io.max.paperplay.ui

import io.max.paperplay.platform.linux.LinuxPaths
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinuxCopyTest {
    @Test
    fun linuxUiCopyContainsNoWindowsStrings() {
        assumeTrue("Linux copy test runs on Linux", LinuxPaths.isLinux())
        assertFalse(defaultOutputLabel().contains("Windows", ignoreCase = true))
        assertFalse(mpvEngineSubtitle().contains("next to the app", ignoreCase = true))
        assertFalse(supportsTaskbarButtons())
        assertTrue(isLinuxDesktopPlatform())
    }
}
