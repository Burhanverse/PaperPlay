package io.max.paperplay.core.sync

import io.max.paperplay.core.app.SecretStore
import io.max.paperplay.core.app.Settings
import io.max.paperplay.core.telegram.TdError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Settings of Telegram sync. They live in the platform settings, not the library, so they never travel in a backup or a sync, and a
 * failed run never writes the database. The passcode is in the secret store only.
 */
object TgSyncKeys {
    const val ON = "tg_sync_on"
    const val CHAT = "tg_sync_chat"
    const val SALT = "tg_sync_salt"
    const val SEQ = "tg_sync_seq"
    const val SENT = "tg_sync_sent"
    const val GEN = "tg_sync_gen"
    const val LAST_PULL = "tg_sync_last_pull"
    const val LAST_PUBLISH = "tg_sync_last_publish"
    const val APPLIED = "tg_sync_applied"
    const val PEERS = "tg_sync_peers"
    /** "1": large files may go up on mobile data. */
    const val METERED = "tg_sync_metered"
    /** Secret store key of the passcode. */
    const val PASSCODE = "tg_sync_passcode"
    /** "bot": the main bot reads and writes the channel (the owner made it and added the bot as admin); else the own account. */
    const val MODE = "tg_sync_mode"
    /** Bot mode: the highest message id known in the channel, and the ids of the sync files last seen (bots cannot list a chat). */
    const val BOT_HIGH = "tg_sync_bot_high"
    const val BOT_KNOWN = "tg_sync_bot_known"

    /** Per kind of file: the content last sent (the snapshot keeps [SENT]), its cheap stamp, and when it last went up. */
    fun sent(kind: String) = if (kind == SYNC_KIND) SENT else "tg_sync_sent_$kind"
    fun stamp(kind: String) = "tg_sync_stamp_$kind"
    fun last(kind: String) = "tg_sync_last_$kind"

    fun botMode(settings: Settings): Boolean = settings.get(MODE) == "bot"

    fun chat(settings: Settings): Long? = settings.get(CHAT)?.toLongOrNull()
}

/** The library as Telegram sync sees it; [SnapshotStore] in the app, an in-memory one in tests. */
interface SyncLibrary {
    /** What this device publishes. */
    fun snapshot(): Snapshot
    /** What [remote] would remove here, without changing anything. */
    fun removals(remote: Snapshot): Removals
    fun apply(remote: Snapshot, brake: Boolean): ApplyResult
}

fun SnapshotStore.asSyncLibrary(): SyncLibrary = object : SyncLibrary {
    override fun snapshot() = build()
    override fun removals(remote: Snapshot) = this@asSyncLibrary.removals(remote)
    override fun apply(remote: Snapshot, brake: Boolean) = this@asSyncLibrary.apply(remote, brake)
}

/**
 * One more kind of data, in its own file beside the library snapshot (`paperplay-<kind>-<device>-<seq>.pps`, same header and
 * encryption). It is sent only when its own content changed, and a large one waits for Wi-Fi on its own, so it never holds back the
 * snapshot. Builds that do not know a kind do not match its file name and pass it by, so adding one keeps [SYNC_FORMAT].
 */
interface SyncSection {
    /** Lower-case letters, never [SYNC_KIND]. */
    val kind: String
    /** Fewest milliseconds between two automatic uploads; "Sync now" does not wait. */
    val minIntervalMs: Long get() = 0L
    /** Megabytes: a phone that is linked to a PC leaves these to the PC (the data reaches it over the local network). */
    val heavy: Boolean get() = false
    /** Cheap to read and changes whenever the content does (counts, sums, newest time); null: [build] to find out. */
    fun stamp(): String? = null
    /** What this device publishes, or null when it has nothing of this kind. */
    fun build(): JsonObject?
    /** Merges another device's [data] here and returns how many items changed. Applying it twice changes nothing more. */
    fun apply(data: JsonObject): Int
}

enum class SyncProblem { NotLoggedIn, NoChannel, NoPasscode, Offline, Failed }

/** What happened to another device's newest file here. */
enum class PeerState { Applied, VersionDiffers, WrongPasscode, Damaged, Incomplete, NeedsConfirm, Declined }

data class SyncPeer(
    val id: String, val name: String, val appVersion: String, val format: Int, val schema: Long, val createdAt: Long, val state: PeerState,
)

/** A file that would remove [count] of [total] songs: it waits for the person's answer. */
data class DeleteConfirm(val deviceId: String, val deviceName: String, val sequence: Long, val count: Int, val total: Int)

data class TgSyncStatus(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val lastPull: Long? = null,
    val lastPublish: Long? = null,
    val problem: SyncProblem? = null,
    val message: String? = null,
    val peers: List<SyncPeer> = emptyList(),
    val confirm: DeleteConfirm? = null,
    /** A large file waits for Wi-Fi (mobile data and not allowed). */
    val waitingForWifi: Boolean = false,
)

enum class PublishResult { Sent, Unchanged, Deferred, Failed, Off }

/**
 * Library sync through files in the owner's private Telegram channel. Each device publishes one encrypted file ([SyncFile]) of its
 * [Snapshot] and applies the newest file of every other device with the same pure merge LAN sync uses.
 *
 * Timers and battery: nothing runs while nothing changes. A local change starts one 10 minute wait (later changes join it, they do not
 * restart it), so at most six uploads an hour while the library changes all the time (plays), and none when the content hash is the
 * same. Pulls only follow events (start, foreground, Sync now, a new post in the channel, gathered over 5 s). A failure waits 1, 2, 4 ...
 * up to 60 minutes before the next automatic try and writes nothing.
 */
class TelegramSync(
    private val transport: SyncTransport,
    private val library: SyncLibrary,
    private val settings: Settings,
    private val secrets: SecretStore,
    private val scope: CoroutineScope,
    private val deviceId: () -> String,
    private val deviceName: String,
    private val appVersion: String,
    private val schema: Long,
    private val clock: () -> Long,
    /** False on mobile data or another metered network. */
    private val unmetered: () -> Boolean = { true },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val iterations: Int = SyncFile.ITERATIONS,
    private val maxPart: Int = SyncFile.MAX_PART,
    private val log: (String) -> Unit = {},
    private val format: Int = SYNC_FORMAT,
    /** Other kinds of data, each in its own file. */
    private val sections: List<SyncSection> = emptyList(),
    /** True on a phone while a PC is linked: the PC sends the large files, so this device does not send them as well. */
    private val leavesBigFilesToPc: () -> Boolean = { false },
) {
    private val kinds = setOf(SYNC_KIND) + sections.map { it.kind }

    private val _status = MutableStateFlow(TgSyncStatus(enabled = enabled, lastPull = settings.get(TgSyncKeys.LAST_PULL)?.toLongOrNull(),
        lastPublish = settings.get(TgSyncKeys.LAST_PUBLISH)?.toLongOrNull(), peers = loadPeers()))
    val status: StateFlow<TgSyncStatus> = _status

    private val lock = Mutex()
    /** Keys derived from the passcode, by salt and rounds; cleared when the passcode changes. */
    private val keys = HashMap<String, ByteArray>()
    /** Files looked at and not applied (other version, wrong passcode, declined): device to "seq|gen|app", so they are not read again. */
    private val seen = HashMap<String, String>()
    /** Files that wait for a confirmation, by device. Kept in memory: after a restart the file is read and asked about again. */
    private val held = LinkedHashMap<String, Pair<DeleteConfirm, Snapshot>>()
    private var publishJob: Job? = null
    private var arrivalJob: Job? = null
    private var listenJob: Job? = null
    private var failures = 0
    private var blockedUntil = 0L

    val enabled: Boolean get() = settings.get(TgSyncKeys.ON) == "1"
    val channel: Long? get() = TgSyncKeys.chat(settings)
    fun hasPasscode() = !secrets.get(TgSyncKeys.PASSCODE).isNullOrEmpty()
    val allowMetered: Boolean get() = settings.get(TgSyncKeys.METERED) == "1"

    fun setAllowMetered(on: Boolean) = settings.put(TgSyncKeys.METERED, if (on) "1" else "0")

    fun setEnabled(on: Boolean) {
        settings.put(TgSyncKeys.ON, if (on) "1" else "0")
        _status.value = _status.value.copy(enabled = on, problem = null, message = null)
        if (on) start() else { listenJob?.cancel(); publishJob?.cancel(); listenJob = null }
    }

    /** A new passcode: files of other devices are read again with it, and this device's file goes up again sealed with it. */
    fun setPasscode(passcode: String) {
        require(passcode.length >= MIN_PASSCODE) { "The passcode needs at least $MIN_PASSCODE characters." }
        secrets.put(TgSyncKeys.PASSCODE, passcode)
        // The salt is made here, once, so a failed publish never writes a setting.
        if (settings.get(TgSyncKeys.SALT)?.length != 32) settings.put(TgSyncKeys.SALT, SyncCrypto.random(16).hex())
        keys.clear(); seen.clear()
        settings.put(TgSyncKeys.GEN, ((settings.get(TgSyncKeys.GEN)?.toLongOrNull() ?: 0) + 1).toString())
        clearSent()
        _status.value = _status.value.copy(problem = null, message = null)
    }

    /** Uses [chatId] as the sync channel (null forgets it). Never a chat that holds music: the caller found or created it as the sync channel. */
    fun setChannel(chatId: Long?) {
        settings.put(TgSyncKeys.CHAT, chatId?.toString() ?: "")
        clearSent()
        seen.clear()
        _status.value = _status.value.copy(problem = null, message = null)
    }

    // ---- triggers ----

    /** Listens for new posts in the channel and pulls once. Called at app start and when sync is switched on. */
    fun start() {
        if (!enabled) return
        if (listenJob?.isActive != true) listenJob = scope.launch { transport.arrivals.collect { onArrival() } }
        scope.launch { auto { pullLocked() } }
    }

    fun onForeground(foreground: Boolean) {
        if (!enabled) return
        if (foreground) scope.launch { auto { pullLocked() } }
        // Going to the background publishes now instead of after the wait: the app may not run again for hours.
        else if (publishJob?.isActive == true) { publishJob?.cancel(); publishJob = scope.launch { auto { publishLocked() } } }
    }

    /** The library changed here. */
    fun onLocalChange() {
        if (!enabled || publishJob?.isActive == true) return
        publishJob = scope.launch {
            sleep(DEBOUNCE_MS)
            // A failure on the way (offline, flood wait) tries again after the backoff; a missing login, channel or passcode waits
            // for the next change or "Sync now".
            while (enabled) {
                val wait = blockedUntil - clock()
                if (wait > 0) sleep(wait)
                if (lock.withLock { guarded { publishInner() } } != null) break
                if (_status.value.problem != SyncProblem.Offline && _status.value.problem != SyncProblem.Failed) break
            }
        }
    }

    private fun onArrival() {
        if (arrivalJob?.isActive == true) return
        // A file in several parts arrives as several posts: one pull after they are in.
        arrivalJob = scope.launch { sleep(ARRIVAL_MS); auto { pullLocked() } }
    }

    /** "Sync now": pulls, then publishes; ignores the backoff and the sections' upload intervals. */
    suspend fun syncNow() {
        failures = 0; blockedUntil = 0
        lock.withLock { guarded { pullInner() } }
        lock.withLock { guarded { publishInner(force = true) } }
    }

    suspend fun pull() = lock.withLock { guarded { pullInner() } }
    suspend fun publish(force: Boolean = false): PublishResult = lock.withLock { guarded { publishInner(force) } ?: PublishResult.Failed }

    private fun clearSent() {
        for (k in kinds) { settings.put(TgSyncKeys.sent(k), ""); if (k != SYNC_KIND) settings.put(TgSyncKeys.stamp(k), "") }
    }

    /** Answers a [DeleteConfirm]: [apply] true applies the held file with no brake, false keeps the library as it is. */
    suspend fun answerConfirm(apply: Boolean) = lock.withLock {
        val c = _status.value.confirm ?: return@withLock
        val (conf, snap) = held.remove(c.deviceId) ?: return@withLock
        if (apply) {
            library.apply(snap, brake = false)
            markApplied(conf.deviceId, conf.sequence)
            setPeerState(conf.deviceId, PeerState.Applied)
            log("Applied the changes of ${conf.deviceName} after confirmation: ${conf.count} songs removed")
        } else {
            seen[conf.deviceId] = seenKey(conf.sequence)
            setPeerState(conf.deviceId, PeerState.Declined)
            log("Kept the library: did not apply the changes of ${conf.deviceName} (${conf.count} songs would have been removed)")
        }
        _status.value = _status.value.copy(confirm = held.values.firstOrNull()?.first)
    }

    /** Deletes every sync file in the channel (they are all posts of this account) and switches sync off here. Other posts stay. */
    suspend fun deleteAll(): Int = lock.withLock {
        val docs = transport.list().filter { parseName(it) != null }
        transport.delete(docs.map { it.messageId })
        clearSent()
        settings.put(TgSyncKeys.APPLIED, "")
        settings.put(TgSyncKeys.PEERS, "")
        seen.clear(); held.clear()
        _status.value = _status.value.copy(peers = emptyList(), confirm = null)
        log("Deleted ${docs.size} sync files from Telegram")
        docs.size
    }

    // ---- runs ----

    private suspend fun auto(block: suspend () -> Unit) {
        if (!enabled || clock() < blockedUntil) return
        lock.withLock { guarded { block() } }
    }

    /** Runs [block], turning failures into a plain status and a backoff. Nothing is written on a failure. */
    private suspend fun <T> guarded(block: suspend () -> T): T? {
        _status.value = _status.value.copy(running = true)
        try {
            val r = block()
            failures = 0; blockedUntil = 0
            return r
        } catch (e: CancellationException) {
            throw e
        } catch (e: SyncUnavailable) {
            val p = when (e.reason) {
                SyncUnavailable.Reason.NotLoggedIn -> SyncProblem.NotLoggedIn
                SyncUnavailable.Reason.NoChannel -> SyncProblem.NoChannel
                SyncUnavailable.Reason.Offline -> SyncProblem.Offline
            }
            if (p == SyncProblem.Offline) backOff(null)
            _status.value = _status.value.copy(problem = p, message = e.message)
            log("Telegram sync: ${e.message}")
        } catch (e: NoPasscode) {
            _status.value = _status.value.copy(problem = SyncProblem.NoPasscode, message = e.message)
        } catch (e: TdError) {
            backOff(e.retryAfter)
            _status.value = _status.value.copy(problem = SyncProblem.Offline, message = "Telegram did not answer: ${e.message}. Trying again later.")
            log("Telegram sync failed: ${e.message}")
        } catch (e: Exception) {
            backOff(null)
            _status.value = _status.value.copy(problem = SyncProblem.Failed, message = "Sync failed: ${e.message ?: e::class.simpleName}")
            log("Telegram sync failed: ${e.message ?: e::class.simpleName}")
        } finally {
            _status.value = _status.value.copy(running = false)
        }
        return null
    }

    private fun backOff(retryAfterSeconds: Int?) {
        failures++
        val wait = retryAfterSeconds?.let { it * 1000L } ?: (BACKOFF_START_MS shl minOf(failures - 1, 6)).coerceAtMost(BACKOFF_MAX_MS)
        blockedUntil = clock() + wait
    }

    private suspend fun pullLocked() = pullInner()
    private suspend fun publishLocked() { publishInner() }

    private fun me() = deviceId().filter { it.isLetterOrDigit() }
    private fun gen() = settings.get(TgSyncKeys.GEN) ?: "0"
    private fun seenKey(seq: Long) = "$seq|${gen()}|$appVersion"
    private fun passcode() = secrets.get(TgSyncKeys.PASSCODE)?.takeIf { it.isNotEmpty() } ?: throw NoPasscode()

    private fun keyFor(salt: ByteArray, rounds: Int): ByteArray {
        val p = passcode()
        return keys.getOrPut(salt.hex() + ":" + rounds) { SyncCrypto.deriveKey(p, salt, rounds) }
    }

    private fun ownSalt(): ByteArray = settings.get(TgSyncKeys.SALT)?.takeIf { it.length == 32 }?.let(::unhex)
        ?: throw NoPasscode()

    /** The channel's files, read once per publish and only when something goes up. */
    private class Listing(private val transport: SyncTransport) {
        private var docs: List<SyncDoc>? = null
        suspend fun get(): List<SyncDoc> = docs ?: transport.list().also { docs = it }
    }

    private suspend fun publishInner(force: Boolean = false): PublishResult {
        if (!enabled) return PublishResult.Off
        passcode()
        val listing = Listing(transport)
        val results = ArrayList<PublishResult>()
        if (!leavesBigFilesToPc()) results += publishFile(SYNC_KIND, SnapshotCodec.encode(library.snapshot().sorted()), listing)
        for (s in sections) results += publishSection(s, force, listing)
        _status.value = _status.value.copy(waitingForWifi = PublishResult.Deferred in results)
        return when {
            PublishResult.Sent in results -> PublishResult.Sent
            PublishResult.Deferred in results -> PublishResult.Deferred
            else -> PublishResult.Unchanged
        }
    }

    private suspend fun publishSection(s: SyncSection, force: Boolean, listing: Listing): PublishResult {
        if (s.heavy && leavesBigFilesToPc()) return PublishResult.Unchanged
        val chat = channel ?: throw SyncUnavailable(SyncUnavailable.Reason.NoChannel, "Choose or create the sync channel first.")
        // The stamp says "unchanged" without building the file, which for sound data is megabytes.
        val stamp = s.stamp()?.let { "$it:${gen()}:$chat" }
        if (stamp != null && settings.get(TgSyncKeys.stamp(s.kind)) == stamp) return PublishResult.Unchanged
        val last = settings.get(TgSyncKeys.last(s.kind))?.toLongOrNull()
        if (!force && last != null && clock() - last < s.minIntervalMs) return PublishResult.Unchanged
        val json = s.build() ?: return PublishResult.Unchanged
        val r = publishFile(s.kind, json, listing)
        if (stamp != null && (r == PublishResult.Sent || r == PublishResult.Unchanged)) settings.put(TgSyncKeys.stamp(s.kind), stamp)
        return r
    }

    private suspend fun publishFile(kind: String, json: JsonObject, listing: Listing): PublishResult {
        val leaks = secretKeysIn(json)
        if (leaks.isNotEmpty()) throw IllegalStateException("the file would hold a secret field (${leaks.first()}); nothing was sent")
        val plain = json.toString().encodeToByteArray()
        val hash = SyncFile.hashOf(plain)
        val chat = channel ?: throw SyncUnavailable(SyncUnavailable.Reason.NoChannel, "Choose or create the sync channel first.")
        val sentKey = "$hash:${gen()}:$chat"
        if (settings.get(TgSyncKeys.sent(kind)) == sentKey) return PublishResult.Unchanged
        val me = me()
        val seq = maxOf((settings.get(TgSyncKeys.SEQ)?.toLongOrNull() ?: 0) + 1, clock())
        val salt = ownSalt()
        val docs = SyncFile.build(plain, keyFor(salt, iterations), salt, format, schema, appVersion, me, deviceName, clock(), seq, maxPart, iterations, kind)
        if (docs.sumOf { it.size.toLong() } > LARGE_BYTES && !unmetered() && !allowMetered) return PublishResult.Deferred
        val before = listing.get()
        val sent = ArrayList<Long>()
        try {
            for ((i, d) in docs.withIndex()) sent += transport.send(SyncFile.fileName(me, seq, i, docs.size, kind), d)
        } catch (e: Exception) {
            // A file with parts missing is of no use; what went up of it is taken down again.
            runCatching { transport.delete(sent) }
            throw e
        }
        // The previous file of this kind goes only now that the new one is confirmed.
        val old = before.filter { d -> parseName(d)?.let { it.device == me && it.kind == kind } == true && d.messageId !in sent }.map { it.messageId }
        if (old.isNotEmpty()) runCatching { transport.delete(old) }.onFailure { log("Telegram sync: the previous file stays for now: ${it.message}") }
        val now = clock()
        settings.put(TgSyncKeys.SEQ, seq.toString())
        settings.put(TgSyncKeys.sent(kind), sentKey)
        settings.put(TgSyncKeys.LAST_PUBLISH, now.toString())
        if (kind != SYNC_KIND) settings.put(TgSyncKeys.last(kind), now.toString())
        _status.value = _status.value.copy(lastPublish = now, problem = null, message = null)
        log("Telegram sync: published this device's ${if (kind == SYNC_KIND) "library" else kind} (${docs.sumOf { it.size } / 1024} KB)")
        return PublishResult.Sent
    }

    /** Where applied sequences and skipped files are kept: by device for the snapshot, "device/kind" for a section. */
    private fun keyOf(device: String, kind: String) = if (kind == SYNC_KIND) device else "$device/$kind"

    private suspend fun pullInner() {
        if (!enabled) return
        passcode()
        val me = me()
        val named = transport.list().mapNotNull { parseName(it) }
        val applied = loadApplied()
        // This device's file was deleted (by "Delete sync data" on another device, or by hand): send it again.
        var resend = false
        for (k in kinds) if (named.none { it.device == me && it.kind == k } && !settings.get(TgSyncKeys.sent(k)).isNullOrEmpty()) {
            settings.put(TgSyncKeys.sent(k), ""); if (k != SYNC_KIND) settings.put(TgSyncKeys.stamp(k), "")
            resend = true
        }
        if (resend) onLocalChange()
        // The snapshot first; kinds this build does not know are passed by.
        val groups = named.filter { it.device != me && it.kind in kinds }.groupBy { it.device to it.kind }.entries.sortedBy { if (it.key.second == SYNC_KIND) 0 else 1 }
        for ((dk, files) in groups) {
            val (device, kind) = dk
            val key = keyOf(device, kind)
            val done = applied[key] ?: 0L
            // The newest whole file; an older one stands in while a part of the newest is missing.
            var incomplete = false
            for ((seq, parts) in files.groupBy { it.seq }.entries.sortedByDescending { it.key }) {
                if (seq <= done || seen[key] == seenKey(seq) || (kind == SYNC_KIND && held[device]?.first?.sequence == seq)) break
                val n = parts.first().parts
                val byPart = parts.filter { it.parts == n }.groupBy { it.part }.mapValues { (_, l) -> l.maxBy { it.doc.messageId } }
                if ((0 until n).any { it !in byPart }) { incomplete = true; continue }
                readAndApply(device, kind, seq, (0 until n).map { byPart.getValue(it).doc })
                incomplete = false
                break
            }
            if (incomplete && kind == SYNC_KIND) setPeerState(device, PeerState.Incomplete)
        }
        val now = clock()
        settings.put(TgSyncKeys.LAST_PULL, now.toString())
        _status.value = _status.value.copy(lastPull = now, problem = null, message = null, confirm = held.values.firstOrNull()?.first)
    }

    private suspend fun readAndApply(device: String, kind: String, seq: Long, docs: List<SyncDoc>) {
        val key = keyOf(device, kind)
        val main = kind == SYNC_KIND
        // Peer states describe the snapshot; a section only logs.
        fun state(s: PeerState) { if (main) setPeerState(device, s) }
        val first = try {
            SyncFile.readPart(transport.read(docs.first()))
        } catch (e: SyncFileError) {
            seen[key] = seenKey(seq); state(PeerState.Damaged)
            log("Telegram sync: a file of another device is damaged: ${e.message}")
            return
        }
        val h = first.header
        if (h.deviceId != device || h.sequence != seq || first.index != 0 || h.parts != docs.size || h.kind != kind) {
            seen[key] = seenKey(seq); state(PeerState.Damaged)
            log("Telegram sync: a file's name does not fit its header; not applied")
            return
        }
        if (main) notePeer(h, PeerState.Applied)
        // Same sync format and database schema; another app version is fine. Otherwise the file stays in the channel for later.
        if (!h.matches(format, schema)) {
            seen[key] = seenKey(seq); state(PeerState.VersionDiffers)
            log("Telegram sync: ${h.deviceName} runs ${h.appVersion} (format ${h.format}, schema ${h.schema}); this device $appVersion. Its changes wait.")
            return
        }
        val obj = try {
            val parts = listOf(first) + docs.drop(1).map { SyncFile.readPart(transport.read(it)) }
            val plain = SyncFile.open(parts, keyFor(h.salt, h.iterations))
            Json.parseToJsonElement(plain.decodeToString()) as JsonObject
        } catch (e: SyncFileError) {
            seen[key] = seenKey(seq)
            state(if (e.kind == SyncFileError.Kind.WrongPasscode) PeerState.WrongPasscode else PeerState.Damaged)
            log("Telegram sync: the file of ${h.deviceName} was not opened: ${e.message}")
            return
        } catch (e: IllegalArgumentException) {
            seen[key] = seenKey(seq); state(PeerState.Damaged)
            log("Telegram sync: the file of ${h.deviceName} is damaged: ${e.message}")
            return
        } catch (e: ClassCastException) {
            seen[key] = seenKey(seq); state(PeerState.Damaged)
            return
        }
        if (!main) {
            val section = sections.first { it.kind == kind }
            val changed = try {
                section.apply(obj)
            } catch (e: IllegalArgumentException) {
                seen[key] = seenKey(seq)
                log("Telegram sync: the $kind file of ${h.deviceName} is damaged: ${e.message}")
                return
            } catch (e: ClassCastException) {
                seen[key] = seenKey(seq)
                return
            }
            markApplied(key, seq)
            // What arrived is not this device's own change: counted as already sent, so two devices never pass the same data back and forth.
            if (changed > 0) channel?.let { c -> section.stamp()?.let { settings.put(TgSyncKeys.stamp(kind), "$it:${gen()}:$c") } }
            if (changed > 0) log("Telegram sync: took $changed $kind changes from ${h.deviceName}")
            return
        }
        val snap = try {
            SnapshotCodec.decode(obj)
        } catch (e: IllegalArgumentException) {
            seen[key] = seenKey(seq); state(PeerState.Damaged)
            log("Telegram sync: the file of ${h.deviceName} is damaged: ${e.message}")
            return
        } catch (e: ClassCastException) {
            seen[key] = seenKey(seq); state(PeerState.Damaged)
            return
        }
        val r = library.removals(snap)
        if (r.count > GUARD_COUNT || r.count * 10L > r.total) {
            val c = DeleteConfirm(device, h.deviceName, seq, r.count, r.total)
            held[device] = c to snap
            setPeerState(device, PeerState.NeedsConfirm)
            log("Telegram sync: ${h.deviceName} would remove ${r.count} of ${r.total} songs; waiting for confirmation")
            return
        }
        // The guard above replaces LAN sync's 2% brake.
        val res = library.apply(snap, brake = false)
        markApplied(device, seq)
        setPeerState(device, PeerState.Applied)
        if (res.songsChanged + res.playlistsChanged > 0) log("Telegram sync: took ${res.songsChanged} song and ${res.playlistsChanged} playlist changes from ${h.deviceName}")
    }

    private fun markApplied(device: String, seq: Long) {
        val m = loadApplied().toMutableMap()
        m[device] = seq
        settings.put(TgSyncKeys.APPLIED, JsonObject(m.mapValues { JsonPrimitive(it.value) }).toString())
    }

    private fun loadApplied(): Map<String, Long> = runCatching {
        (Json.parseToJsonElement(settings.get(TgSyncKeys.APPLIED)?.ifEmpty { null } ?: "{}") as JsonObject)
            .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.longOrNull?.let { k to it } }.toMap()
    }.getOrDefault(emptyMap())

    private fun notePeer(h: SyncHeader, state: PeerState) {
        val p = SyncPeer(h.deviceId, h.deviceName, h.appVersion, h.format, h.schema, h.createdAt, state)
        val list = _status.value.peers.filter { it.id != p.id } + p
        _status.value = _status.value.copy(peers = list)
        savePeers(list)
    }

    private fun setPeerState(device: String, state: PeerState) {
        val list = _status.value.peers.map { if (it.id == device) it.copy(state = state) else it }
        if (list == _status.value.peers) return
        _status.value = _status.value.copy(peers = list)
        savePeers(list)
    }

    private fun savePeers(list: List<SyncPeer>) {
        settings.put(TgSyncKeys.PEERS, buildJsonArray {
            for (p in list) add(buildJsonObject {
                put("id", p.id); put("name", p.name); put("app", p.appVersion); put("format", p.format); put("schema", p.schema)
                put("created", p.createdAt); put("state", p.state.name)
            })
        }.toString())
    }

    private fun loadPeers(): List<SyncPeer> = runCatching {
        (Json.parseToJsonElement(settings.get(TgSyncKeys.PEERS)?.ifEmpty { null } ?: "[]") as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            SyncPeer(
                s("id") ?: return@mapNotNull null, s("name").orEmpty(), s("app").orEmpty(), (o["format"] as? JsonPrimitive)?.intOrNull ?: 0,
                (o["schema"] as? JsonPrimitive)?.longOrNull ?: 0, (o["created"] as? JsonPrimitive)?.longOrNull ?: 0,
                runCatching { PeerState.valueOf(s("state").orEmpty()) }.getOrDefault(PeerState.Applied),
            )
        }
    }.getOrDefault(emptyList())

    private class NoPasscode : Exception("Set the sync passcode on this device first.")

    /** A sync file's name: device, sequence and part. */
    internal data class Named(val doc: SyncDoc, val device: String, val seq: Long, val part: Int, val parts: Int, val kind: String = SYNC_KIND)

    companion object {
        const val MIN_PASSCODE = 8
        const val DEBOUNCE_MS = 10 * 60_000L
        const val ARRIVAL_MS = 5_000L
        const val BACKOFF_START_MS = 60_000L
        const val BACKOFF_MAX_MS = 60 * 60_000L
        /** Above this a file waits for Wi-Fi unless mobile data is allowed. */
        const val LARGE_BYTES = 1024 * 1024L
        /** More than this many songs, or more than 10% of the library, needs a confirmation. */
        const val GUARD_COUNT = 50

        // The kind is letters only and the device letters and digits, so the dashes split the name one way only.
        private val NAME = Regex("""^paperplay-([a-z]+)-([0-9A-Za-z]+)-(\d+)(?:-(\d+)of(\d+))?\.pps$""")

        internal fun parseName(doc: SyncDoc): Named? {
            // Telegram may hand a bot's upload back with its dashes turned into underscores; the name parts never hold either.
            val m = NAME.matchEntire(doc.fileName.replace('_', '-')) ?: return null
            val seq = m.groupValues[3].toLongOrNull() ?: return null
            val parts = m.groupValues[5].toIntOrNull() ?: 1
            val part = (m.groupValues[4].toIntOrNull() ?: 1) - 1
            if (parts < 1 || part !in 0 until parts) return null
            return Named(doc, m.groupValues[2], seq, part, parts, m.groupValues[1])
        }

        /** The same content gives the same bytes, whatever order the maps were filled in. */
        internal fun Snapshot.sorted(): Snapshot = Snapshot(
            LibraryState(
                state.songs.sortedByKey(), state.gone.sortedByKey(),
                state.playlists.sortedByKey().mapValues { it.value.copy(items = it.value.items.sortedByKey()) },
            ),
            extra.sortedByKey(), order.sortedByKey(),
        )

        private fun <V> Map<String, V>.sortedByKey(): Map<String, V> = entries.sortedBy { it.key }.associate { it.key to it.value }
        private fun ByteArray.hex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
