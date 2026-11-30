package io.max.paperplay.ui.app

import io.max.paperplay.core.library.Song
import io.max.paperplay.core.recs.DailyMix
import io.max.paperplay.core.recs.HomeMix
import io.max.paperplay.core.recs.HomeShelves
import io.max.paperplay.core.recs.MixShelf
import io.max.paperplay.core.recs.MixTile
import io.max.paperplay.core.recs.ShelfKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DailyMixCacheTest {
    private fun song(uid: String) = Song(
        1L, 1L, uid, "r-$uid", "Title $uid", "Artist $uid", "Album $uid", 200L, 1_000_000L, "audio/flac", "$uid.flac", 1000L,
        null, null, null, "Rock", 2022L, null, false, false, false, 1L, null, 0L, null, false, 0L, 0L, 0L,
        false, 0L, 0L, 0L, null, null, null, null,
    )

    @Test
    fun decodesLegacyThreeFieldDailyMixCacheAndNewFourFieldFormat() {
        val songs = mapOf("s1" to song("s1"), "s2" to song("s2"))
        val legacyRaw = "2026-11-30:4:100\nsound0\tMellow\ts1\u001fs2\u001fdeleted"
        val legacy = DailyMixCache.decode(legacyRaw, songs)
        assertNotNull(legacy)
        assertEquals("2026-11-30:4:100", legacy.first)
        assertEquals(1, legacy.second.size)
        assertEquals(listOf("s1", "s2"), legacy.second[0].songs.map { it.unique_id })
        assertEquals("", legacy.second[0].subtitle)

        val encoded = DailyMixCache.encode(
            "v2|2026-11-30|0|123|0|500|4|",
            listOf(DailyMix("daily1", "Mellow Bollywood evenings", listOf(songs.getValue("s1")), "Artist A, Artist B", "Daily Mix 1")),
        )
        val roundTrip = DailyMixCache.decode(encoded, songs)
        assertNotNull(roundTrip)
        assertEquals("Mellow Bollywood evenings", roundTrip.second[0].title)
        assertEquals("Artist A, Artist B", roundTrip.second[0].subtitle)
        assertEquals("Daily Mix 1", roundTrip.second[0].slotLabel)

        val fourField = "v2|2026-11-30|0|123|0|500|4\ndaily2\tOld saved title\ts1\tArtist C"
        val decodedFour = DailyMixCache.decode(fourField, songs)
        assertNotNull(decodedFour)
        assertEquals("Old saved title", decodedFour.second[0].title)
        assertEquals("Daily Mix 2", decodedFour.second[0].slotLabel)
    }

    @Test
    fun homeSnapshotDecodesLegacyAndNewMixAndCollageTileLines() {
        val songs = mapOf("s1" to song("s1"), "s2" to song("s2"))
        val legacySnap = "T\tRock mix\ts1\ts1\u001fs2\nS\tRecently played\ts1\nM\tsound0\tUpbeat\ts1\u001fs2"
        val decodedLegacy = HomeSnapshot.decode(legacySnap) { songs[it] }
        assertNotNull(decodedLegacy)
        assertEquals(1, decodedLegacy.first.tiles.size)
        assertEquals(listOf("s1"), decodedLegacy.first.tiles[0].covers.map { it.unique_id })
        assertEquals(1, decodedLegacy.second.size)
        assertEquals("", decodedLegacy.second[0].subtitle)

        val repeatTile = MixTile(
            HomeShelves.ON_REPEAT_TITLE,
            songs.getValue("s1"),
            listOf(songs.getValue("s1"), songs.getValue("s2")),
            covers = listOf(songs.getValue("s1"), songs.getValue("s2")),
            id = HomeShelves.ON_REPEAT_ID,
        )
        val encoded = HomeSnapshot.encode(
            HomeMix(listOf(repeatTile), listOf(MixShelf("Recently played", ShelfKind.SONGS, listOf(songs.getValue("s1"))))),
            listOf(DailyMix("daily1", "Mellow Bollywood evenings", listOf(songs.getValue("s1")), "Artist A", "Daily Mix 1")),
        )
        val decodedNew = HomeSnapshot.decode(encoded) { songs[it] }
        assertNotNull(decodedNew)
        assertEquals(HomeShelves.ON_REPEAT_ID, decodedNew.first.tiles[0].id)
        assertEquals(listOf("s1", "s2"), decodedNew.first.tiles[0].covers.map { it.unique_id })
        assertEquals("Mellow Bollywood evenings", decodedNew.second[0].title)
        assertEquals("Artist A", decodedNew.second[0].subtitle)
        assertEquals("Daily Mix 1", decodedNew.second[0].slotLabel)
    }
}
