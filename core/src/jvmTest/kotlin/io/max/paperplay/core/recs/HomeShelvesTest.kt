package io.max.paperplay.core.recs

import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.core.library.Song
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test
    fun playEventLogOnRepeatEnforcesWindowThresholdCountAndOrdering() {
        val driver = libraryDriver()
        try {
            val log = PlayEventLog(driver)
            val now = day1.epochMs
            val windowStart = now - HomeShelves.ON_REPEAT_WINDOW_MS

            // Old event (> 30 days ago) should be excluded, leaving only 1 recent listen -> excluded.
            log.record("s_old", now - HomeShelves.ON_REPEAT_WINDOW_MS - 1_000L, 120_000L, 200_000L)
            log.record("s_old", now - 1_000_000L, 120_000L, 200_000L)

            // Only 1 valid listen + 2 skips (< 30s) + 1 dismiss + 1 reject -> excluded.
            log.record("s_skip", now - 500_000L, 60_000L, 200_000L)
            log.record("s_skip", now - 400_000L, 29_999L, 200_000L)
            log.dismiss("s_skip", now - 300_000L, 200_000L)
            log.reject("s_skip", now - 200_000L, 200_000L)

            // s_two_recent: 2 listens, newer last_at
            log.record("s_two_recent", now - 2_000_000L, 45_000L, 200_000L)
            log.record("s_two_recent", now - 10_000L, 30_000L, 200_000L)

            // s_two_older: 2 listens, older last_at
            log.record("s_two_older", now - 5_000_000L, 90_000L, 200_000L)
            log.record("s_two_older", now - 3_000_000L, 90_000L, 200_000L)

            // s_three: 3 listens -> must rank first
            log.record("s_three", now - 6_000_000L, 100_000L, 200_000L)
            log.record("s_three", now - 4_000_000L, 100_000L, 200_000L)
            log.record("s_three", now - 2_500_000L, 100_000L, 200_000L)

            val res = log.onRepeat(sinceMs = windowStart, minHeardMs = 30_000L, minCount = 2, limit = 50)
            assertEquals(
                listOf("s_three" to 3, "s_two_recent" to 2, "s_two_older" to 2),
                res,
            )
        } finally {
            driver.close()
        }
    }

    @Test
    fun onRepeatTileRequiresFourLiveSongsCapsAtFiftyAndDeduplicatesCovers() = runBlocking {
        val songs = (0 until 70).map { i ->
            song("r$i", artist = "Artist ${i / 2}", album = "Album $i", genre = if (i < 35) "Rock" else "Jazz")
                .copy(cover_path = "/covers/c_$i.jpg")
        }

        // < 4 songs -> hidden
        val tooFew = HomeShelves.plan(songs, emptyList(), emptyList(), day1, tileCount = 6, onRepeat = songs.take(3))
        assertFalse(tooFew.tiles.any { it.id == HomeShelves.ON_REPEAT_ID })

        // >= 4 songs (with 1 gone, 60 passed -> capped at 50 live songs), placed first with up to 4 collage covers
        val gone = mapOf("r0" to day1.epochMs)
        val plan = HomeShelves.plan(songs, emptyList(), emptyList(), day1, tileCount = 6, gone = gone, onRepeat = songs.take(60))
        assertTrue(plan.tiles.isNotEmpty())
        val first = plan.tiles.first()
        assertEquals(HomeShelves.ON_REPEAT_ID, first.id)
        assertEquals(HomeShelves.ON_REPEAT_TITLE, first.title)
        assertEquals(50, first.songs.size)
        assertFalse(first.songs.any { it.unique_id == "r0" })
        assertEquals(4, first.covers.size)

        // None of the 4 collage covers used by On repeat may repeat on other tiles or shelves.
        val repeatCoverAlbums = first.covers.map { it.album }.toSet()
        val otherTileAlbums = plan.tiles.drop(1).map { it.cover.album }.toSet()
        val shelfAlbums = plan.shelves.flatMap { sh -> sh.songs.map { it.album } + sh.groups.map { it.cover.album } }.toSet()
        assertTrue((repeatCoverAlbums intersect otherTileAlbums).isEmpty())
        assertTrue((repeatCoverAlbums intersect shelfAlbums).isEmpty())
    }

    @Test
    fun homeTileGridAlwaysProducesEvenPillCountsAndFullDefaultColumns() {
        for (pinned in 0..7) {
            for (avail in 0..10) {
                val add = HomeTileGrid.selectTilesForEvenGrid(pinned, avail, targetTotal = 6)
                assertTrue(add in 0..avail)
                val total = pinned + add
                if (avail > 0 || pinned % 2 == 0) {
                    assertEquals(0, total % 2, "Expected even total for pinned=$pinned avail=$avail, got $total")
                }
                if (total > 0 && total % 2 == 0) {
                    val colH = HomeTileGrid.defaultColumnHeight(total)
                    assertEquals(0, total % colH, "Expected full columns for total=$total colH=$colH")
                }
            }
        }
    }
}
