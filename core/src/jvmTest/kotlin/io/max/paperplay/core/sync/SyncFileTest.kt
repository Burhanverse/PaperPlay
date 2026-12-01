package io.max.paperplay.core.sync

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SyncFileTest {
    private val salt = ByteArray(16) { it.toByte() }
    // Few rounds keep the tests fast; the file records the count it was made with.
    private val key = SyncCrypto.deriveKey("correct horse", salt, 1000)

    private fun snapshot() = Snapshot(
        LibraryState(
            songs = mapOf("u1" to SongSync("Song", true, 5, true, 6, 3, 1, 7)),
            gone = mapOf("u9" to 100L),
            playlists = mapOf("p1" to PlaylistSync("Mix", 10, null, mapOf("u1" to ItemSync(1, null)))),
        ),
        extra = mapOf("u1" to SongExtra("Artist", "Album", "Pop", 2020, false, lyrics = "la la")),
        order = mapOf("p1" to listOf("u1")),
    )

    private fun plain() = SnapshotCodec.encode(snapshot()).toString().encodeToByteArray()

    private fun build(plain: ByteArray = plain(), maxPart: Int = SyncFile.MAX_PART) =
        SyncFile.build(plain, key, salt, SYNC_FORMAT, 16, "1.26.0", "dev-a", "PC", 1000, 3, maxPart)

    @Test
    fun codecAndEncryptionRoundTrip() {
        val docs = build()
        val opened = SyncFile.open(docs.map { SyncFile.readPart(it) }, key)
        assertEquals(snapshot(), SnapshotCodec.decode(Json.parseToJsonElement(opened.decodeToString()) as kotlinx.serialization.json.JsonObject))
    }

    @Test
    fun headerReadsWithoutPasscode() {
        val h = SyncFile.readPart(build().single()).header
        assertEquals("dev-a", h.deviceId); assertEquals("1.26.0", h.appVersion); assertEquals(16L, h.schema); assertEquals(3L, h.sequence)
        assertEquals(SyncFile.hashOf(plain()), h.contentHash)
        assertTrue(h.matches(SYNC_FORMAT, 16, "1.26.0"))
    }

    @Test
    fun wrongPasscodeIsRejected() {
        val other = SyncCrypto.deriveKey("wrong", salt, 1000)
        val e = assertFailsWith<SyncFileError> { SyncFile.open(listOf(SyncFile.readPart(build().single())), other) }
        assertEquals(SyncFileError.Kind.WrongPasscode, e.kind)
    }

    @Test
    fun changedBodyIsRejected() {
        val doc = build().single().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() }
        assertFailsWith<SyncFileError> { SyncFile.open(listOf(SyncFile.readPart(doc)), key) }
    }

    @Test
    fun changedHeaderIsRejected() {
        val text = build().single().decodeToString(throwOnInvalidSequence = false)
        val doc = build().single()
        // Same length, other version: the header still parses, but it no longer authenticates the body.
        val i = text.indexOf("1.26.0")
        val bent = doc.copyOf().also { it[i + 5] = '9'.code.toByte() }
        val part = SyncFile.readPart(bent)
        assertEquals("1.26.9", part.header.appVersion)
        assertFailsWith<SyncFileError> { SyncFile.open(listOf(part), key) }
    }

    @Test
    fun bigBodySplitsAndJoins() {
        val big = kotlin.random.Random(1).nextBytes(300_000) + plain() // random bytes do not compress
        val docs = build(big, maxPart = 64 * 1024)
        assertTrue(docs.size > 1)
        val parts = docs.map { SyncFile.readPart(it) }.shuffled()
        assertContentEquals(big, SyncFile.open(parts, key))
        val e = assertFailsWith<SyncFileError> { SyncFile.open(parts.drop(1), key) }
        assertEquals(SyncFileError.Kind.Incomplete, e.kind)
    }

    @Test
    fun noSecretInAFile() {
        val passcode = "correct horse"
        val docs = build()
        for (d in docs) assertTrue(passcode !in d.decodeToString(throwOnInvalidSequence = false))
        val header = Json.parseToJsonElement(SyncFile.readPart(docs.single()).header.toJson())
        assertEquals(emptyList(), secretKeysIn(header))
        assertEquals(emptyList(), secretKeysIn(SnapshotCodec.encode(snapshot())))
        // The check itself finds a secret-looking field, at any depth.
        assertEquals(listOf("bot_token"), secretKeysIn(Json.parseToJsonElement("""{"a":{"bot_token":"x"},"u1":1}""")))
    }
}
