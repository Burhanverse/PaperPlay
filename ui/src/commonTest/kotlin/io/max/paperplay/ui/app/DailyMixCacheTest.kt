package io.max.paperplay.ui.app

import io.max.paperplay.core.library.Song
import io.max.paperplay.core.recs.DailyMix
import io.max.paperplay.core.recs.HomeMix
import io.max.paperplay.core.recs.MixShelf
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
            "v2|2026-11-30|0|123|0|500|4",
            listOf(DailyMix("daily1", "Daily Mix 1", listOf(songs.getValue("s1")), "Artist A and mellow rock")),
        )
        val roundTrip = DailyMixCache.decode(encoded, songs)
        assertNotNull(roundTrip)
        assertEquals("Artist A and mellow rock", roundTrip.second[0].subtitle)
    }

    @Test
    fun homeSnapshotDecodesLegacyAndNewMixLines() {
        val songs = mapOf("s1" to song("s1"), "s2" to song("s2"))
        val legacySnap = "S\tRecently played\ts1\nM\tsound0\tUpbeat\ts1\u001fs2"
        val decodedLegacy = HomeSnapshot.decode(legacySnap) { songs[it] }
        assertNotNull(decodedLegacy)
        assertEquals(1, decodedLegacy.second.size)
        assertEquals("", decodedLegacy.second[0].subtitle)

        val encoded = HomeSnapshot.encode(
            HomeMix(emptyList(), listOf(MixShelf("Recently played", ShelfKind.SONGS, listOf(songs.getValue("s1"))))),
            listOf(DailyMix("daily1", "Daily Mix 1", listOf(songs.getValue("s1")), "Artist A and upbeat")),
        )
        val decodedNew = HomeSnapshot.decode(encoded) { songs[it] }
        assertNotNull(decodedNew)
        assertEquals("Artist A and upbeat", decodedNew.second[0].subtitle)
    }
}
