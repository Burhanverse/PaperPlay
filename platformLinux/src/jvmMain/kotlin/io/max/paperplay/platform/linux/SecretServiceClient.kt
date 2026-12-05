package io.max.paperplay.platform.linux

/**
 * Abstraction over `org.freedesktop.secrets` so `LinuxSecretStore` can be tested deterministically
 * without requiring an unlocked desktop keyring daemon.
 */
interface SecretServiceClient : AutoCloseable {
    fun isAvailable(): Boolean
    fun get(key: String): ByteArray?
    fun put(key: String, value: ByteArray)
    fun remove(key: String)
    fun clearAll()
    fun addOwnerChangeListener(listener: () -> Unit): AutoCloseable
}

sealed class SecretServiceException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class SecretServiceUnavailableException(message: String, cause: Throwable? = null) :
    SecretServiceException(message, cause)

class SecretServiceLockedException(val dismissed: Boolean, message: String, cause: Throwable? = null) :
    SecretServiceException(message, cause)

class SecretServiceTimeoutException(message: String, cause: Throwable? = null) :
    SecretServiceException(message, cause)
