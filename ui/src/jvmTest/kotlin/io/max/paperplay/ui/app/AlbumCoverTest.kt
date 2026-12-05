package io.max.paperplay.ui.app

import kotlin.test.Test
import kotlin.test.assertEquals

/** An album shows the cover its songs share, not the cover of whichever song is listed first. */
class AlbumCoverTest {
    @Test
    fun oneSongsOwnCoverDoesNotBecomeTheAlbums() {
        // The first song (by title) got its own cover; the other three keep the album's.
        val covers = listOf("own.jpg", "album.jpg", null, "album.jpg", "album.jpg")
        assertEquals(listOf("album.jpg", "own.jpg"), coversByUse(covers))
    }
}
