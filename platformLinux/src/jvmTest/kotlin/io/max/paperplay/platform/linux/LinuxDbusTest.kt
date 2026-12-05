package io.max.paperplay.platform.linux

import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinuxDbusTest {
    @Test
    fun missingOrInvalidBusAddressFailsCleanlyWithoutHanging() {
        LinuxDbus(busAddressOverride = "unix:path=/nonexistent/paperplay-no-bus", callTimeoutMs = 1_000L).use { dbus ->
            assertFalse(dbus.isAvailable())
            assertFalse(dbus.hasOrCanActivateName("org.freedesktop.secrets"))
            assertFailsWith<LinuxDbusException.Unavailable> {
                dbus.withConnection { _ -> "unreachable" }
            }
        }
    }

    @Test
    fun connectsToLiveSessionBusWhenPresent() {
        val addr = System.getenv("DBUS_SESSION_BUS_ADDRESS")
        assumeTrue("DBUS_SESSION_BUS_ADDRESS not set", !addr.isNullOrBlank())

        LinuxDbus(callTimeoutMs = 3_000L).use { dbus ->
            assumeTrue("Session bus unreachable in this environment", dbus.isAvailable())
            assertTrue(dbus.hasOrCanActivateName("org.freedesktop.DBus"))
        }
    }
}
