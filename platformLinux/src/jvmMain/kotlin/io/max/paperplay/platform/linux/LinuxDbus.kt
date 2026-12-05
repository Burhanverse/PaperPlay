package io.max.paperplay.platform.linux

import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.errors.ServiceUnknown
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.messages.DBusSignal
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

sealed class LinuxDbusException(message: String, cause: Throwable? = null) : RuntimeException(message, cause) {
    class Unavailable(message: String, cause: Throwable? = null) : LinuxDbusException(message, cause)
    class Timeout(message: String, cause: Throwable? = null) : LinuxDbusException(message, cause)
    class RemoteError(message: String, cause: Throwable? = null) : LinuxDbusException(message, cause)
}

/**
 * Single D-Bus session-bus wrapper for Linux platform features (Secret Service, MPRIS, tray, notifications, portals).
 *
 * Isolates `org.freedesktop.dbus.*` inside `:platformLinux` so the rest of the codebase depends only on this wrapper
 * and feature-specific interfaces.
 */
class LinuxDbus(
    private val busAddressOverride: String? = null,
    private val callTimeoutMs: Long = 5_000L,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val lock = Any()
    @Volatile
    private var connection: DBusConnection? = null
    @Volatile
    private var closed = false
    @Volatile
    var lastError: String? = null
        private set

    private val callExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "paperplay-dbus").apply { isDaemon = true }
    }

    /** Returns true if a D-Bus session bus is reachable right now. Never throws. */
    fun isAvailable(): Boolean = runCatching {
        withConnection(timeoutMs = minOf(callTimeoutMs, 2_000L)) { conn ->
            val dbus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
            dbus.NameHasOwner("org.freedesktop.DBus")
        }
    }.onFailure { t ->
        lastError = "${t::class.simpleName}: ${t.message}"
        log("D-Bus unavailable: ${lastError}")
    }.getOrDefault(false)

    /** Returns true if [busName] currently has an owner or is activatable on the session bus. */
    fun hasOrCanActivateName(busName: String): Boolean = runCatching {
        withConnection { conn ->
            val dbus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
            dbus.NameHasOwner(busName) || busName in dbus.ListActivatableNames()
        }
    }.onFailure { t ->
        lastError = "${t::class.simpleName}: ${t.message}"
        log("D-Bus query failed for $busName: ${lastError}")
    }.getOrDefault(false)

    /**
     * Executes [block] against an active [DBusConnection] with a bounded timeout of [timeoutMs] ms.
     * Reconnects once if the cached connection was closed.
     */
    internal fun <T> withConnection(
        timeoutMs: Long = callTimeoutMs,
        block: (DBusConnection) -> T,
    ): T {
        if (closed) throw LinuxDbusException.Unavailable("LinuxDbus is closed")
        val future = callExecutor.submit(Callable {
            val conn = ensureConnected()
            try {
                block(conn)
            } catch (e: Throwable) {
                if (!conn.isConnected || isTransportError(e)) {
                    resetConnection(conn)
                    val retried = ensureConnected()
                    block(retried)
                } else {
                    throw e
                }
            }
        })
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            throw LinuxDbusException.Timeout("D-Bus call timed out after ${timeoutMs} ms", e)
        } catch (e: java.util.concurrent.ExecutionException) {
            val cause = e.cause ?: e
            throw mapException(cause)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw LinuxDbusException.Unavailable("D-Bus call interrupted", e)
        }
    }

    internal fun ensureConnected(): DBusConnection {
        synchronized(lock) {
            if (closed) throw LinuxDbusException.Unavailable("LinuxDbus is closed")
            val existing = connection
            if (existing != null && existing.isConnected) return existing
            val addr = busAddressOverride ?: System.getenv("DBUS_SESSION_BUS_ADDRESS")
            if (addr != null && addr.startsWith("unix:path=")) {
                val socketPath = addr.removePrefix("unix:path=").substringBefore(',')
                if (!java.io.File(socketPath).exists()) {
                    throw LinuxDbusException.Unavailable("D-Bus session socket does not exist: $socketPath")
                }
            }
            val built = try {
                val builder = if (!addr.isNullOrBlank()) {
                    DBusConnectionBuilder.forAddress(addr)
                } else {
                    DBusConnectionBuilder.forSessionBus()
                }
                builder.withShared(false)
                    .receivingThreadConfig()
                    .withSignalThreadCount(1)
                    .connectionConfig()
                    .build()
            } catch (t: Throwable) {
                throw LinuxDbusException.Unavailable("Failed to connect to D-Bus session bus: ${t.message}", t)
            }
            connection = built
            return built
        }
    }

    /** Registers a `DBus.NameOwnerChanged` listener for [busName] and returns a handle to unregister it. */
    fun watchNameOwner(
        busName: String,
        onOwnerChanged: (oldOwner: String, newOwner: String) -> Unit,
    ): AutoCloseable {
        val conn = ensureConnected()
        val handler = org.freedesktop.dbus.interfaces.DBusSigHandler<DBus.NameOwnerChanged> { sig ->
            if (sig.name == busName) {
                onOwnerChanged(sig.oldOwner.orEmpty(), sig.newOwner.orEmpty())
            }
        }
        val handle = conn.addSigHandler(DBus.NameOwnerChanged::class.java, handler)
        return AutoCloseable { runCatching { handle.close() } }
    }

    internal fun <T : DBusSignal> addSignalHandler(
        signalClass: Class<T>,
        objectPath: String,
        onSignal: (T) -> Unit,
    ): AutoCloseable {
        val conn = ensureConnected()
        val handler = org.freedesktop.dbus.interfaces.DBusSigHandler<T> { sig ->
            if (sig.path == objectPath) onSignal(sig)
        }
        val handle = conn.addSigHandler(signalClass, handler)
        return AutoCloseable { runCatching { handle.close() } }
    }

    private fun resetConnection(broken: DBusConnection) {
        synchronized(lock) {
            if (connection === broken) {
                connection = null
            }
        }
        runCatching { broken.close() }
    }

    private fun isTransportError(t: Throwable): Boolean =
        t is java.io.IOException ||
            t.cause is java.io.IOException ||
            t.message?.contains("Not connected", ignoreCase = true) == true

    private fun mapException(t: Throwable): LinuxDbusException {
        if (t is LinuxDbusException) return t
        if (t is ServiceUnknown || t is java.io.IOException || t.cause is java.io.IOException) {
            return LinuxDbusException.Unavailable(t.message ?: "D-Bus service unavailable", t)
        }
        if (t is DBusExecutionException) {
            if (t.type?.contains("NoReply", ignoreCase = true) == true ||
                t.type?.contains("TimedOut", ignoreCase = true) == true
            ) {
                return LinuxDbusException.Timeout(t.message ?: "D-Bus reply timed out", t)
            }
            return LinuxDbusException.RemoteError("${t.type ?: "DBusError"}: ${t.message}", t)
        }
        return LinuxDbusException.RemoteError(t.message ?: t::class.simpleName.orEmpty(), t)
    }

    override fun close() {
        val existing: DBusConnection?
        synchronized(lock) {
            closed = true
            existing = connection
            connection = null
        }
        runCatching { existing?.close() }
        callExecutor.shutdownNow()
    }

    companion object {
        val shared: LinuxDbus by lazy { LinuxDbus() }
    }
}
