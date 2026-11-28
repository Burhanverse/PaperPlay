package io.max.paperplay.core.metadata

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Genre names seen in the owner's library (29 Nov 2026), and the one group each must land in. */
class GenreFamilyTest {
    @Test
    fun spellingsOfOneKindOfMusicLandTogether() {
        val cases = mapOf(
            "Hip-Hop/Rap" to "Hip-Hop & Rap", "Hip-Hop" to "Hip-Hop & Rap", "Rap/Hip Hop" to "Hip-Hop & Rap", "Rap" to "Hip-Hop & Rap", "Chinese Hip-Hop" to "Hip-Hop & Rap",
            "R&B/Soul" to "R&B & Soul", "Contemporary R&B" to "R&B & Soul",
            "華語流行樂" to "Mandopop", "流行樂" to "Mandopop", "台灣流行樂" to "Mandopop", "Mandopop" to "Mandopop",
            "日本流行樂" to "J-Pop", "ポップ" to "J-Pop", "アニメ" to "Anime", "搖滾" to "Rock", "ホリデー" to "Holiday",
            "Soundtrack" to "Soundtrack", "Film Soundtracks" to "Soundtrack", "Music, SoundTrack" to "Soundtrack",
            "Indian Music; Films/Games; Film Scores" to "Instrumental", "Films/Games" to "Soundtrack", "Original Score" to "Instrumental", "Instrumental" to "Instrumental", "Karaoke" to "Karaoke", "Soundtracks/Anime" to "Anime",
            "Indian Pop" to "Indian", "Regional Indian" to "Indian", "Punjabi Pop" to "Punjabi", "Bollywood" to "Bollywood",
            "Pop Latino" to "Latin", "Urbano latino" to "Latin", "Música tropical" to "Latin", "Baile Funk" to "Funk", "Funk" to "Funk", "Brazilian Phonk" to "Phonk", "Phonk" to "Phonk",
            "Afro-Beat" to "Afrobeats", "Afrobeats" to "Afrobeats", "Afro House" to "Afrobeats", "Amapiano" to "Afrobeats",
            "Electronica" to "Electronic", "Electro" to "Electronic", "Trance" to "EDM", "Jungle/Drum'n'bass" to "EDM", "House" to "EDM", "Dubstep" to "EDM", "IDM/Experimental" to "Electronic",
            "Death Metal/Black Metal" to "Metal", "Hard Rock" to "Rock", "Alternative; Pop" to "Alternative", "Alternative & Indie" to "Alternative",
            "Folk-Rock" to "Folk", "Worldwide" to "World", "Asian Music" to "World", "Classical Crossover" to "Classical",
            "Pop" to "Pop", "Traditional Pop" to "Pop",
            "Christian" to "Devotional", "Gospel" to "Devotional", "Devotional & Spiritual" to "Devotional", "Sufi" to "Devotional", "Tamil" to "Tamil", "Dance" to "Dance", "Blues" to "Blues",
        )
        for ((raw, family) in cases) assertEquals(family, genreFamily(raw), raw)
    }

    @Test
    fun junkAndEmptyHaveNoGenre() {
        assertNull(genreFamily(null))
        assertNull(genreFamily(""))
        assertNull(genreFamily("Genre:"))
    }
}
