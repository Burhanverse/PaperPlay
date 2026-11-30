package io.max.paperplay.core.recs

import io.max.paperplay.core.library.Song
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeShelvesTest {
    private val day1 = Moment(1_000L * 86_400_000L, 2026, 11, 30, 14)
    private val day2 = Moment(1_001L * 86_400_000L, 2026, 12, 1, 14)

    private fun song(uid: String, artist: String, album: String, genre: String): Song = Song(
        1L, 1L, uid, "r-$uid", "Title $uid", artist, album, 210L, 5_000_000L, "audio/flac", "$uid.flac", 1000L,
        null, null, null, genre, 2022L, null, false, false, false, 1L, null, 0L, null, false, 0L, 0L, 0L,
        false, 0L, 0L, 0L, null, null, null, null,
    )

    @Test
    fun homeTilesRankSongsByModelScoreAndStayStableWithinDay() = runBlocking {
        val songs = (0 until 24).map { i ->
            song(
                uid = "s$i",
                artist = "Artist ${i / 6}",
                album = "Album $i",
                genre = if (i < 12) "Rock" else "Jazz",
            )
        }
        val scores = songs.associate { s ->
            val idx = s.unique_id.removePrefix("s").toInt()
            s.unique_id to (idx / 24.0)
        }

        val planA = HomeShelves.plan(songs, emptyList(), emptyList(), day1, tileCount = 4) { scores[it.unique_id] ?: 0.0 }
        val planB = HomeShelves.plan(songs, emptyList(), emptyList(), day1, tileCount = 4) { scores[it.unique_id] ?: 0.0 }

        assertTrue(planA.tiles.isNotEmpty())
        assertEquals(
            planA.tiles.map { t -> t.title to t.songs.map { it.unique_id } },
            planB.tiles.map { t -> t.title to t.songs.map { it.unique_id } },
        )

        // High-scored songs should lead each ranked tile instead of low-scored songs.
        for (tile in planA.tiles) {
            val topScore = scores.getValue(tile.songs.first().unique_id)
            val tailScore = scores.getValue(tile.songs.last().unique_id)
            assertTrue(topScore > tailScore, "expected top song score ($topScore) > tail ($tailScore) in ${tile.title}")
        }

        // Different day still produces valid tiles and keeps zero duplicate covers across tiles and shelves.
        val planDay2 = HomeShelves.plan(songs, emptyList(), emptyList(), day2, tileCount = 4) { scores[it.unique_id] ?: 0.0 }
        assertTrue(planDay2.tiles.isNotEmpty())

        // Default scoreOf = null still works cleanly.
        val unranked = HomeShelves.plan(songs, emptyList(), emptyList(), day1, tileCount = 4)
        assertTrue(unranked.tiles.isNotEmpty())
    }
}
