package io.max.paperplay.platform.linux

import org.junit.Assume
import kotlin.test.Test
import kotlin.test.assertEquals

class LinuxLocaleTest {
    private val isLinux = System.getProperty("os.name", "").lowercase().startsWith("linux")

    @Test
    fun ensureNumericLocaleCSucceedsAfterNonCLocale() {
        Assume.assumeTrue("Linux-only test", isLinux)
        val envLoaded = LinuxLocale.setNumericLocale("")
        println("LinuxLocaleTest: setlocale(LC_NUMERIC, \"\") -> $envLoaded")
        val after = LinuxLocale.ensureNumericLocaleC { got ->
            throw AssertionError("Expected LC_NUMERIC='C', got '$got'")
        }
        assertEquals("C", after)
        assertEquals("C", LinuxLocale.currentNumericLocale())
    }

    @Test
    fun ensureNumericLocaleCRecoversFromExplicitUtf8Locale() {
        Assume.assumeTrue("Linux-only test", isLinux)
        for (candidate in listOf("en_IN.utf8", "en_US.utf8", "en_IN", "en_US.UTF-8")) {
            LinuxLocale.setNumericLocale(candidate)
        }
        val actual = LinuxLocale.ensureNumericLocaleC()
        assertEquals("C", actual)
        assertEquals("C", LinuxLocale.currentNumericLocale())
    }
}
