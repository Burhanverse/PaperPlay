package io.max.paperplay.ui.app

import io.max.paperplay.core.sync.PeerState
import io.max.paperplay.core.sync.SyncPeer
import io.max.paperplay.core.sync.SyncProblem
import io.max.paperplay.core.sync.TgSyncStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncStatusUiTest {
    private fun peer(at: Long, state: PeerState = PeerState.Applied) = SyncPeer("p", "Phone", "1.26.0", 1, 16, at, state)

    @Test
    fun summaryNamesTheDevicesAndTheState() {
        val on = TgSyncStatus(enabled = true, lastPull = 0, lastPublish = 60_000, peers = listOf(peer(1)))
        val s = syncSummary(on, listOf("PC"), now = 3 * 60_000)
        assertEquals(SyncLight.Synced, s.light)
        assertTrue("Connected to PC" in s.text && "synced with Phone, 2 min ago" in s.text, s.text)
        assertEquals(SyncLight.Attention, syncSummary(on.copy(problem = SyncProblem.Offline), emptyList(), 0).light)
        assertEquals(SyncLight.Off, syncSummary(TgSyncStatus(), emptyList(), 0).light)
    }

    @Test
    fun noticesOnlyForNews() {
        val a = TgSyncStatus(enabled = true, peers = listOf(peer(1)))
        assertNull(syncNotice(a, a.copy(lastPublish = 5)))
        assertEquals("Synced changes from Phone", syncNotice(a, a.copy(peers = listOf(peer(2)))))
        assertTrue(syncNotice(a, a.copy(problem = SyncProblem.NoChannel))!!.contains("channel"))
        assertTrue(syncNotice(a, a.copy(problem = SyncProblem.NoChannel, running = true))!!.contains("channel"))
        assertEquals("Synced with Phone", syncNotice(TgSyncStatus(enabled = true), a))
    }
}
