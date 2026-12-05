package io.max.paperplay.core.backup

import com.sun.jna.platform.win32.Crypt32Util
import io.max.paperplay.platform.linux.LinuxPaths
import io.max.paperplay.platform.linux.LinuxSecretStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Windows: secrets sealed with DPAPI (bound to the Windows user).
 * Linux: freedesktop Secret Service (`org.freedesktop.secrets`) with a `0600` protected-file fallback.
 * Elsewhere: plain files in [dir].
 */
class LinuxDesktopSecretStore internal constructor(
    internal val delegate: LinuxSecretStore,
) : SecretStore {
    override fun get(key: String): ByteArray? = delegate.get(key)
    override fun put(key: String, value: ByteArray) = delegate.put(key, value)
    override fun remove(key: String) = delegate.remove(key)
    val notice: String? get() = delegate.notice
    fun clearAll() = delegate.clearAll()
    fun retryUnlock(): Boolean = delegate.retryUnlock()
}

private val linuxStores = ConcurrentHashMap<String, LinuxDesktopSecretStore>()

fun desktopSecretStore(dir: File): SecretStore = desktopSecretStore(dir, useKeyring = true)

fun desktopSecretStore(dir: File, useKeyring: Boolean): SecretStore =
    when {
        System.getProperty("os.name").startsWith("Windows") ->
            FileSecretStore(dir, { Crypt32Util.cryptProtectData(it) }, { Crypt32Util.cryptUnprotectData(it) })
        LinuxPaths.isLinux() -> {
            val key = "${dir.canonicalPath}|$useKeyring"
            linuxStores.computeIfAbsent(key) {
                LinuxDesktopSecretStore(
                    LinuxSecretStore(
                        fallbackDir = dir,
                        interactive = useKeyring,
                        log = { io.max.paperplay.core.app.appLog("secrets", it) },
                    ),
                )
            }
        }
        else -> FileSecretStore(dir, { it }, { it })
    }

/** Library, covers, profile and secrets all under [dir]. */
fun desktopRestoreTarget(dir: File): RestoreTarget {
    val d = dir.path.replace(File.separatorChar, '/')
    return RestoreTarget("$d/library.sqlite", "$d/covers", "$d/profile", desktopSecretStore(File(dir, "secrets")), "$d/user_td") {
        io.max.paperplay.core.db.libraryDriver(it)
    }
}
