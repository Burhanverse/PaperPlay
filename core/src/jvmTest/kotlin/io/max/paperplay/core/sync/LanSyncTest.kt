package io.max.paperplay.core.sync

import io.max.paperplay.core.app.LibraryRepository
import io.max.paperplay.core.app.SecretStore
import io.max.paperplay.core.db.LibraryDatabase
import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.core.library.LibraryRepo
import io.max.paperplay.core.library.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LanSyncTest {
    private class Secrets : SecretStore {
        private val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    }

    private var now = 1_000_000L

    private fun song(chat: Long, msg: Long, uid: String, title: String = "t$msg") = Song(
        chat, msg, uid, "r$msg", title, "artist", "", 0, 100, "audio/mpeg", "$title.mp3", msg,
        null, null, null, null, null, null, false, false, false, 0, null, 0, null, false, 0, 0, 0, false, 0, 0, 0,
        null, null, null, null,
    )

    private fun library(vararg songs: Song): LibraryRepository {
        val db = LibraryDatabase(libraryDriver())
        songs.forEach { db.enrichQueries.replaceSong(it) }
        return LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
    }

    private fun freePort() = ServerSocket(0).use { it.localPort }

    private class Node(val lib: LibraryRepository, val sync: LanSync, val port: Int)

    private suspend fun node(name: String, token: String = "tok", vararg songs: Song): Node = versionNode(name, "1", token, *songs)

    private suspend fun versionNode(name: String, version: String, token: String = "tok", vararg songs: Song): Node {
        val lib = library(*songs)
        val port = freePort()
        val s = createLanSync(LanEnv(lib, Secrets(), CoroutineScope(Dispatchers.Default), true, name, { token }, appVersion = version))
        s.setDiscovery(false)
        s.setPort(port)
        s.start()
        assertTrue(s.listening.value)
        return Node(lib, s, port)
    }

    private suspend fun waitFor(what: String, cond: () -> Boolean) {
        repeat(60) { if (cond()) return; delay(50) }
        throw AssertionError("timed out: $what")
    }

    private fun wrongCode(pin: String) = if (pin == "000000") "111111" else "000000"

    @Test fun pairWithPinThenReconnectWithoutCodeAndSync() = runBlocking {
        val s1 = song(1, 1, "u1"); val s2 = song(1, 2, "u2")
        val a = node("A", "tok", s1, s2)
        val b = node("B", "tok", s1, s2)
        val c = node("C", "tok")
        try {
            val pin = b.sync.showPin().code
            assertEquals(LanFailure.WrongCode, a.sync.connectWithCode("127.0.0.1", b.port, wrongCode(pin)).failure)
            val ok = a.sync.connectWithCode("127.0.0.1", b.port, pin)
            assertTrue(ok.ok)
            val bId = ok.device!!.id
            waitFor("b sees a") { b.sync.connected.value.size == 1 }
            assertEquals(1, a.sync.paired.value.size)
            assertEquals(1, b.sync.paired.value.size)
            assertEquals(bId, a.sync.saved.value.first().deviceId)

            // the PIN was single use
            assertEquals(LanFailure.WrongCode, c.sync.connectWithCode("127.0.0.1", b.port, pin).failure)

            // reconnect with the stored identity, no code
            a.sync.disconnect(bId)
            waitFor("b lost a") { b.sync.connected.value.isEmpty() }
            waitFor("a lost b") { a.sync.connected.value.isEmpty() }
            assertTrue(a.sync.connect(bId).ok)

            // sync: a favorite and plays on A reach B
            val u1 = a.lib.repo.db.songsQueries.allSongs().executeAsList().first { it.unique_id == "u1" }
            a.lib.replaceSongs(listOf(u1.copy(favorite = true, favorite_at = 5_000_000, plays = 4)))
            val r = a.sync.syncNow()
            assertTrue(r.ok)
            val onB = b.lib.repo.db.songsQueries.allSongs().executeAsList().first { it.unique_id == "u1" }
            assertTrue(onB.favorite)
            assertEquals(4L, onB.plays)

            // unpaired: needs a code again
            a.sync.unpair(bId)
            waitFor("a lost b after unpair") { a.sync.connected.value.isEmpty() }
            // the other device forgot this one too
            waitFor("b forgot a after unpair") { b.sync.paired.value.isEmpty() }
            assertEquals(LanFailure.NotPaired, a.sync.connect(bId).failure)
        } finally {
            a.sync.stop(); b.sync.stop(); c.sync.stop()
        }
    }

    /** Versions differ: nothing goes either way until forced on each side that blocks, or the block is off. Playing goes on. */
    @Test fun anotherVersionIsNotSyncedUntilForced() = runBlocking {
        val mine = song(1, 1, "u1")
        val a = versionNode("New", "2", "tok", mine)
        val b = versionNode("Old", "1", "tok", mine.copy(favorite = true, favorite_at = 50))
        fun liked(n: Node) = n.lib.songByUniqueId("u1")!!.favorite
        try {
            val bId = a.sync.connectWithCode("127.0.0.1", b.port, b.sync.showPin().code).device!!.id
            waitFor("linked") { b.sync.connected.value.size == 1 }
            val aId = b.sync.connected.value.single().id
            assertEquals("1", a.sync.connected.value.single().appVersion)
            assertTrue(a.sync.connected.value.single().syncBlocked)
            assertEquals(LanFailure.VersionBlocked, a.sync.syncNow().failure)
            assertEquals(LanFailure.VersionBlocked, b.sync.syncNow().failure)
            // The old one does not block (as a build from before this does not): what it sends is refused, and it is told why.
            b.sync.setBlockVersions(false)
            assertEquals(LanFailure.VersionRefused, b.sync.syncNow(aId).failure)
            assertFalse(b.sync.connected.value.single().syncs)
            assertEquals(null, a.sync.request(bId, JsonObject(emptyMap()), 2_000))
            assertFalse(liked(a))
            assertTrue(a.sync.sendControl(bId, "pause"), "controls are not data")
            // Forced here, it goes both ways; the switch ends that.
            assertTrue(a.sync.forceSync(bId).ok)
            assertTrue(liked(a))
            assertFalse(a.sync.connected.value.single().syncBlocked)
            assertTrue(b.sync.syncNow(aId).ok)
            assertTrue(b.sync.connected.value.single().syncs)
            a.sync.setBlockVersions(true)
            assertEquals(LanFailure.VersionRefused, b.sync.syncNow(aId).failure)
        } finally {
            a.sync.stop(); b.sync.stop()
        }
    }

    @Test fun aStrangerCannotClaimABigFrame() {
        val claim = java.io.ByteArrayOutputStream().also { java.io.DataOutputStream(it).writeInt(32 * 1024 * 1024) }.toByteArray()
        val ch = SecureChannel(
            java.io.DataInputStream(claim.inputStream()), java.io.DataOutputStream(java.io.ByteArrayOutputStream()), ByteArray(32), ByteArray(32),
        )
        val e = runCatching { ch.receive(MAX_STRANGER_FRAME) }.exceptionOrNull()
        assertEquals("bad frame size", e?.message)
    }

    @Test fun bigSyncsFromBothSidesAtOnceDoNotStopTheLink() = runBlocking {
        fun big(chat: Long) = Array(400) { song(chat, it.toLong(), "u$chat-$it").copy(lyrics = "la ".repeat(6_000), favorite = true) }
        val a = node("A", "tok", *big(1))
        val b = node("B", "tok", *big(2))
        try {
            assertEquals(null, a.sync.connectWithCode("127.0.0.1", b.port, b.sync.showPin().code).failure)
            waitFor("linked") { a.sync.connected.value.size == 1 && b.sync.connected.value.size == 1 }
            repeat(3) {
                val done = kotlinx.coroutines.withTimeoutOrNull(40_000) {
                    kotlinx.coroutines.coroutineScope {
                        val x = async(Dispatchers.IO) { a.sync.syncNow().ok }
                        val y = async(Dispatchers.IO) { b.sync.syncNow().ok }
                        x.await() && y.await()
                    }
                }
                assertEquals(true, done)
            }
        } finally {
            a.sync.stop(); b.sync.stop()
        }
    }

    @Test fun lockoutAfterRepeatedWrongCodes() = runBlocking {
        val a = node("A"); val b = node("B")
        try {
            val pin = b.sync.showPin().code
            repeat(5) { assertEquals(LanFailure.WrongCode, a.sync.connectWithCode("127.0.0.1", b.port, wrongCode(pin)).failure) }
            assertEquals(LanFailure.LockedOut, a.sync.connectWithCode("127.0.0.1", b.port, pin).failure)
            assertEquals(0, b.sync.paired.value.size)
        } finally {
            a.sync.stop(); b.sync.stop()
        }
    }

    @Test fun qrSecretLinksOneDeviceEvenWhenOnlyPaired() = runBlocking {
        val a = node("A"); val b = node("C"); val c = node("D")
        try {
            b.sync.setOnlyPaired(true)
            val link = b.sync.showQr().code
            val secret = PairLink.parse(link)!!.secret
            // a typed PIN is still refused; the QR secret is not, and works once
            val pin = b.sync.showPin().code
            assertEquals(LanFailure.WrongCode, a.sync.connectWithCode("127.0.0.1", b.port, pin).failure)
            assertTrue(a.sync.connectWithCode("127.0.0.1", b.port, secret).ok)
            assertEquals(LanFailure.NotPaired, c.sync.connectWithCode("127.0.0.1", b.port, secret).failure)
            assertEquals(null, b.sync.qr.value)
        } finally {
            a.sync.stop(); b.sync.stop(); c.sync.stop()
        }
    }

    @Test fun resetCodeAndOnlyPairedRefuseNewDevices() = runBlocking {
        val a = node("A"); val b = node("B")
        try {
            val pin = b.sync.showPin().code
            b.sync.resetCode()
            assertEquals(LanFailure.WrongCode, a.sync.connectWithCode("127.0.0.1", b.port, pin).failure)
            val pin2 = b.sync.showPin().code
            b.sync.setOnlyPaired(true)
            assertEquals(LanFailure.NotPaired, a.sync.connectWithCode("127.0.0.1", b.port, pin2).failure)
            b.sync.setOnlyPaired(false)
            assertTrue(a.sync.connectWithCode("127.0.0.1", b.port, pin2).ok)
        } finally {
            a.sync.stop(); b.sync.stop()
        }
    }

    @Test fun tokenModeNeedsTheSameToken() = runBlocking {
        val a = node("A", "same"); val b = node("B", "same"); val c = node("C", "other")
        try {
            assertEquals(LanFailure.NotPaired, a.sync.connectWithToken("127.0.0.1", b.port).failure) // mode off on B
            b.sync.setTokenMode(true)
            val ok = a.sync.connectWithToken("127.0.0.1", b.port)
            assertTrue(ok.ok)
            assertFalse(ok.device!!.paired)
            assertEquals(LanFailure.BadProof, c.sync.connectWithToken("127.0.0.1", b.port).failure)
        } finally {
            a.sync.stop(); b.sync.stop(); c.sync.stop()
        }
    }

    /** A fake device that was dialled on purpose: what it gets only tells whether its one guess was right. */
    @Test fun aFakeDeviceCanNotTryOutThePin() = runBlocking {
        val a = node("A")
        val ss = ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())
        val pin = "493817"
        val fake = async(Dispatchers.IO) {
            ss.accept().use { s ->
                val hs = serverHandshake(java.io.DataInputStream(s.getInputStream()), java.io.DataOutputStream(s.getOutputStream()))
                val t = hs.transcript
                val hello = wireJson.parseToJsonElement(hs.channel.receive().decodeToString()) as JsonObject
                assertEquals("", hello.str("proof"))
                val share = java.util.Base64.getDecoder().decode(hello.reqStr("pk"))
                val spub = java.util.Base64.getDecoder().decode(hello.reqStr("spub"))
                val (key, given) = pakeServer(hs.channel, share, listOf("000000"), "paperplay pair", t).getValue("000000")
                // Even the right PIN, tried afterwards, does not give the proof again.
                val later = CPace(pin.encodeToByteArray(), "paperplay pair", t).key(share, false)
                for (k in listOf(key, later, pin.encodeToByteArray())) for (label in listOf("code", "paperplay pair")) {
                    assertFalse(constantEq(proof(k, label, "client", t, spub), given))
                }
                val mine = java.util.Base64.getEncoder().encodeToString(proof(key, "paperplay pair", "server", t, spub))
                hs.channel.send("{\"t\":\"auth-ok\",\"id\":\"x\",\"name\":\"x\",\"spub\":\"${hello.reqStr("spub")}\",\"proof\":\"$mine\"}".encodeToByteArray())
                Thread.sleep(200)
            }
        }
        try {
            val r = a.sync.connectWithCode("127.0.0.1", ss.localPort, pin)
            fake.await()
            assertEquals(LanFailure.BadProof, r.failure)
            assertTrue(a.sync.paired.value.isEmpty())
        } finally {
            a.sync.stop()
            ss.close()
        }
    }

    /** It says yes without the exchange, or speaks the old protocol: nothing is paired. */
    @Test fun pairingWithoutTheExchangeIsRefused() = runBlocking {
        val a = node("A")
        val ss = ServerSocket(0, 4, java.net.InetAddress.getLoopbackAddress())
        val answers = listOf(
            "{\"t\":\"auth-ok\",\"id\":\"x\",\"name\":\"x\",\"spub\":\"\",\"proof\":\"\"}" to LanFailure.Protocol,
            "{\"t\":\"auth-fail\",\"why\":\"Protocol\"}" to LanFailure.OldApp,
            "{\"t\":\"pake\",\"pk\":[]}" to LanFailure.Protocol,
        )
        val fake = async(Dispatchers.IO) {
            for ((answer, _) in answers) ss.accept().use { s ->
                val hs = serverHandshake(java.io.DataInputStream(s.getInputStream()), java.io.DataOutputStream(s.getOutputStream()))
                hs.channel.receive()
                hs.channel.send(answer.encodeToByteArray())
                Thread.sleep(200)
            }
        }
        try {
            for ((_, why) in answers) assertEquals(why, a.sync.connectWithCode("127.0.0.1", ss.localPort, "123456").failure)
            fake.await()
            assertTrue(a.sync.paired.value.isEmpty())
        } finally {
            a.sync.stop()
            ss.close()
        }
    }

    /** With a password set too, either one links; an app that sends the old proof does not. */
    @Test fun pinAndPasswordBothLink() = runBlocking {
        val a = node("A")
        val b = node("B")
        val c = node("C")
        try {
            b.sync.setPassword("secret-pw")
            val pin = b.sync.showPin().code
            assertEquals(LanFailure.WrongCode, a.sync.connectWithCode("127.0.0.1", b.port, "secret-pW").failure)
            assertTrue(a.sync.connectWithCode("127.0.0.1", b.port, pin).ok)
            assertTrue(c.sync.connectWithCode("127.0.0.1", b.port, "secret-pw").ok)
        } finally {
            for (n in listOf(a, b, c)) n.sync.stop()
        }
    }

    @Test fun nothingListeningIsUnreachable() = runBlocking {
        val a = node("A")
        try {
            assertEquals(LanFailure.Unreachable, a.sync.connectWithCode("127.0.0.1", freePort(), "123456").failure)
        } finally {
            a.sync.stop()
        }
    }

    @Test fun snapshotApplyMergesSongsAndPlaylistOrder() {
        val src = library(song(1, 1, "u1"), song(1, 2, "u2"), song(1, 3, "u3"))
        val dst = library(song(7, 1, "u1"), song(7, 2, "u2"), song(7, 3, "u3"))
        val u2 = src.repo.db.songsQueries.allSongs().executeAsList().first { it.unique_id == "u2" }
        src.replaceSongs(
            listOf(u2.copy(favorite = true, favorite_at = 9_000_000, plays = 2, skips = 1, user_edited = true, title = "Mine", tags_at = 9_000_000)),
        )
        val id = src.createPlaylist("Mix")
        val rows = src.repo.db.songsQueries.allSongs().executeAsList().associateBy { it.unique_id }
        src.addToPlaylist(id, rows.getValue("u1"))
        src.addToPlaylist(id, rows.getValue("u3"))
        src.repo.setPlaylistOrder(id, listOf(rows.getValue("u3"), rows.getValue("u1")))

        val wire = SnapshotCodec.encode(SnapshotStore(src).build()).toString()
        val decoded = SnapshotCodec.decode(wireJson.parseToJsonElement(wire) as JsonObject)
        val res = SnapshotStore(dst).apply(decoded)
        assertTrue(res.songsChanged >= 1)

        val d2 = dst.repo.db.songsQueries.allSongs().executeAsList().first { it.unique_id == "u2" }
        assertTrue(d2.favorite)
        assertEquals(2L, d2.plays)
        assertEquals("Mine", d2.title)
        assertTrue(d2.user_edited)
        val pl = dst.repo.db.lanQueries.allPlaylistsWithUuid().executeAsList().single()
        assertEquals("Mix", pl.name)
        val order = dst.repo.db.playlistsQueries.playlistSongs(pl.id).executeAsList().map { it.unique_id }
        assertEquals(listOf("u3", "u1"), order)
        // applying the same snapshot again changes nothing
        assertEquals(0, SnapshotStore(dst).apply(decoded).songsChanged)
    }
}
