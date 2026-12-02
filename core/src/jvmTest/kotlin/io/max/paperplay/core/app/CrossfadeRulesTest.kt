package io.max.paperplay.core.app

import io.max.paperplay.core.library.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrossfadeRulesTest {
    private fun song(id: Long, album: String = "Album $id") = Song(
        1L, id, "u$id", "r$id", "Title $id", "Artist", album, 200, 10_000, "audio/flac", "t$id.flac", id,
        null, null, null, null, null, null, false, false, false, 0, null, 0, null, false, 0, 0, 0, false, 0, 0, 0,
        null, null, null, null,
    )

    private val six = CrossfadeRules.settingMs(6)

    @Test
    fun settingIsSecondsUpToTwelve() {
        assertEquals(0L, CrossfadeRules.settingMs(0))
        assertEquals(6_000L, CrossfadeRules.settingMs(6))
        assertEquals(12_000L, CrossfadeRules.settingMs(40))
        assertEquals(0L, CrossfadeRules.settingMs(-3))
    }

    @Test
    fun theFadeStartsWhenTheEndIsNear() {
        val a = song(1); val b = song(2)
        val dur = 200_000L
        // Far from the end: not yet.
        assertEquals(0L, CrossfadeRules.autoFadeMs(six, a, b, false, false, dur, 150_000))
        // Just inside the window: the whole fade, opened ahead by the lead.
        assertEquals(six, CrossfadeRules.autoFadeMs(six, a, b, false, false, dur, dur - six - CrossfadeRules.AUTO_LEAD_MS - 100))
        // A late position tick: a shorter fade that still ends with the song.
        assertEquals(3_000L, CrossfadeRules.autoFadeMs(six, a, b, false, false, dur, dur - 3_000 - CrossfadeRules.AUTO_LEAD_MS))
        // Too late for a fade worth having.
        assertEquals(0L, CrossfadeRules.autoFadeMs(six, a, b, false, false, dur, dur - 500))
    }

    @Test
    fun noCrossfadeWhereItIsWrong() {
        val a = song(1); val b = song(2)
        val pos = 200_000L - six
        assertEquals(0L, CrossfadeRules.autoFadeMs(0, a, b, false, false, 200_000, pos), "off")
        assertEquals(0L, CrossfadeRules.autoFadeMs(six, a, null, false, false, 200_000, pos), "end of the queue")
        assertEquals(0L, CrossfadeRules.autoFadeMs(six, a, b, true, false, 200_000, pos), "repeat one")
        assertEquals(0L, CrossfadeRules.autoFadeMs(six, a, b, false, false, 11_000, 11_000 - six), "shorter than twice the fade")
        assertEquals(0L, CrossfadeRules.autoFadeMs(six, a, b, false, false, 0, 0), "length unknown")
    }

    @Test
    fun anAlbumInOrderStaysGapless() {
        val a = song(1, "Dark Side"); val b = song(2, "dark side ")
        assertTrue(CrossfadeRules.keepsGapless(a, b, shuffled = false))
        assertEquals(0L, CrossfadeRules.autoFadeMs(six, a, b, false, false, 200_000, 200_000 - six))
        // Shuffled, the same album is just two songs: they crossfade.
        assertFalse(CrossfadeRules.keepsGapless(a, b, shuffled = true))
        assertEquals(six, CrossfadeRules.autoFadeMs(six, a, b, false, true, 200_000, 200_000 - six - CrossfadeRules.AUTO_LEAD_MS))
        // No album tag says nothing about order.
        assertFalse(CrossfadeRules.keepsGapless(song(1, ""), song(2, ""), shuffled = false))
    }

    @Test
    fun aSkipBlendsBriefly() {
        assertEquals(0L, CrossfadeRules.skipBlendMs(0))
        assertEquals(1_000L, CrossfadeRules.skipBlendMs(1_000))
        assertEquals(1_500L, CrossfadeRules.skipBlendMs(12_000))
    }
}
