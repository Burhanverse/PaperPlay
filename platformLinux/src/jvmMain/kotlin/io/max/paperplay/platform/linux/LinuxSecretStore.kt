package io.max.paperplay.platform.linux

import java.io.File

/**
 * Protected `0600` file-backed secret store inside a `0700` directory, used as the Linux fallback
 * when no Secret Service keyring is available.
 */
class LinuxFileSecretStore(val dir: File) {
    private fun fileFor(key: String): File = File(dir, "$key.sec")

    fun get(key: String): ByteArray? {
        val f = fileFor(key)
        if (!f.isFile) return null
        PosixPermissions.ensurePrivateFile(f)
        return f.readBytes()
    }

    fun put(key: String, value: ByteArray) {
        PosixPermissions.writePrivateFile(fileFor(key), value)
    }

    fun remove(key: String) {
        fileFor(key).delete()
    }

    fun listKeys(): List<String> {
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".sec") }
            .map { it.name.removeSuffix(".sec") }
    }

    fun clearAll() {
        dir.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".sec") }
            .forEach { it.delete() }
    }
}

enum class SecretBackendMode {
    KEYRING,
    KEYRING_LOCKED,
    FILE_FALLBACK,
}

/**
 * Linux secret store backed by freedesktop Secret Service (`org.freedesktop.secrets`) with a `0600`
 * file fallback in [fallbackDir].
 *
 * - Migrates existing `.sec` files into the keyring only after a byte-for-byte read-back check passes,
 *   deleting only the verified `.sec` files.
 * - Handles locked keyrings, prompt dismissals, D-Bus timeouts, and mid-session daemon restarts/absence
 *   without crashing.
 */
class LinuxSecretStore(
    private val fallbackDir: File,
    private val clientFactory: () -> SecretServiceClient? = { DbusSecretServiceClient() },
    private val interactive: Boolean = true,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val lock = Any()
    private val fileStore = LinuxFileSecretStore(fallbackDir)
    private var client: SecretServiceClient? = null
    private var ownerWatch: AutoCloseable? = null
    private var initialized = false
    private var keyringMigrated = false

    @Volatile
    var mode: SecretBackendMode = SecretBackendMode.FILE_FALLBACK
        private set

    init {
        synchronized(lock) {
            ensureInitialized()
        }
    }

    val notice: String?
        get() = when (mode) {
            SecretBackendMode.KEYRING -> null
            SecretBackendMode.FILE_FALLBACK -> FALLBACK_NOTICE
            SecretBackendMode.KEYRING_LOCKED -> LOCKED_NOTICE
        }

    fun get(key: String): ByteArray? = synchronized(lock) {
        ensureInitialized()
        val active = client
        if (mode == SecretBackendMode.KEYRING && active != null) {
            try {
                return active.get(key) ?: fileStore.get(key)
            } catch (e: SecretServiceLockedException) {
                log("keyring locked while reading '$key': ${e.message}")
                mode = SecretBackendMode.KEYRING_LOCKED
                return fileStore.get(key)
            } catch (e: SecretServiceTimeoutException) {
                log("keyring timed out while reading '$key': ${e.message}")
                mode = SecretBackendMode.KEYRING_LOCKED
                return fileStore.get(key)
            } catch (e: SecretServiceUnavailableException) {
                log("keyring unavailable while reading '$key': ${e.message}")
                degradeToFallbackLocked(active)
                return fileStore.get(key)
            }
        }
        return fileStore.get(key)
    }

    fun put(key: String, value: ByteArray) = synchronized(lock) {
        ensureInitialized()
        val active = client
        if (mode == SecretBackendMode.KEYRING && active != null) {
            try {
                active.put(key, value)
                val readBack = active.get(key)
                if (readBack != null && readBack.contentEquals(value)) {
                    // Remove any old fallback copy only once keyring read-back succeeded.
                    fileStore.remove(key)
                    return
                }
                log("keyring read-back mismatch on put('$key'); keeping protected file copy")
                fileStore.put(key, value)
                return
            } catch (e: SecretServiceLockedException) {
                log("keyring locked while writing '$key'; saving to protected file: ${e.message}")
                mode = SecretBackendMode.KEYRING_LOCKED
                fileStore.put(key, value)
                return
            } catch (e: SecretServiceTimeoutException) {
                log("keyring timed out while writing '$key'; saving to protected file: ${e.message}")
                mode = SecretBackendMode.KEYRING_LOCKED
                fileStore.put(key, value)
                return
            } catch (e: SecretServiceUnavailableException) {
                log("keyring unavailable while writing '$key'; falling back to protected file: ${e.message}")
                degradeToFallbackLocked(active)
                fileStore.put(key, value)
                return
            }
        }
        fileStore.put(key, value)
    }

    fun remove(key: String) = synchronized(lock) {
        ensureInitialized()
        val active = client
        if (mode == SecretBackendMode.KEYRING && active != null) {
            runCatching { active.remove(key) }.onFailure { e ->
                log("keyring remove('$key') failed: ${e.message}")
                if (e is SecretServiceUnavailableException) degradeToFallbackLocked(active)
            }
        }
        fileStore.remove(key)
    }

    fun clearAll() = synchronized(lock) {
        ensureInitialized()
        val active = client
        if (active != null && mode == SecretBackendMode.KEYRING) {
            runCatching { active.clearAll() }.onFailure { e ->
                log("keyring clearAll failed: ${e.message}")
            }
        }
        fileStore.clearAll()
    }

    /** Re-attempts connecting / unlocking the keyring and migrating any pending `.sec` files. */
    fun retryUnlock(): Boolean = synchronized(lock) {
        closeClientLocked()
        initialized = false
        keyringMigrated = false
        ensureInitialized()
        mode == SecretBackendMode.KEYRING
    }

    private fun ensureInitialized() {
        if (initialized) return
        initialized = true
        PosixPermissions.ensurePrivateDir(fallbackDir)
        PosixPermissions.tightenPathPermissions(
            dirs = listOf(fallbackDir),
            walkPrivateDirs = listOf(fallbackDir),
            log = log,
        )

        if (!interactive) {
            mode = SecretBackendMode.FILE_FALLBACK
            return
        }

        val candidate = runCatching { clientFactory() }.getOrNull()
        if (candidate == null || !runCatching { candidate.isAvailable() }.getOrDefault(false)) {
            runCatching { candidate?.close() }
            mode = SecretBackendMode.FILE_FALLBACK
            log("no system keyring found; using 0600 file fallback in ${fallbackDir.absolutePath}")
            return
        }

        client = candidate
        ownerWatch = runCatching {
            candidate.addOwnerChangeListener {
                synchronized(lock) {
                    // Daemon restarted or disappeared mid-session: re-evaluate on next access.
                    initialized = false
                    keyringMigrated = false
                }
            }
        }.getOrNull()

        mode = SecretBackendMode.KEYRING
        migratePlaintextFilesLocked(candidate)
    }

    private fun migratePlaintextFilesLocked(active: SecretServiceClient) {
        if (keyringMigrated) return
        val keys = fileStore.listKeys()
        if (keys.isEmpty()) {
            keyringMigrated = true
            return
        }
        for (key in keys) {
            val bytes = fileStore.get(key) ?: continue
            try {
                active.put(key, bytes)
                val verified = active.get(key)
                if (verified != null && verified.contentEquals(bytes)) {
                    fileStore.remove(key)
                    log("migrated secret '$key' into system keyring after read-back verification")
                } else {
                    log("keyring read-back mismatch for '$key'; keeping protected file untouched")
                    return
                }
            } catch (e: SecretServiceLockedException) {
                log("keyring locked during secret migration; keeping protected files: ${e.message}")
                mode = SecretBackendMode.KEYRING_LOCKED
                return
            } catch (e: SecretServiceTimeoutException) {
                log("keyring timed out during secret migration; keeping protected files: ${e.message}")
                mode = SecretBackendMode.KEYRING_LOCKED
                return
            } catch (e: SecretServiceUnavailableException) {
                log("keyring unavailable during secret migration; falling back to protected files: ${e.message}")
                degradeToFallbackLocked(active)
                return
            }
        }
        keyringMigrated = true
    }

    private fun degradeToFallbackLocked(broken: SecretServiceClient) {
        mode = SecretBackendMode.FILE_FALLBACK
        if (client === broken) {
            closeClientLocked()
        }
    }

    private fun closeClientLocked() {
        runCatching { ownerWatch?.close() }
        ownerWatch = null
        runCatching { client?.close() }
        client = null
    }

    override fun close() = synchronized(lock) {
        closeClientLocked()
        initialized = false
    }

    companion object {
        const val FALLBACK_NOTICE =
            "Secrets are stored in a protected file because no system keyring was found"
        const val LOCKED_NOTICE =
            "System keyring is locked. Unlock your desktop keyring to access saved credentials."
    }
}
