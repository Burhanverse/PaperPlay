package io.max.paperplay.core.backup

import io.max.paperplay.core.app.BackedSecrets
import io.max.paperplay.core.app.BackedSettings
import io.max.paperplay.core.app.Keys
import io.max.paperplay.platform.linux.LinuxPaths
import io.max.paperplay.platform.linux.PosixPermissions
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSecretStoreContractTest {
    @Test
    fun desktopSecretStoreWorksWithBackedSecretsAndSettingsIn0600Fallback() {
        val root = Files.createTempDirectory("paperplay-core-sec").toFile()
        try {
            val secDir = File(root, "secrets")
            val store = desktopSecretStore(secDir, useKeyring = false)
            val secrets = BackedSecrets(store)
            val settings = BackedSettings(store)

            secrets.put(Keys.BOT_TOKEN, "12345:token")
            secrets.put(Keys.TD_KEY, "db-key")
            settings.put(Keys.API_ID, "99999")
            settings.put(Keys.API_HASH, "abcdef")

            assertEquals("12345:token", secrets.get(Keys.BOT_TOKEN))
            assertEquals("db-key", secrets.get(Keys.TD_KEY))
            assertEquals("99999", settings.get(Keys.API_ID))
            assertEquals("abcdef", settings.get(Keys.API_HASH))

            if (LinuxPaths.isLinux()) {
                assertTrue(store is LinuxDesktopSecretStore)
                assertEquals("rwx------", PosixPermissions.modeString(secDir))
                assertEquals("rw-------", PosixPermissions.modeString(File(secDir, "${SecretKeys.BOT_TOKEN}.sec")))
                assertEquals("rw-------", PosixPermissions.modeString(File(secDir, "${Keys.TD_KEY}.sec")))
            }

            secrets.remove(Keys.BOT_TOKEN)
            assertNull(secrets.get(Keys.BOT_TOKEN))
        } finally {
            root.deleteRecursively()
        }
    }
}
