package io.max.paperplay.core.library

import io.max.paperplay.core.app.dayOf
import io.max.paperplay.core.sync.ListenRow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RewindTest {
    private fun song(uid: String, artist: String = "A", album: String = "", genre: String? = null, fav: Boolean = false, favAt: Long = 0L) =
        RewindSong(uid, "T $uid", artist, album, genre, fav, favAt)

    private val min = 60_000L

    @Test
    fun sumsEveryDeviceAndOnlyTheYear() {
        val rows = listOf(
            ListenRow("phone", "2026-03-01", "a", 10 * min, 2),
            ListenRow("pc", "2026-03-01", "a", 5 * min, 1),
            ListenRow("pc", "2026-03-02", "b", 3 * min, 0),
            ListenRow("pc", "2025-12-31", "a", 99 * min, 9),
            ListenRow("phone", "2027-01-01", "b", 99 * min, 9),
        )
        val r = computeRewind(2026, rows, listOf(song("a"), song("b")))
        assertEquals(18 * min, r.totalMs)
        assertEquals(3L, r.fullPlays)
        assertEquals(2, r.devices)
        assertEquals(2, r.activeDays)
        assertEquals(2, r.longestStreak)
        assertEquals(listOf("a", "b"), r.topSongs.map { it.song.uid })
        assertEquals(15 * min, r.topSongs[0].ms)
        assertEquals(18 * min, r.monthMs[2])
        assertEquals(RewindDay("2026-03-01", 15 * min), r.busiestDay)
        assertEquals(mapOf("2026-03-01" to 15 * min, "2026-03-02" to 3 * min), r.dayMs)
    }

    @Test
    fun sameAnswerWhateverTheRowOrder() {
        val rows = (1..40).map { i -> ListenRow(if (i % 2 == 0) "phone" else "pc", "2026-0${1 + i % 9}-1${i % 9}", "s${i % 7}", (i % 5) * min, (i % 3).toLong()) }
        val songs = (0..6).map { song("s$it", artist = "Art ${it % 3}", album = "Alb ${it % 2}", genre = "Rock") }
        assertEquals(computeRewind(2026, rows, songs), computeRewind(2026, rows.reversed(), songs.reversed()))
    }

    @Test
    fun artistsAreSplitAndCompilationsLeftOut() {
        val rows = listOf(ListenRow("p", "2026-05-05", "a", 10 * min, 1), ListenRow("p", "2026-05-05", "b", 4 * min, 0))
        val songs = listOf(song("a", artist = "X & Y", album = "Bravo Hits 12"), song("b", artist = "Y", album = "Real Album"))
        val r = computeRewind(2026, rows, songs)
        assertEquals(listOf(RewindName("Y", 14 * min), RewindName("X", 10 * min)), r.topArtists)
        assertEquals(listOf("Real Album"), r.topAlbums.map { it.album })
        assertEquals(2, r.distinctArtists)
    }

    @Test
    fun newSongsAreFirstHeardThisYearOnAnyDevice() {
        val rows = listOf(
            ListenRow("pc", "2025-06-01", "old", min, 0),
            ListenRow("phone", "2026-06-01", "old", 20 * min, 3),
            ListenRow("phone", "2026-06-02", "new", 5 * min, 1),
        )
        val r = computeRewind(2026, rows, listOf(song("old"), song("new")))
        assertEquals(1, r.newSongs)
        assertEquals("new", r.topNewSong?.song?.uid)
    }

    @Test
    fun favoritesMadeThisYearAndStillFavorite() {
        val in2026 = 1_780_000_000_000L
        val in2025 = 1_750_000_000_000L
        assertEquals("2026", dayOf(in2026).take(4))
        assertEquals("2025", dayOf(in2025).take(4))
        val songs = listOf(
            song("now", fav = true, favAt = in2026),
            song("before", fav = true, favAt = in2025),
            song("removed", fav = false, favAt = in2026),
            song("legacy", fav = true, favAt = 1L),
        )
        val r = computeRewind(2026, listOf(ListenRow("p", "2026-01-01", "now", min, 0)), songs)
        assertEquals(listOf("now"), r.newFavorites.map { it.song.uid })
        assertEquals(min, r.newFavorites[0].ms)
    }

    @Test
    fun songsNoLongerInTheLibraryStillCountTime() {
        val r = computeRewind(2026, listOf(ListenRow("p", "2026-02-02", "gone", 7 * min, 1)), emptyList())
        assertEquals(7 * min, r.totalMs)
        assertEquals(1, r.distinctSongs)
        assertEquals(emptyList(), r.topSongs)
        assertNull(r.topNewSong)
    }

    @Test
    fun streakCrossesMonthEnds() {
        val rows = listOf("2026-02-27", "2026-02-28", "2026-03-01", "2026-03-03").map { ListenRow("p", it, "a", min, 0) }
        assertEquals(3, computeRewind(2026, rows, listOf(song("a"))).longestStreak)
    }

    @Test
    fun epochDayIsTheInverseOfDayOf() {
        for (d in listOf(-1000L, 0L, 59L, 365L, 11_016L, 20_454L, 20_819L, 30_000L)) assertEquals(d, epochDayOf(dayOf(d * 86_400_000L)))
        assertNull(epochDayOf("2026-13-01"))
    }

    @Test
    fun yearsNewestFirst() {
        val rows = listOf(ListenRow("p", "2025-01-01", "a", min, 0), ListenRow("p", "2026-01-01", "a", min, 0), ListenRow("p", "2024-01-01", "a", 0, 0))
        assertEquals(listOf(2026, 2025), rewindYears(rows))
    }

    @Test
    fun comesBackOnOnceFromTheFirstOfDecember() {
        assertEquals(null, rewindDueYear("2026-11-30", null))
        assertEquals(2026, rewindDueYear("2026-12-01", null))
        assertEquals(2026, rewindDueYear("2026-12-31", 2025))
        assertEquals(null, rewindDueYear("2026-12-02", 2026))
        assertEquals(null, rewindDueYear("2027-01-01", 2026))
    }
}
