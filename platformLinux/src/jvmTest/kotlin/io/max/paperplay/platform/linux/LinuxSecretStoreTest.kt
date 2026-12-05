package io.max.paperplay.platform.linux

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeSecretServiceClient : SecretServiceClient {
    private val items = linkedMapOf<String, ByteArray>()
    private val listeners = mutableListOf<() -> Unit>()

    var available = true
    var locked = false
    var unlockSucceeds = false
    var throwTimeoutOnWrite = false
    var throwTimeoutOnRead = false
    var corruptReadBackKey: String? = null

    override fun isAvailable(): Boolean = available

    override fun get(key: String): ByteArray? {
        if (!available) throw SecretServiceUnavailableException("daemon gone")
        if (throwTimeoutOnRead) throw SecretServiceTimeoutException("read timeout")
        if (locked) {
            if (!unlockSucceeds) throw SecretServiceLockedException(dismissed = true, message = "dismissed")
            locked = false
        }
        val raw = items[key] ?: return null
        if (key == corruptReadBackKey) {
            return raw.copyOf().also { if (it.isNotEmpty()) it[0] = (it[0].toInt() xor 0xFF).toByte() }
        }
        return raw.copyOf()
    }

    override fun put(key: String, value: ByteArray) {
        if (!available) throw SecretServiceUnavailableException("daemon gone")
        if (throwTimeoutOnWrite) throw SecretServiceTimeoutException("write timeout")
        if (locked) {
            if (!unlockSucceeds) throw SecretServiceLockedException(dismissed = true, message = "dismissed")
            locked = false
        }
        items[key] = value.copyOf()
    }

    override fun remove(key: String) {
        if (!available) throw SecretServiceUnavailableException("daemon gone")
        items.remove(key)
    }

    override fun clearAll() {
        if (!available) throw SecretServiceUnavailableException("daemon gone")
        items.clear()
    }

    override fun addOwnerChangeListener(listener: () -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    fun fireOwnerChanged(nowAvailable: Boolean) {
        available = nowAvailable
        listeners.toList().forEach { it() }
    }

    fun rawStored(key: String): ByteArray? = items[key]

    override fun close() {}
}

class LinuxSecretStoreTest {
    @Test
    fun keyringCrudAndBinaryRoundTripWithNullNotice() {
        val dir = Files.createTempDirectory("paperplay-sec-kr").toFile()
        val fake = FakeSecretServiceClient()
        try {
            LinuxSecretStore(dir, clientFactory = { fake }).use { store ->
                val binary = byteArrayOf(0, 1, 2, -1, -128, 127, 42)
                store.put("td_key", binary)
                store.put("bot_token", "123:abc".encodeToByteArray())

                assertEquals(SecretBackendMode.KEYRING, store.mode)
                assertNull(store.notice)
                assertContentEquals(binary, store.get("td_key"))
                assertContentEquals("123:abc".encodeToByteArray(), store.get("bot_token"))
                assertFalse(File(dir, "td_key.sec").exists())

                store.remove("bot_token")
                assertNull(store.get("bot_token"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun migratesPlaintextFilesOnlyAfterReadBackCheckAndLeavesOtherFilesAlone() {
        val dir = Files.createTempDirectory("paperplay-sec-mig").toFile()
        val fake = FakeSecretServiceClient()
        try {
            PosixPermissions.ensurePrivateDir(dir)
            PosixPermissions.writePrivateFile(File(dir, "bot_token.sec"), "tok".encodeToByteArray())
            PosixPermissions.writePrivateFile(File(dir, "td_key.sec"), byteArrayOf(10, 20, 30))
            File(dir, "readme.txt").writeText("keep-me")

            LinuxSecretStore(dir, clientFactory = { fake }).use { store ->
                assertEquals(SecretBackendMode.KEYRING, store.mode)
                assertNull(store.notice)
                assertContentEquals("tok".encodeToByteArray(), store.get("bot_token"))
                assertContentEquals(byteArrayOf(10, 20, 30), store.get("td_key"))
                assertFalse(File(dir, "bot_token.sec").exists())
                assertFalse(File(dir, "td_key.sec").exists())
                assertTrue(File(dir, "readme.txt").isFile)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun failedReadBackDuringMigrationKeepsPlaintextFileUntouched() {
        val dir = Files.createTempDirectory("paperplay-sec-badread").toFile()
        val fake = FakeSecretServiceClient().apply { corruptReadBackKey = "td_key" }
        try {
            PosixPermissions.ensurePrivateDir(dir)
            PosixPermissions.writePrivateFile(File(dir, "td_key.sec"), byteArrayOf(5, 6, 7))

            LinuxSecretStore(dir, clientFactory = { fake }).use { store ->
                // Read-back verification failed so td_key.sec must NOT be deleted.
                assertTrue(File(dir, "td_key.sec").isFile)
                assertContentEquals(byteArrayOf(5, 6, 7), File(dir, "td_key.sec").readBytes())
                // Clear corruption and retry
                fake.corruptReadBackKey = null
                assertTrue(store.retryUnlock())
                assertFalse(File(dir, "td_key.sec").exists())
                assertContentEquals(byteArrayOf(5, 6, 7), store.get("td_key"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lockedKeyringHandlesDismissalAndUnlockWithoutCrashing() {
        val dir = Files.createTempDirectory("paperplay-sec-locked").toFile()
        val fake = FakeSecretServiceClient().apply {
            locked = true
            unlockSucceeds = false
        }
        try {
            PosixPermissions.ensurePrivateDir(dir)
            PosixPermissions.writePrivateFile(File(dir, "bot_token.sec"), "saved-tok".encodeToByteArray())

            LinuxSecretStore(dir, clientFactory = { fake }).use { store ->
                // Initialization stays alive when prompt is dismissed; legacy file remains readable & intact.
                assertEquals(SecretBackendMode.KEYRING_LOCKED, store.mode)
                assertEquals(LinuxSecretStore.LOCKED_NOTICE, store.notice)
                assertTrue(File(dir, "bot_token.sec").isFile)
                assertContentEquals("saved-tok".encodeToByteArray(), store.get("bot_token"))

                // Once user unlocks keyring and retries, migration finishes cleanly.
                fake.unlockSucceeds = true
                assertTrue(store.retryUnlock())
                assertEquals(SecretBackendMode.KEYRING, store.mode)
                assertNull(store.notice)
                assertFalse(File(dir, "bot_token.sec").exists())
                assertContentEquals("saved-tok".encodeToByteArray(), fake.rawStored("bot_token"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun timeoutAndMidSessionDaemonChangesDegradeGracefullyWithoutCrashing() {
        val dir = Files.createTempDirectory("paperplay-sec-timeout").toFile()
        val fake = FakeSecretServiceClient()
        try {
            LinuxSecretStore(dir, clientFactory = { fake }).use { store ->
                store.put("k1", "v1".encodeToByteArray())
                assertEquals(SecretBackendMode.KEYRING, store.mode)

                // Timeout on write saves to protected file instead of losing data or crashing
                fake.throwTimeoutOnWrite = true
                store.put("k2", "v2".encodeToByteArray())
                assertEquals(SecretBackendMode.KEYRING_LOCKED, store.mode)
                assertTrue(File(dir, "k2.sec").isFile)
                assertContentEquals("v2".encodeToByteArray(), store.get("k2"))

                // Daemon restarts mid-session and becomes healthy again
                fake.throwTimeoutOnWrite = false
                fake.fireOwnerChanged(nowAvailable = true)
                assertContentEquals("v1".encodeToByteArray(), store.get("k1"))
                assertEquals(SecretBackendMode.KEYRING, store.mode)

                // Daemon disappears mid-session -> falls back cleanly
                fake.fireOwnerChanged(nowAvailable = false)
                store.put("k3", "v3".encodeToByteArray())
                assertEquals(SecretBackendMode.FILE_FALLBACK, store.mode)
                assertEquals(LinuxSecretStore.FALLBACK_NOTICE, store.notice)
                assertContentEquals("v3".encodeToByteArray(), store.get("k3"))
                assertEquals("rw-------", PosixPermissions.modeString(File(dir, "k3.sec")))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun absentKeyringUses0600FileFallbackAndExactSettingsNotice() {
        val dir = Files.createTempDirectory("paperplay-sec-fallback").toFile()
        try {
            LinuxSecretStore(dir, clientFactory = { null }).use { store ->
                assertEquals(SecretBackendMode.FILE_FALLBACK, store.mode)
                assertEquals(
                    "Secrets are stored in a protected file because no system keyring was found",
                    store.notice,
                )

                val secret = byteArrayOf(1, 2, 3, 4)
                store.put("td_key", secret)
                assertContentEquals(secret, store.get("td_key"))
                assertEquals("rwx------", PosixPermissions.modeString(dir))
                assertEquals("rw-------", PosixPermissions.modeString(File(dir, "td_key.sec")))

                store.remove("td_key")
                assertNull(store.get("td_key"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
