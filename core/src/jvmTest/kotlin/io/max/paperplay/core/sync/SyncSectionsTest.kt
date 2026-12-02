package io.max.paperplay.core.sync

import io.max.paperplay.core.app.LibraryRepository
import io.max.paperplay.core.db.LibraryDatabase
import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.core.library.LibraryRepo
import io.max.paperplay.core.recs.AudioFeatureStore
import io.max.paperplay.core.recs.FeatureRow
import io.max.paperplay.core.recs.featureUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The kinds of data that travel in their own files beside the library snapshot. */
class SyncSectionsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ch = FakeChannel()
    private var now = 1_000_000L

    @AfterTest fun stop() = scope.cancel()

    /** Counts builds, so a test can see that an unchanged stamp skips building the file. */
    private class Counting(val inner: SyncSection) : SyncSection by inner {
        var builds = 0
        override fun build(): JsonObject? { builds++; return inner.build() }
    }

    private inner class Dev(val id: String, format: Int = SYNC_FORMAT, unmetered: Boolean = true, fv: Int = 1) {
        val driver = libraryDriver()
        val library = LibraryRepository(LibraryRepo(LibraryDatabase(driver)) { now }) { now }.also { it.setPref("device_id", id) }
        val listens = Counting(ListenSection(library) { library.pref("device_id") })
        /** [fv] 0: cannot measure, like the desktop. */
        val features = AudioFeatureStore(driver, scope, clock = { now }, featureVersionOverride = fv)
        var taken = 0
        val sound = Counting(SoundSection(features, library, { songIds() }) { taken++ })
        val lib = FakeLibrary(LibraryState(emptyMap()))
        val prefs = HashMap<String, String>()
        var prefsApplied = 0
        val settings = MapSettings().also { it.put(TgSyncKeys.ON, "1"); it.put(TgSyncKeys.CHAT, "-1001") }
        val prefsSection = PrefsSection(prefs::get, { k, v -> prefs[k] = v }, settings, { now }) { prefsApplied++ }
        val sync = TelegramSync(
            FakeTransport(ch), lib, settings, MapSecrets(), scope, { id }, "Device $id", "1.26.0", 16, { now++ },
            unmetered = { unmetered }, sleep = { }, iterations = 1000, format = format, sections = listOf(listens, sound, prefsSection),
        ).also { it.setPasscode("correct horse") }

        fun listen(origin: String, day: String, key: String, ms: Long, plays: Long) = library.repo.addListen(origin, day, key, ms, plays)
        fun rows() = library.repo.db.miscQueries.listenRows(null).executeAsList().associate { Triple(it.origin, it.day, it.track_key) to (it.ms to it.plays) }
        fun day(d: String) = library.repo.listenPerDay()[d] ?: 0L

        fun song(uid: String, msg: Long) = driver.execute(
            null,
            "INSERT INTO songs (chat_id, message_id, unique_id, remote_id, title, artist, size, mime, file_name, date) " +
                "VALUES (-1000000000001, $msg, '$uid', 'r$msg', 'Song $msg', 'Art', 10, 'audio/flac', 'f.flac', 5)", 0,
        )
        fun songIds(): Set<String> = driver.executeQuery(null, "SELECT unique_id FROM songs", { c ->
            val out = HashSet<String>(); while (c.next().value) out += c.getString(0)!!; app.cash.sqldelight.db.QueryResult.Value(out)
        }, 0).value
        /** As the analyser stores a measured song. */
        fun measure(uid: String, version: Int, v: FloatArray, at: Long) = driver.execute(
            null, "INSERT OR REPLACE INTO audio_features (unique_id, version, v, measured_at) VALUES (?, ?, ?, ?)", 4,
        ) { bindString(0, uid); bindLong(1, version.toLong()); bindString(2, AudioFeatureStore.encode(v)); bindLong(3, at) }
    }

    private fun kinds() = ch.docs.mapNotNull { TelegramSync.parseName(it.first)?.kind }.sorted()

    // ---- listening time ----

    @Test fun listenCodecRoundTripsAndIsStable() {
        val rows = listOf(
            ListenRow("b", "2026-12-01", "s2", 5_000, 1), ListenRow("a", "2026-12-02", "s1", 60_000, 2),
            ListenRow("a", "2026-12-01", "s9", 1, 0), ListenRow("a", "2026-12-01", "s1", 200, 0),
        )
        val json = ListenCodec.encode(rows)
        assertEquals(rows.toSet(), ListenCodec.decode(json).toSet())
        assertEquals(json.toString(), ListenCodec.encode(rows.reversed()).toString())
        // A newer layout is read as nothing instead of as damaged data.
        assertTrue(ListenCodec.decode(JsonObject(mapOf("v" to JsonPrimitive(ListenCodec.VERSION + 1)))).isEmpty())
        assertTrue(secretKeysIn(json).isEmpty())
    }

    @Test fun listenMergeTakesTheLargerValueAndNeverOwnRows() {
        val local = mapOf(Triple("b", "d1", "s1") to (100L to 2L), Triple("me", "d1", "s1") to (10L to 0L))
        val remote = listOf(
            ListenRow("b", "d1", "s1", 100, 2), // same: nothing
            ListenRow("b", "d1", "s1", 50, 3), // more plays, less time: taken (the database keeps the larger of each)
            ListenRow("me", "d1", "s1", 999, 9), // this device's own row: never
            ListenRow("self", "d1", "s1", 999, 9), // rows from before device ids: never
            ListenRow("c", "d2", "s4", 7, 0), // new: taken
        )
        assertEquals(listOf(remote[1], remote[4]), listenUpdates(local, remote, "me"))
    }

    @Test fun twoDevicesShareListeningTimeWithoutCountingTwice() = runBlocking {
        val a = Dev("a")
        val b = Dev("b")
        a.listen("a", "2026-12-01", "s1", 60_000, 1)
        b.listen("b", "2026-12-01", "s1", 30_000, 1)
        b.listen("b", "2026-12-02", "s2", 10_000, 0)
        // b claims more for a's own row than a has: a's own rows are never replaced.
        b.listen("a", "2026-12-01", "s1", 90_000, 5)
        repeat(2) {
            for (d in listOf(a, b)) d.sync.publish()
            for (d in listOf(a, b)) d.sync.pull()
        }
        assertEquals(90_000L, a.day("2026-12-01"))
        assertEquals(10_000L, a.day("2026-12-02"))
        assertEquals(60_000L to 1L, a.rows()[Triple("a", "2026-12-01", "s1")])
        // b takes a's real value only where it is larger, so b keeps 90 s for it (the larger value wins, as on LAN).
        assertEquals(90_000L to 5L, b.rows()[Triple("a", "2026-12-01", "s1")])
        assertEquals(listOf("listens", "listens", "sync", "sync"), kinds())
    }

    @Test fun unchangedListeningTimeIsNotBuiltOrSentAgain() = runBlocking {
        val a = Dev("a")
        a.listen("a", "2026-12-01", "s1", 60_000, 1)
        assertEquals(PublishResult.Sent, a.sync.publish())
        val docs = ch.docs.size
        val builds = a.listens.builds
        assertEquals(PublishResult.Unchanged, a.sync.publish())
        assertEquals(docs, ch.docs.size)
        assertEquals(builds, a.listens.builds)
        a.listen("a", "2026-12-01", "s1", 1_000, 0)
        assertEquals(PublishResult.Sent, a.sync.publish())
        // The new listens file replaced the old one; the library file stayed.
        assertEquals(listOf("listens", "sync"), kinds())
    }

    @Test fun aDeletedListensFileIsSentAgain() = runBlocking {
        val a = Dev("a")
        a.listen("a", "2026-12-01", "s1", 60_000, 1)
        a.sync.publish()
        ch.docs.removeAll { TelegramSync.parseName(it.first)?.kind == "listens" }
        a.sync.pull()
        a.sync.publish()
        assertEquals(listOf("listens", "sync"), kinds())
    }

    @Test fun anotherFormatsSectionIsNotApplied() = runBlocking {
        val a = Dev("a", format = SYNC_FORMAT + 1)
        val b = Dev("b")
        a.listen("a", "2026-12-01", "s1", 60_000, 1)
        a.sync.publish()
        b.sync.pull()
        assertEquals(0L, b.day("2026-12-01"))
    }

    @Test fun aLargeSectionWaitsForWifiAndTheLibraryStillGoes() = runBlocking {
        val a = Dev("a", unmetered = false)
        val r = kotlin.random.Random(3)
        a.library.batch(soft = false) {
            for (i in 0 until 70_000) a.listen("a", "2026-${(i % 12) + 1}-${(i % 28) + 1}", r.nextBytes(16).joinToString("") { "%02x".format(it) }, r.nextLong(1, 1L shl 40), 1)
        }
        assertEquals(PublishResult.Sent, a.sync.publish())
        assertEquals(listOf("sync"), kinds())
        assertTrue(a.sync.status.value.waitingForWifi)
        a.sync.setAllowMetered(true)
        a.sync.publish()
        assertEquals(listOf("listens", "sync"), kinds())
        assertFalse(a.sync.status.value.waitingForWifi)
    }

    // ---- sound data ----

    private fun vec(seed: Int) = FloatArray(45) { i -> (seed * 31 + i) * 0.37f - 7.5f }

    @Test fun soundCodecRoundTripsExactly() {
        val rows = listOf(
            FeatureRow("b", 1, floatArrayOf(-0.0f, 1e-30f, Float.MAX_VALUE, 123.456f, -98.7f), 5),
            FeatureRow("a", 1, vec(2), 9),
        )
        val json = SoundCodec.encode(1, rows)
        assertEquals(rows.sortedBy { it.uid }, SoundCodec.decode(json))
        assertEquals(json.toString(), SoundCodec.encode(1, rows.reversed()).toString())
        assertTrue(SoundCodec.decode(JsonObject(mapOf("v" to JsonPrimitive(SoundCodec.VERSION + 1)))).isEmpty())
        assertTrue(secretKeysIn(json).isEmpty())
        // About 300 bytes a song before compression: 45 floats as raw bytes, not as text.
        assertTrue(json.toString().length < 2 * 330)
    }

    @Test fun soundMergeRules() {
        val have = setOf("a", "b", "c", "d")
        val local = mapOf("a" to (1 to 100L), "b" to (1 to 100L), "c" to (2 to 100L))
        fun r(uid: String, version: Int, at: Long) = FeatureRow(uid, version, vec(uid.length), at)
        // A device that measures (layout 1): only layout 1; later measurement wins, a tie keeps its own; a vector of another layout here
        // counts as none; songs it does not have are skipped; a measured vector wins over none.
        assertEquals(
            listOf("b", "c", "d"),
            featureUpdates(local, listOf(r("a", 1, 100), r("b", 1, 101), r("c", 1, 50), r("d", 1, 1), r("x", 1, 999), r("a", 2, 999)), have, 1).map { it.uid },
        )
        // A device that cannot measure (0): any layout, a newer layout over an older one, never an older over a newer.
        assertEquals(
            listOf("a", "d"),
            featureUpdates(local, listOf(r("a", 2, 1), r("c", 1, 999), r("d", 3, 1)), have, 0).map { it.uid },
        )
        // Applying the same file again takes nothing.
        val after = local + mapOf("b" to (1 to 101L), "d" to (1 to 1L))
        assertTrue(featureUpdates(after, listOf(r("b", 1, 101), r("d", 1, 1)), have, 1).isEmpty())
    }

    @Test fun thePcGetsThePhonesSoundDataForItsOwnSongs() = runBlocking {
        val phone = Dev("phone", fv = 1)
        val pc = Dev("pc", fv = 0)
        for ((i, s) in listOf("s1", "s2", "s3").withIndex()) phone.song(s, i + 1L)
        for ((i, s) in listOf("s1", "s2").withIndex()) pc.song(s, i + 1L)
        phone.measure("s1", 1, vec(1), 10); phone.measure("s2", 1, vec(2), 11); phone.measure("s3", 1, vec(3), 12)
        phone.sync.publish(); pc.sync.publish()
        pc.sync.pull(); phone.sync.pull()
        val got = pc.features.allForCurrentVersion()
        assertEquals(setOf("s1", "s2"), got.keys)
        assertTrue(vec(2).contentEquals(got.getValue("s2")))
        assertEquals(1, pc.taken)
        // The PC cannot measure, so it sends no sound file of its own.
        assertEquals(listOf("sound", "sync", "sync"), kinds().filter { it != "listens" })
        assertEquals(0, phone.taken)
    }

    @Test fun soundDataGoesUpOnlyWhenChangedAndAtMostEverySixHours() = runBlocking {
        val phone = Dev("phone")
        phone.song("s1", 1); phone.song("s2", 2)
        phone.measure("s1", 1, vec(1), 10)
        phone.sync.publish()
        val sent = ch.docs.single { TelegramSync.parseName(it.first)!!.kind == "sound" }.first
        val builds = phone.sound.builds
        // Unchanged: not built, not sent.
        assertEquals(PublishResult.Unchanged, phone.sync.publish())
        assertEquals(builds, phone.sound.builds)
        // A new vector waits for the interval on an automatic publish; Sync now does not wait.
        phone.measure("s2", 1, vec(2), 20)
        phone.sync.publish()
        assertEquals(sent, ch.docs.single { TelegramSync.parseName(it.first)!!.kind == "sound" }.first)
        now += 6 * 60 * 60_000L
        phone.sync.publish()
        val second = ch.docs.single { TelegramSync.parseName(it.first)!!.kind == "sound" }.first
        assertTrue(second.messageId != sent.messageId)
        phone.measure("s2", 1, vec(3), 30)
        phone.sync.syncNow()
        assertTrue(ch.docs.single { TelegramSync.parseName(it.first)!!.kind == "sound" }.first.messageId != second.messageId)
    }

    @Test fun anotherLayoutIsNotAppliedOnADeviceThatMeasures() = runBlocking {
        val a = Dev("a", fv = 1)
        val b = Dev("b", fv = 2)
        a.song("s1", 1); b.song("s1", 1)
        a.measure("s1", 1, vec(1), 10)
        a.sync.publish()
        b.sync.pull()
        assertTrue(b.features.allForCurrentVersion().isEmpty())
        assertEquals(0, b.taken)
    }

    @Test fun theDesktopNeverMixesTwoLayouts() {
        val pc = Dev("pc", fv = 0)
        pc.measure("s1", 1, vec(1), 10)
        pc.measure("s2", 2, vec(2), 10)
        assertEquals(setOf("s2"), pc.features.allForCurrentVersion().keys)
    }

    // ---- settings ----

    @Test fun theSettingsListHoldsNoSecretOrDeviceSetting() {
        val words = listOf("path", "dir", "folder", "output", "eq", "device", "width", "window", "token", "session", "name", "photo", "image",
            "usb", "pc_", "dac", "volume", "cache", "lan", "bot", "account", "sidebar", "nav", "desktop")
        for (k in SyncedPrefs.KEYS.keys) assertTrue(words.none { k.contains(it) }, "$k looks device-specific")
        assertTrue(SyncedPrefs.KEYS.values.all { it.isNotBlank() })
        val m = SyncedPrefs.KEYS.keys.associateWith { "x" }
        val json = PrefsSection(m::get, { _, _ -> }, MapSettings(), { 1L }).build()!!
        assertTrue(secretKeysIn(json).isEmpty())
        assertEquals(SyncedPrefs.KEYS.keys, PrefsSection.decode(json).keys)
    }

    @Test fun prefsDecodeDropsUnknownKeysAndLongValues() {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"v":1,"p":{"theme_mode":["dark",5],"pc_output":["Speakers",9],"song_sort":["${"x".repeat(SyncedPrefs.MAX_VALUE + 1)}",3]}}""",
        ) as JsonObject
        assertEquals(mapOf("theme_mode" to ("dark" to 5L)), PrefsSection.decode(o))
        assertTrue(PrefsSection.decode(JsonObject(mapOf("v" to JsonPrimitive(PrefsSection.VERSION + 1)))).isEmpty())
    }

    @Test fun theLaterSettingChangeWinsAndOldChoicesAreNotOverwritten() = runBlocking {
        val a = Dev("a")
        val b = Dev("b")
        a.prefs["theme_mode"] = "dark"; a.prefs["icon_set"] = "tabler"; a.prefs["pc_output"] = "Speakers"
        b.prefs["theme_mode"] = "light"
        suspend fun round() { for (d in listOf(a, b)) d.sync.publish(); for (d in listOf(a, b)) d.sync.pull() }
        round()
        // Both were set before sync looked: neither overwrites the other. A setting never chosen fills in; others never travel.
        assertEquals("dark", a.prefs["theme_mode"]); assertEquals("light", b.prefs["theme_mode"])
        assertEquals("tabler", b.prefs["icon_set"])
        assertNull(b.prefs["pc_output"])
        // A change made on the screen wins on the other device.
        now += 1_000
        b.prefs["theme_mode"] = "system"; b.prefsSection.noteChanged("theme_mode")
        round()
        assertEquals("system", a.prefs["theme_mode"])
        assertEquals(1, b.prefsApplied)
        // A change noticed only when the file is built counts as well.
        now += 1_000
        a.prefs["theme_mode"] = "light"
        round()
        assertEquals("light", b.prefs["theme_mode"]); assertEquals("light", a.prefs["theme_mode"])
        // b sends the value it took once more (a small file); after that nothing goes up again and nothing is applied again.
        round()
        val files = ch.docs.map { it.first.messageId }
        val applied = a.prefsApplied to b.prefsApplied
        round()
        assertEquals(files, ch.docs.map { it.first.messageId })
        assertEquals(applied, a.prefsApplied to b.prefsApplied)
    }

    // ---- what builds without a kind see ----

    /** The file name rule of builds before the other kinds (1.26.x, commit 9bfdbbe4). */
    private val oldName = Regex("""^paperplay-sync-([0-9A-Za-z]+)-(\d+)(?:-(\d+)of(\d+))?\.pps$""")

    @Test fun olderBuildsPassOtherKindsByAndStillReadTheLibraryFile() = runBlocking {
        val a = Dev("a")
        a.listen("a", "2026-12-01", "s1", 60_000, 1)
        a.sync.publish()
        val byKind = ch.docs.associate { TelegramSync.parseName(it.first)!!.kind to it }
        assertTrue(oldName.matches(byKind.getValue("sync").first.fileName))
        assertFalse(oldName.matches(byKind.getValue("listens").first.fileName))
        // The library file's header is the one older builds write: no kind in it.
        val h = SyncFile.readPart(byKind.getValue("sync").second).header
        assertFalse(h.toJson().contains("\"kind\""))
        assertEquals(SYNC_KIND, h.kind)
        assertEquals("listens", SyncFile.readPart(byKind.getValue("listens").second).header.kind)
        // A header older builds wrote reads as the library kind.
        assertEquals(SYNC_KIND, SyncHeader.parse(h.toJson()).kind)
    }

    @Test fun kindsParseFromNames() {
        val n = TelegramSync.parseName(SyncDoc(1, SyncFile.fileName("abc123", 42, 1, 3, "listens"), 0))!!
        assertEquals("listens", n.kind); assertEquals("abc123", n.device); assertEquals(42L, n.seq); assertEquals(1, n.part)
        assertEquals(SYNC_KIND, TelegramSync.parseName(SyncDoc(1, SyncFile.fileName("abc", 7, 0, 1), 0))!!.kind)
        assertNull(TelegramSync.parseName(SyncDoc(1, "paperplay-Listens-abc-7.pps", 0)))
    }

    @Test fun aRenamedFileIsNotReadAsAnotherKind() = runBlocking {
        val a = Dev("a")
        val b = Dev("b")
        a.listen("a", "2026-12-01", "s1", 60_000, 1)
        a.sync.publish()
        // The listens file posted under the library name: its header says otherwise, so nothing is applied.
        val (doc, bytes) = ch.docs.first { TelegramSync.parseName(it.first)!!.kind == "listens" }
        ch.docs.clear()
        ch.post(doc.fileName.replace("paperplay-listens-", "paperplay-sync-"), bytes)
        b.sync.pull()
        assertEquals(0, b.lib.applies)
    }
}
