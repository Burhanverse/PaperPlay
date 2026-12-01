package io.max.paperplay.core.sync

import io.max.paperplay.core.app.MESSAGE_ID_STEP
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BotSyncTransportTest {
    /** A channel as getMessages sees it: server ids to file names (null: a message without a file). */
    private class Channel(vararg posts: Pair<Int, String?>) {
        val posts = posts.toMap(HashMap())
        var calls = 0
        suspend fun fetch(ids: List<Long>): List<ProbedMessage> {
            calls++
            return ids.mapNotNull { id ->
                val server = (id / MESSAGE_ID_STEP).toInt()
                if (server !in posts) null else ProbedMessage(id, posts[server]?.let { SyncDoc(id, it, 1) })
            }
        }
    }

    private fun id(server: Int) = server * MESSAGE_ID_STEP

    @Test
    fun findsKnownFilesAndNewOnesAbove() = runBlocking {
        val ch = Channel(1 to null, 5 to "paperplay-sync-a-1.pps", 9 to "paperplay-sync-b-2.pps", 12 to "paperplay-sync-c-3.pps")
        val (docs, high) = probeSyncDocs(known = listOf(id(5)), high = id(9), window = 5, fetch = ch::fetch)
        // 9 is below the old high and not known: the other device replaced its file in place, so it is known on later runs.
        assertEquals(listOf("paperplay-sync-c-3.pps", "paperplay-sync-a-1.pps"), docs.map { it.fileName })
        assertEquals(id(12), high)
    }

    @Test
    fun stopsAtTheFirstEmptyWindow() = runBlocking {
        val ch = Channel(3 to "paperplay-sync-a-1.pps", 20 to "paperplay-sync-b-1.pps")
        val (docs, high) = probeSyncDocs(known = emptyList(), high = id(3), window = 5, fetch = ch::fetch)
        assertEquals(emptyList(), docs)
        assertEquals(id(3), high)
        assertEquals(1, ch.calls)
    }

    @Test
    fun aGapSmallerThanTheWindowIsCrossed() = runBlocking {
        val ch = Channel(3 to null, 7 to null, 11 to "paperplay-sync-b-4.pps")
        val (docs, high) = probeSyncDocs(known = emptyList(), high = id(3), window = 5, fetch = ch::fetch)
        assertEquals(listOf("paperplay-sync-b-4.pps"), docs.map { it.fileName })
        assertEquals(id(11), high)
    }

    @Test
    fun channelInput() {
        assertEquals(-1001234567890L, BotSyncTransport.parseChannel("-1001234567890"))
        assertEquals(-1001234567890L, BotSyncTransport.parseChannel(" 1234567890 "))
        assertEquals(-1001234567890L, BotSyncTransport.parseChannel("https://t.me/c/1234567890/2"))
        assertNull(BotSyncTransport.parseChannel("my channel"))
    }
}
