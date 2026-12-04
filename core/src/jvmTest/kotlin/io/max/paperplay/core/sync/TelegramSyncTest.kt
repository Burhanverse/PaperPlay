package io.max.paperplay.core.sync

import io.max.paperplay.core.app.SecretStore
import io.max.paperplay.core.app.Settings
import io.max.paperplay.core.telegram.TdError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The sync channel shared by the fake devices. */
internal class FakeChannel {
    val docs = mutableListOf<Pair<SyncDoc, ByteArray>>()
    var nextId = 1L
    var offline = false
    var missing = false
    var loggedOut = false
    var floodSeconds: Int? = null
    /** Sends that still go through before sends fail. */
    var sendsLeft = Int.MAX_VALUE
    var lists = 0

    fun post(name: String, bytes: ByteArray): Long {
        val id = nextId++
        docs += SyncDoc(id, name, bytes.size.toLong()) to bytes
        return id
    }
}

internal class FakeTransport(private val ch: FakeChannel) : SyncTransport {
    private fun check() {
        if (ch.loggedOut) throw SyncUnavailable(SyncUnavailable.Reason.NotLoggedIn, "Log in to your Telegram account first.")
        if (ch.missing) throw SyncUnavailable(SyncUnavailable.Reason.NoChannel, "The sync channel is gone.")
        if (ch.offline) throw SyncUnavailable(SyncUnavailable.Reason.Offline, "No connection.")
    }
    override suspend fun list(): List<SyncDoc> { ch.lists++; check(); return ch.docs.map { it.first }.sortedByDescending { it.messageId } }
    override suspend fun read(doc: SyncDoc): ByteArray { check(); return ch.docs.first { it.first.messageId == doc.messageId }.second.copyOf() }
    override suspend fun send(fileName: String, bytes: ByteArray): Long {
        check()
        ch.floodSeconds?.let { throw TdError(429, "Too Many Requests: retry after $it") }
        if (ch.sendsLeft-- <= 0) throw SyncUnavailable(SyncUnavailable.Reason.Offline, "Connection lost.")
        return ch.post(fileName, bytes)
    }
    override suspend fun delete(messageIds: List<Long>) { check(); ch.docs.removeAll { it.first.messageId in messageIds } }
    override val arrivals = MutableSharedFlow<Unit>()
}

/** A library that is only its merge state; [apply] is the pure merge, as SnapshotStore does it for rows it has. */
internal class FakeLibrary(var state: LibraryState) : SyncLibrary {
    var applies = 0
    override fun snapshot() = Snapshot(state)
    override fun removals(remote: Snapshot) = Removals(state.songs.keys.count { k -> remote.state.gone[k] != null && k !in state.gone }, state.songs.size)
    override fun apply(remote: Snapshot, brake: Boolean): ApplyResult {
        applies++
        val before = state
        state = mergeLibrary(state, remote.state)
        return ApplyResult(if (before == state) 0 else 1, 0)
    }
}

internal class MapSettings : Settings {
    val map = HashMap<String, String>()
    override fun get(key: String) = map[key]
    override fun put(key: String, value: String) { map[key] = value }
}

internal class MapSecrets : SecretStore {
    val map = HashMap<String, String>()
    override fun get(key: String) = map[key]
    override fun put(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

class TelegramSyncTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ch = FakeChannel()
    private var now = 1_000_000L
    private val gate = Channel<Unit>(Channel.UNLIMITED)
    private val sleeps = mutableListOf<Long>()

    @AfterTest fun stop() = scope.cancel()

    private inner class Dev(
        val id: String, state: LibraryState, val app: String = "1.26.0", schema: Long = 16, format: Int = SYNC_FORMAT,
        passcode: String? = "correct horse", maxPart: Int = SyncFile.MAX_PART, unmetered: Boolean = true,
    ) {
        val lib = FakeLibrary(state)
        val settings = MapSettings().also { it.put(TgSyncKeys.ON, "1"); it.put(TgSyncKeys.CHAT, "-1001") }
        val secrets = MapSecrets()
        val sync = TelegramSync(
            FakeTransport(ch), lib, settings, secrets, scope, { id }, "Device $id", app, schema, { now++ },
            unmetered = { unmetered }, sleep = { sleeps += it; gate.receive() }, iterations = 1000, maxPart = maxPart, format = format,
        )
        init { passcode?.let { sync.setPasscode(it) } }
    }

    private fun song(title: String, at: Long = 10, fav: Boolean = false) = SongSync(title, false, at, fav, at, 0, 0, null)
    private fun lib(vararg ids: String, gone: Map<String, Long> = emptyMap()) = LibraryState(ids.associateWith { song(it) }, gone)
    private fun files() = ch.docs.map { it.first.fileName }

    private class BigSection : SyncSection {
        override val kind = "big"
        override val heavy = true
        override fun build() = kotlinx.serialization.json.JsonObject(mapOf("v" to kotlinx.serialization.json.JsonPrimitive(1)))
        override fun apply(data: kotlinx.serialization.json.JsonObject) = 0
    }

    @Test fun aPhoneLinkedToAPcLeavesTheBigFilesToIt() = runBlocking {
        var linked = true
        val settings = MapSettings().also { it.put(TgSyncKeys.ON, "1"); it.put(TgSyncKeys.CHAT, "-1001") }
        val sync = TelegramSync(
            FakeTransport(ch), FakeLibrary(lib("s1")), settings, MapSecrets(), scope, { "p" }, "Phone", "1.26.0", 16, { now++ },
            sleep = { sleeps += it; gate.receive() }, iterations = 1000, sections = listOf(BigSection()), leavesBigFilesToPc = { linked },
        )
        sync.setPasscode("correct horse")
        sync.publish()
        assertTrue(files().isEmpty(), "nothing goes up while a PC is linked: ${files()}")
        linked = false
        sync.publish()
        assertEquals(2, files().size, "the library and the big file go up alone: ${files()}")
    }

    @Test fun twoDevicesConverge() = runBlocking {
        val a = Dev("a", LibraryState(mapOf("s1" to SongSync("one", false, 5, true, 9, 0, 0, null))))
        val b = Dev("b", LibraryState(mapOf("s1" to song("uno", 7), "s2" to song("two"))))
        a.sync.publish(); b.sync.publish()
        a.sync.pull(); b.sync.pull()
        assertEquals(a.lib.state, b.lib.state)
        assertEquals(setOf("s1", "s2"), a.lib.state.songs.keys)
        assertEquals("uno", a.lib.state.songs.getValue("s1").title)
        assertTrue(a.lib.state.songs.getValue("s1").favorite)
    }

    @Test fun threeDevicesConvergeInAnyOrder() = runBlocking {
        val a = Dev("a", lib("x1"))
        val b = Dev("b", lib("y1", gone = mapOf("x9" to 50L)))
        // Large enough that one deletion stays under the 10% guard.
        val c = Dev("c", lib("z1", "x9", *(1..20).map { "c$it" }.toTypedArray()))
        for (round in 0 until 2) {
            for (d in listOf(c, a, b)) d.sync.publish()
            for (d in listOf(b, c, a)) d.sync.pull()
        }
        assertEquals(a.lib.state, b.lib.state)
        assertEquals(b.lib.state, c.lib.state)
        assertEquals(setOf("x1", "y1", "z1") + (1..20).map { "c$it" }, a.lib.state.songs.keys)
    }

    @Test fun ownFilesAreIgnored() = runBlocking {
        val a = Dev("a", lib("s1"))
        a.sync.publish()
        a.sync.pull()
        assertEquals(0, a.lib.applies)
        assertTrue(a.sync.status.value.peers.isEmpty())
    }

    @Test fun anUnchangedLibraryIsNotSentAgain() = runBlocking {
        val a = Dev("a", lib("s1"))
        assertEquals(PublishResult.Sent, a.sync.publish())
        assertEquals(PublishResult.Unchanged, a.sync.publish())
        assertEquals(1, ch.docs.size)
    }

    @Test fun aNewFileReplacesTheOldOnlyOnceItIsSent() = runBlocking {
        val a = Dev("a", lib("s1"))
        val b = Dev("b", lib())
        a.sync.publish()
        val first = ch.docs.single().first
        a.lib.state = lib("s1", "s2")
        // The upload breaks: the old file stays, nothing half sent is left.
        ch.sendsLeft = 0
        a.sync.publish()
        assertEquals(listOf(first), ch.docs.map { it.first })
        ch.sendsLeft = Int.MAX_VALUE
        a.sync.syncNow()
        assertEquals(1, ch.docs.size)
        assertTrue(ch.docs.single().first.messageId != first.messageId)
        b.sync.pull()
        assertEquals(setOf("s1", "s2"), b.lib.state.songs.keys)
    }

    @Test fun aFileInPartsWithAPartMissingWaitsAndAnOlderOneStandsIn() = runBlocking {
        val big = (1..400).associate { "s$it" to song("A rather long title number $it that does not repeat " + "x".repeat(it % 37)) }
        val a = Dev("a", LibraryState(big), maxPart = 2048)
        val b = Dev("b", lib())
        a.sync.publish()
        val v1 = ch.docs.toList()
        assertTrue(v1.size > 1)
        a.lib.state = LibraryState(big + ("new" to song("new")))
        a.sync.publish()
        val v2 = ch.docs.toList()
        // Lost: one part of the new file. Out of order: the old file shows up again, after the new one.
        val lost = v2[1]
        ch.docs.remove(lost)
        for ((d, bytes) in v1) ch.post(d.fileName, bytes)
        b.sync.pull()
        assertEquals(big.keys, b.lib.state.songs.keys)
        // The lost part arrives (late, and twice).
        ch.post(lost.first.fileName, lost.second); ch.post(lost.first.fileName, lost.second)
        b.sync.pull()
        assertTrue("new" in b.lib.state.songs)
        // The older file showing up again changes nothing.
        val applies = b.lib.applies
        b.sync.pull()
        assertEquals(applies, b.lib.applies)
    }

    @Test fun aDuplicateOrOlderFileIsNotAppliedAgain() = runBlocking {
        val a = Dev("a", lib("s1"))
        val b = Dev("b", lib())
        a.sync.publish()
        val old = ch.docs.single()
        a.lib.state = lib("s1", "s2")
        a.sync.publish()
        b.sync.pull()
        assertEquals(1, b.lib.applies)
        ch.post(old.first.fileName, old.second)
        ch.post(ch.docs.first().first.fileName, ch.docs.first().second)
        b.sync.pull()
        assertEquals(1, b.lib.applies)
        assertEquals(setOf("s1", "s2"), b.lib.state.songs.keys)
    }

    @Test fun anotherAppVersionStillSyncs() = runBlocking {
        val a = Dev("a", lib("s1"), app = "1.26.1")
        val b = Dev("b", lib())
        a.sync.publish()
        b.sync.pull()
        assertEquals(1, b.lib.applies)
        assertEquals(PeerState.Applied, b.sync.status.value.peers.single().state)
    }

    @Test fun anotherFormatOrSchemaIsKeptButNotApplied() = runBlocking {
        for (other in listOf(Triple("1.26.0", 17L, SYNC_FORMAT), Triple("1.26.0", 16L, SYNC_FORMAT + 1))) {
            ch.docs.clear()
            val a = Dev("a", lib("s1"), app = other.first, schema = other.second, format = other.third)
            val b = Dev("b", lib())
            a.sync.publish()
            b.sync.pull()
            assertEquals(0, b.lib.applies, "$other")
            assertEquals(1, ch.docs.size)
            val peer = b.sync.status.value.peers.single()
            assertEquals(PeerState.VersionDiffers, peer.state)
            assertEquals(other.first, peer.appVersion)
        }
    }

    @Test fun aWrongPasscodeChangesNothingUntilTheRightOneIsSet() = runBlocking {
        val a = Dev("a", lib("s1"))
        val b = Dev("b", lib("s2"), passcode = "something else")
        a.sync.publish()
        b.sync.pull()
        assertEquals(lib("s2"), b.lib.state)
        assertEquals(PeerState.WrongPasscode, b.sync.status.value.peers.single().state)
        b.sync.setPasscode("correct horse")
        b.sync.pull()
        assertEquals(setOf("s1", "s2"), b.lib.state.songs.keys)
    }

    @Test fun aPasscodeChangeSendsTheFileAgain() = runBlocking {
        val a = Dev("a", lib("s1"))
        val b = Dev("b", lib())
        a.sync.publish()
        a.sync.setPasscode("new passcode 2")
        assertEquals(PublishResult.Sent, a.sync.publish())
        b.sync.pull()
        assertEquals(PeerState.WrongPasscode, b.sync.status.value.peers.single().state)
        b.sync.setPasscode("new passcode 2")
        b.sync.pull()
        assertEquals(setOf("s1"), b.lib.state.songs.keys)
    }

    @Test fun noPasscodeSendsNothing() = runBlocking {
        val a = Dev("a", lib("s1"), passcode = null)
        a.sync.publish()
        assertTrue(ch.docs.isEmpty())
        assertEquals(SyncProblem.NoPasscode, a.sync.status.value.problem)
    }

    private fun manyWithGone(n: Int, goneCount: Int): Pair<LibraryState, LibraryState> {
        val ids = (1..n).map { "s$it" }.toTypedArray()
        return lib(*ids) to lib(gone = ids.take(goneCount).associateWith { 100L })
    }

    @Test fun aMassDeletionWaitsForConfirmation() = runBlocking {
        val (mine, theirs) = manyWithGone(100, 20)
        val a = Dev("a", theirs)
        val b = Dev("b", mine)
        a.sync.publish()
        b.sync.pull()
        assertEquals(100, b.lib.state.songs.size)
        val c = b.sync.status.value.confirm!!
        assertEquals(20, c.count); assertEquals("Device a", c.deviceName)
        // Asked once: another pull does not read it again.
        b.sync.pull()
        assertEquals(0, b.lib.applies)
        b.sync.answerConfirm(true)
        assertEquals(80, b.lib.state.songs.size)
        assertNull(b.sync.status.value.confirm)
    }

    @Test fun aDeclinedMassDeletionKeepsTheLibrary() = runBlocking {
        val (mine, theirs) = manyWithGone(1000, 60)
        val a = Dev("a", theirs)
        val b = Dev("b", mine)
        a.sync.publish()
        b.sync.pull()
        assertEquals(60, b.sync.status.value.confirm?.count)
        b.sync.answerConfirm(false)
        b.sync.pull()
        assertEquals(1000, b.lib.state.songs.size)
        assertEquals(PeerState.Declined, b.sync.status.value.peers.single().state)
        assertNull(b.sync.status.value.confirm)
    }

    @Test fun aSmallDeletionIsAppliedWithoutAsking() = runBlocking {
        // 8 of 100: more than LAN sync's 2% brake, within the 10% guard.
        val (mine, theirs) = manyWithGone(100, 8)
        val a = Dev("a", theirs)
        val b = Dev("b", mine)
        a.sync.publish()
        b.sync.pull()
        assertNull(b.sync.status.value.confirm)
        assertEquals(92, b.lib.state.songs.size)
    }

    @Test fun offlineBacksOffAndWritesNothing() = runBlocking {
        val a = Dev("a", lib("s1"))
        ch.offline = true
        val before = HashMap(a.settings.map)
        a.sync.pull()
        a.sync.publish()
        assertEquals(SyncProblem.Offline, a.sync.status.value.problem)
        assertEquals(before, a.settings.map)
        // Automatic triggers wait out the backoff.
        ch.offline = false
        val lists = ch.lists
        a.sync.onForeground(true)
        Thread.sleep(200)
        assertEquals(lists, ch.lists)
        now += TelegramSync.BACKOFF_MAX_MS
        a.sync.onForeground(true)
        withTimeout(5_000) { while (ch.lists == lists) kotlinx.coroutines.delay(10) }
        assertTrue(ch.lists > lists)
    }

    @Test fun floodWaitLeavesNoHalfFileAndWaitsAsTold() = runBlocking {
        val a = Dev("a", lib("s1"))
        ch.floodSeconds = 600
        assertEquals(PublishResult.Failed, a.sync.publish())
        assertTrue(ch.docs.isEmpty())
        assertEquals(SyncProblem.Offline, a.sync.status.value.problem)
        ch.floodSeconds = null
        val lists = ch.lists
        a.sync.onForeground(true)
        Thread.sleep(200)
        assertEquals(lists, ch.lists)
        a.sync.syncNow()
        assertEquals(1, ch.docs.size)
    }

    @Test fun aMissingChannelOrLoginIsSaidPlainly() = runBlocking {
        val a = Dev("a", lib("s1"))
        ch.missing = true
        a.sync.pull()
        assertEquals(SyncProblem.NoChannel, a.sync.status.value.problem)
        ch.missing = false; ch.loggedOut = true
        a.sync.pull()
        assertEquals(SyncProblem.NotLoggedIn, a.sync.status.value.problem)
    }

    @Test fun changesAreGatheredIntoOnePublish() = runBlocking {
        val a = Dev("a", lib("s1"))
        repeat(3) { a.sync.onLocalChange() }
        withTimeout(5_000) { while (sleeps.isEmpty()) kotlinx.coroutines.delay(5) }
        Thread.sleep(100)
        assertEquals(listOf(TelegramSync.DEBOUNCE_MS), sleeps)
        assertTrue(ch.docs.isEmpty())
        gate.send(Unit)
        withTimeout(5_000) { while (ch.docs.isEmpty()) kotlinx.coroutines.delay(5) }
        assertEquals(1, ch.docs.size)
    }

    @Test fun aLargeFileWaitsForWifiUnlessAllowed() = runBlocking {
        // Random titles do not compress: about 1.6 MB packed.
        val r = kotlin.random.Random(2)
        val big = (1..4000).associate { "s$it" to song(r.nextBytes(400).joinToString("") { b -> "%02x".format(b) }) }
        val a = Dev("a", LibraryState(big), unmetered = false)
        assertEquals(PublishResult.Deferred, a.sync.publish())
        assertTrue(a.sync.status.value.waitingForWifi)
        assertTrue(ch.docs.isEmpty())
        a.sync.setAllowMetered(true)
        assertEquals(PublishResult.Sent, a.sync.publish())
    }

    @Test fun deletingSyncDataLeavesOtherPosts() = runBlocking {
        val a = Dev("a", lib("s1"))
        val b = Dev("b", lib("s2"))
        a.sync.publish(); b.sync.publish()
        ch.post("song.mp3", ByteArray(3))
        assertEquals(2, a.sync.deleteAll())
        assertEquals(listOf("song.mp3"), files())
    }

    @Test fun aDeletedOwnFileIsSentAgain() = runBlocking {
        val a = Dev("a", lib("s1"))
        a.sync.publish()
        ch.docs.clear()
        assertEquals(PublishResult.Unchanged, a.sync.publish())
        a.sync.pull()
        a.sync.publish()
        assertEquals(1, ch.docs.size)
    }

    @Test fun fileNamesParse() {
        val n = TelegramSync.parseName(SyncDoc(1, SyncFile.fileName("abc123", 42, 1, 3), 0))!!
        assertEquals("abc123", n.device); assertEquals(42L, n.seq); assertEquals(1, n.part); assertEquals(3, n.parts)
        assertEquals(0, TelegramSync.parseName(SyncDoc(1, SyncFile.fileName("abc", 7, 0, 1), 0))!!.part)
        assertNull(TelegramSync.parseName(SyncDoc(1, "song.mp3", 0)))
        assertNull(TelegramSync.parseName(SyncDoc(1, "paperplay-sync-abc-7-4of3.pps", 0)))
        assertEquals("abc", TelegramSync.parseName(SyncDoc(1, "paperplay_listens_abc_7.pps", 0))?.device)
    }

    @Test fun theSyncChannelIsNeverOfferedForIndexing() {
        assertTrue(looksLikeSyncChannel(SYNC_CHANNEL_TITLE, true))
        assertFalse(looksLikeSyncChannel(SYNC_CHANNEL_TITLE, false))
        assertFalse(looksLikeSyncChannel("My music", true))
    }
}
