package io.max.paperplay.ui.app

import io.max.paperplay.ui.state.CollectionUi
import io.max.paperplay.ui.state.HomeUi
import io.max.paperplay.ui.state.ShelfKindUi
import io.max.paperplay.ui.state.ShelfUi
import io.max.paperplay.ui.state.SongUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Offline mode shows only songs that play from this device, and says so. */
class OfflineModeTest {
    private fun s(id: String) = SongUi(id, "T$id", "A")

    @Test
    fun homeKeepsOnlySongsOnTheDeviceAndDropsWhatIsLeftEmpty() {
        val page = HomeUi(
            tiles = listOf(CollectionUi("t1", "Tile", songs = listOf(s("a"), s("b"))), CollectionUi("t2", "Gone", songs = listOf(s("c")))),
            shelves = listOf(
                ShelfUi("Songs", ShelfKindUi.Songs, songs = listOf(s("b"), s("c"))),
                ShelfUi("Albums", ShelfKindUi.Albums, groups = listOf(CollectionUi("g", "G", songs = listOf(s("c"))))),
            ),
            mixes = listOf(CollectionUi("m", "Mix", songs = listOf(s("a"), s("c")))),
        )
        val kept = page.keepOnly(setOf("a", "b"))
        assertEquals(listOf(listOf("a", "b")), kept.tiles.map { t -> t.songs.map { it.id } })
        assertEquals(listOf("Songs"), kept.shelves.map { it.title })
        assertEquals(listOf("b"), kept.shelves.single().songs.map { it.id })
        assertEquals(listOf("a"), kept.mixes.single().songs.map { it.id })
    }

    @Test
    fun theStatusSaysOfflineAndWhatToDoWhenNothingIsHere() {
        val conn = ConnectionUi(hasCredentials = true, state = "authorizationStateWaitTdlibParameters", ready = false)
        assertEquals("Offline: only songs on this device", statusToastText(conn, null, 10, null, offline = true))
        assertTrue(statusToastText(conn, null, 0, null, offline = true)!!.contains("Add a music folder"))
        assertEquals("Connecting to Telegram…", statusToastText(conn, null, 10, null, offline = false))
        // Started with "Just play my files": no bot, and the way to get songs is a music folder.
        val noBot = ConnectionUi(hasCredentials = false, state = "", ready = false)
        assertTrue(statusToastText(noBot, null, 0, null)!!.contains("music folder"))
    }
}
