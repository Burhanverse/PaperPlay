package io.max.paperplay.platform.linux

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * D-Bus implementation of `org.freedesktop.secrets` using [LinuxDbus].
 *
 * Uses `OpenSession("plain")`, `ReadAlias("default")` / `CreateCollection`, `Unlock` +
 * `org.freedesktop.Secret.Prompt`, `SearchItems`, `GetSecrets`, `CreateItem`, and `Delete`.
 * Secret bytes are Base64-encoded with a `b64:` prefix under `text/plain; charset=utf8`
 * so binary keys round-trip identically across GNOME Keyring, KDE Wallet 6, and KeePassXC.
 */
class DbusSecretServiceClient(
    private val dbus: LinuxDbus = LinuxDbus.shared,
    private val promptTimeoutMs: Long = 30_000L,
) : SecretServiceClient {
    private val sessionLock = Any()
    @Volatile
    private var cachedSessionPath: DBusPath? = null
    private var ownerWatchHandle: AutoCloseable? = null

    override fun isAvailable(): Boolean = dbus.hasOrCanActivateName(SECRETS_BUS)

    override fun get(key: String): ByteArray? = withDaemonRetry { conn ->
        val service = serviceProxy(conn)
        val session = ensureSession(conn, service)
        val items = service.SearchItems(itemAttributes(key))
        if (items.isEmpty()) return@withDaemonRetry null

        // Unlock any locked matching items before reading secrets.
        val lockedItems = items.filter { isLocked(conn, it.path, ITEM_IFACE) }
        if (lockedItems.isNotEmpty()) {
            unlockObjects(conn, service, lockedItems)
        }

        val secretsMap = service.GetSecrets(items, session)
        val secret = items.firstNotNullOfOrNull { secretsMap[it] } ?: return@withDaemonRetry null
        decodePayload(secret.value)
    }

    override fun put(key: String, value: ByteArray) {
        withDaemonRetry { conn ->
            val service = serviceProxy(conn)
            val session = ensureSession(conn, service)
            val collectionPath = ensureDefaultCollection(conn, service)
            if (isLocked(conn, collectionPath.path, COLLECTION_IFACE)) {
                unlockObjects(conn, service, listOf(collectionPath))
            }
            val collection = conn.getRemoteObject(SECRETS_BUS, collectionPath.path, SecretCollection::class.java)
            val props = mapOf<String, Variant<*>>(
                "$ITEM_IFACE.Label" to Variant("PaperPlay ($key)"),
                "$ITEM_IFACE.Attributes" to Variant(itemAttributes(key), "a{ss}"),
            )
            val secret = DbusSecretStruct(
                session = session,
                parameters = ByteArray(0),
                value = encodePayload(value),
                contentType = "text/plain; charset=utf8",
            )
            val result = collection.CreateItem(props, secret, true)
            if (result.prompt.path != "/") {
                awaitPrompt(conn, result.prompt)
            }
        }
    }

    override fun remove(key: String) {
        withDaemonRetry { conn ->
            val service = serviceProxy(conn)
            val items = service.SearchItems(itemAttributes(key))
            deleteItems(conn, items)
        }
    }

    override fun clearAll() {
        withDaemonRetry { conn ->
            val service = serviceProxy(conn)
            val items = service.SearchItems(mapOf(ATTR_APP to APP_ID))
            deleteItems(conn, items)
        }
    }

    override fun addOwnerChangeListener(listener: () -> Unit): AutoCloseable {
        return runCatching {
            dbus.watchNameOwner(SECRETS_BUS) { _, _ ->
                invalidateSession()
                listener()
            }
        }.getOrDefault(AutoCloseable {})
    }

    private fun deleteItems(conn: DBusConnection, items: List<DBusPath>) {
        for (itemPath in items) {
            val item = conn.getRemoteObject(SECRETS_BUS, itemPath.path, SecretItem::class.java)
            val prompt = item.Delete()
            if (prompt.path != "/") {
                awaitPrompt(conn, prompt)
            }
        }
    }

    private fun <T> withDaemonRetry(block: (DBusConnection) -> T): T {
        ensureOwnerWatch()
        var attempt = 0
        while (true) {
            try {
                return dbus.withConnection { conn -> block(conn) }
            } catch (e: LinuxDbusException.Unavailable) {
                invalidateSession()
                throw SecretServiceUnavailableException(e.message ?: "Secret Service unavailable", e)
            } catch (e: LinuxDbusException.Timeout) {
                throw SecretServiceTimeoutException(e.message ?: "Secret Service timed out", e)
            } catch (e: LinuxDbusException.RemoteError) {
                if (attempt == 0 && isSessionOrDaemonReset(e)) {
                    invalidateSession()
                    attempt++
                    continue
                }
                if (isLockedError(e)) {
                    throw SecretServiceLockedException(dismissed = false, message = e.message ?: "Keyring is locked", cause = e)
                }
                throw SecretServiceUnavailableException(e.message ?: "Secret Service error", e)
            }
        }
    }

    private fun ensureOwnerWatch() {
        synchronized(sessionLock) {
            if (ownerWatchHandle == null) {
                ownerWatchHandle = runCatching {
                    dbus.watchNameOwner(SECRETS_BUS) { _, _ -> invalidateSession() }
                }.getOrNull()
            }
        }
    }

    private fun invalidateSession() {
        synchronized(sessionLock) {
            cachedSessionPath = null
        }
    }

    private fun ensureSession(conn: DBusConnection, service: SecretService): DBusPath {
        synchronized(sessionLock) {
            cachedSessionPath?.let { return it }
            val tuple = service.OpenSession("plain", Variant(""))
            cachedSessionPath = tuple.result
            return tuple.result
        }
    }

    private fun ensureDefaultCollection(conn: DBusConnection, service: SecretService): DBusPath {
        val existing = service.ReadAlias("default")
        if (existing.path != "/") return existing
        val props = mapOf<String, Variant<*>>(
            "$COLLECTION_IFACE.Label" to Variant("Default"),
        )
        val created = service.CreateCollection(props, "default")
        if (created.prompt.path != "/") {
            val resolved = awaitPrompt(conn, created.prompt)
            val path = resolved as? DBusPath
            if (path != null && path.path != "/") return path
        }
        return if (created.collection.path != "/") created.collection else service.ReadAlias("default")
    }

    private fun isLocked(conn: DBusConnection, objectPath: String, iface: String): Boolean {
        return runCatching {
            val props = conn.getRemoteObject(SECRETS_BUS, objectPath, Properties::class.java)
            props.Get<Boolean>(iface, "Locked")
        }.getOrDefault(false)
    }

    private fun unlockObjects(conn: DBusConnection, service: SecretService, objects: List<DBusPath>) {
        val res = service.Unlock(objects)
        if (res.prompt.path != "/") {
            awaitPrompt(conn, res.prompt)
        }
        if (objects.any { isLocked(conn, it.path, COLLECTION_IFACE) || isLocked(conn, it.path, ITEM_IFACE) }) {
            throw SecretServiceLockedException(dismissed = false, message = "Keyring remained locked after unlock")
        }
    }

    private fun awaitPrompt(conn: DBusConnection, promptPath: DBusPath): Any? {
        val future = CompletableFuture<Pair<Boolean, Any?>>()
        val sigHandle = dbus.addSignalHandler(SecretPrompt.Completed::class.java, promptPath.path) { sig ->
            future.complete(sig.dismissed to sig.result.value)
        }
        return try {
            val prompt = conn.getRemoteObject(SECRETS_BUS, promptPath.path, SecretPrompt::class.java)
            prompt.Prompt("")
            val (dismissed, result) = future.get(promptTimeoutMs, TimeUnit.MILLISECONDS)
            if (dismissed) {
                throw SecretServiceLockedException(dismissed = true, message = "Keyring unlock prompt was dismissed")
            }
            result
        } catch (e: TimeoutException) {
            runCatching {
                conn.getRemoteObject(SECRETS_BUS, promptPath.path, SecretPrompt::class.java).Dismiss()
            }
            throw SecretServiceTimeoutException("Timed out waiting for keyring unlock prompt", e)
        } finally {
            sigHandle.close()
        }
    }

    private fun serviceProxy(conn: DBusConnection): SecretService =
        conn.getRemoteObject(SECRETS_BUS, SERVICE_PATH, SecretService::class.java)

    private fun itemAttributes(key: String): Map<String, String> =
        mapOf(ATTR_APP to APP_ID, ATTR_KEY to key)

    private fun isSessionOrDaemonReset(e: Throwable): Boolean {
        val msg = e.message.orEmpty()
        return msg.contains("NoSession", ignoreCase = true) ||
            msg.contains("UnknownObject", ignoreCase = true) ||
            msg.contains("NoSuchObject", ignoreCase = true)
    }

    private fun isLockedError(e: Throwable): Boolean =
        e.message.orEmpty().contains("IsLocked", ignoreCase = true)

    override fun close() {
        synchronized(sessionLock) {
            runCatching { ownerWatchHandle?.close() }
            ownerWatchHandle = null
            cachedSessionPath = null
        }
    }

    companion object {
        private const val SECRETS_BUS = "org.freedesktop.secrets"
        private const val SERVICE_PATH = "/org/freedesktop/secrets"
        private const val COLLECTION_IFACE = "org.freedesktop.Secret.Collection"
        private const val ITEM_IFACE = "org.freedesktop.Secret.Item"
        private const val ATTR_APP = "application"
        private const val ATTR_KEY = "paperplay_key"
        private const val APP_ID = "io.max.paperplay"
        private const val B64_PREFIX = "b64:"

        internal fun encodePayload(bytes: ByteArray): ByteArray =
            (B64_PREFIX + Base64.getEncoder().encodeToString(bytes)).encodeToByteArray()

        internal fun decodePayload(raw: ByteArray): ByteArray {
            val text = raw.decodeToString()
            return if (text.startsWith(B64_PREFIX)) {
                Base64.getDecoder().decode(text.removePrefix(B64_PREFIX))
            } else {
                raw
            }
        }
    }
}

class DbusSecretStruct(
    @field:Position(0) val session: DBusPath,
    @field:Position(1) val parameters: ByteArray,
    @field:Position(2) val value: ByteArray,
    @field:Position(3) val contentType: String,
) : Struct()

class OpenSessionTuple(
    @field:Position(0) val output: Variant<*>,
    @field:Position(1) val result: DBusPath,
) : Tuple()

class CreateCollectionTuple(
    @field:Position(0) val collection: DBusPath,
    @field:Position(1) val prompt: DBusPath,
) : Tuple()

class CreateItemTuple(
    @field:Position(0) val item: DBusPath,
    @field:Position(1) val prompt: DBusPath,
) : Tuple()

class UnlockTuple(
    @field:Position(0) val unlocked: List<DBusPath>,
    @field:Position(1) val prompt: DBusPath,
) : Tuple()

@DBusInterfaceName("org.freedesktop.Secret.Service")
interface SecretService : DBusInterface {
    fun OpenSession(algorithm: String, input: Variant<*>): OpenSessionTuple
    fun CreateCollection(properties: Map<String, Variant<*>>, alias: String): CreateCollectionTuple
    fun SearchItems(attributes: Map<String, String>): List<DBusPath>
    fun Unlock(objects: List<DBusPath>): UnlockTuple
    fun GetSecrets(items: List<DBusPath>, session: DBusPath): Map<DBusPath, DbusSecretStruct>
    fun ReadAlias(name: String): DBusPath
}

@DBusInterfaceName("org.freedesktop.Secret.Collection")
interface SecretCollection : DBusInterface {
    fun CreateItem(properties: Map<String, Variant<*>>, secret: DbusSecretStruct, replace: Boolean): CreateItemTuple
}

@DBusInterfaceName("org.freedesktop.Secret.Item")
interface SecretItem : DBusInterface {
    fun Delete(): DBusPath
}

@DBusInterfaceName("org.freedesktop.Secret.Prompt")
interface SecretPrompt : DBusInterface {
    fun Prompt(windowId: String)
    fun Dismiss()

    class Completed(
        path: String,
        val dismissed: Boolean,
        val result: Variant<*>,
    ) : DBusSignal(path, dismissed, result)
}
