package io.max.paperplay.core.metadata

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Spotify answers the phone log showed `pickExternal` turning down, and versions it must still turn down. */
class SpotifyMatchTest {
    private fun sp(title: String, artist: String, len: Int) = ExternalMatch("Spotify", title, artist, "", len)

    private fun pick(theirs: ExternalMatch, title: String, artist: String, len: Int) = pickExternal(listOf(theirs), title, artist, len)

    @Test
    fun leadingTheIsIgnoredOnTheArtist() {
        assertEquals("Carpenters", pick(sp("Rainy Days And Mondays", "Carpenters", 219), "Rainy Days And Mondays", "The Carpenters", 216)?.artist)
        assertEquals("The Platters", pick(sp("Only You", "The Platters", 160), "Only You", "Platters", 161)?.artist)
    }

    @Test
    fun anySharedArtistCounts() {
        assertEquals("Wax Motif, EJAE", pick(sp("Golden", "Wax Motif, EJAE", 195), "Golden", "EJAE, Wax Motif", 195)?.artist)
        assertNull(pick(sp("Golden", "Someone Else", 195), "Golden", "EJAE, Wax Motif", 195))
    }

    @Test
    fun originalMixIsTheSameRecording() {
        assertEquals(
            "Bump Bump Bump (Bom Bom)",
            pick(sp("Bump Bump Bump (Bom Bom)", "Wax Motif", 180), "Bump Bump Bump (Bom Bom) (Original Mix)", "Wax Motif", 180)?.title,
        )
    }

    @Test
    fun trackNumberJunkTagAndWithAreLeftOut() {
        assertEquals(
            "All The Stars (with SZA)",
            pick(sp("All The Stars (with SZA)", "Kendrick Lamar, SZA", 232), "02. All The Stars [24_44]", "Kendrick Lamar", 232)?.title,
        )
        assertEquals("Song", pick(sp("Song", "A", 200), "02 - Song", "A", 200)?.title)
    }

    @Test
    fun cutTitlesMatchOnWhatIsLeft() {
        assertEquals(
            157,
            pick(
                sp("Breaking Free - From \"High School Musical: The Musical: The Series\"/Nini, Ricky", "Olivia Rodrigo, Joshua Bassett", 157),
                "Breaking Free (From \"High School Musical: The Musical: The Series\"/Nini…", "Olivia Rodrigo", 157,
            )?.lengthSec,
        )
        assertEquals(
            222,
            pick(
                sp("Bury Me Beneath The Willow - from The Hunger Games: The Ballad of Songbirds & Snakes", "Rachel Zegler", 222),
                "Bury Me Beneath The Willow (from The Hunger Games: The Ballad of…", "Rachel Zegler", 222,
            )?.lengthSec,
        )
        // The length rule still holds, and a cut live version is not the studio song.
        assertNull(
            pick(
                sp("Bury Me Beneath The Willow - from The Hunger Games: The Ballad of Songbirds & Snakes", "Rachel Zegler", 240),
                "Bury Me Beneath The Willow (from The Hunger Games: The Ballad of…", "Rachel Zegler", 222,
            ),
        )
        assertNull(pick(sp("Here Without You", "3 Doors Down", 238), "Here Without You (Rarities Edition: Live At Cynthia Woods Mitchell…", "3 Doors Down", 306))
        assertNull(pick(sp("Here Without You", "3 Doors Down", 306), "Here Without You (Rarities Edition: Live At Cynthia Woods Mitchell…", "3 Doors Down", 306))
    }

    @Test
    fun videoWordsAreLeftOutButVersionsStayApart() {
        assertEquals(
            "Baarishein (Bashaar Remix)",
            pick(sp("Baarishein (Bashaar Remix)", "Anuv Jain", 245), "Baarishein (Bashaar Remix) Lyric Video", "Anuv Jain", 245)?.title,
        )
        assertEquals("Baarishein", pick(sp("Baarishein", "Anuv Jain", 207), "Baarishein (Official Video)", "Anuv Jain", 207)?.title)
        assertEquals("Linger", pick(sp("Linger", "The Cranberries", 274), "Linger Official Audio", "The Cranberries", 275)?.title)
        assertEquals("Song - Remastered 2011", pick(sp("Song - Remastered 2011", "A", 200), "Song", "A", 200)?.title)
        assertEquals("Song", pick(sp("Song", "A", 200), "Song (Album Version)", "A", 200)?.title)
        assertEquals("Goodbye", pick(sp("Goodbye", "Juice WRLD", 200), "Goodbye feat. Someone", "Juice WRLD", 200)?.title)
        // Different versions: same length on purpose, still no match.
        assertNull(pick(sp("Baarishein", "Anuv Jain", 245), "Baarishein (Bashaar Remix) Lyric Video", "Anuv Jain", 245))
        for (v in listOf("Song (Live)", "Song - Remix", "Song (Instrumental)", "Song - Acoustic", "Song (Slowed)", "Song - Sped Up", "Song (Extended Mix)")) {
            // A longer artist name: with "A", cleanTitle would read "- Acoustic" as the artist repeated and drop it.
            assertNull(pick(sp(v, "Zed Band", 200), "Song", "Zed Band", 200), v)
            assertNull(pick(sp("Song", "Zed Band", 200), v, "Zed Band", 200), v)
        }
    }

    @Test
    fun lengthRuleStays() {
        assertNull(pick(sp("Contact", "Kelela", 241), "Contact", "Kelela", 270))
        assertNull(pick(sp("Rainy Days And Mondays", "Carpenters", 230), "Rainy Days And Mondays", "The Carpenters", 216))
    }

    @Test
    fun youTubeChannelNamesAndArtistInTitle() {
        // Phone log 29 Nov: uploads named after the channel, with the real artist in the title.
        assertEquals("Sierra Ferrell", pick(sp("In Dreams - Alternative Version", "Sierra Ferrell", 163), "In Dreams (Alternative Version)", "Sierra Ferrell - Topic", 163)?.artist)
        assertEquals("Key Glock", pick(sp("Ambition For Cash", "Key Glock", 143), "Key Glock - Ambition For Cash (Audio)", "KeyGlockVEVO", 144)?.artist)
        assertEquals(
            "Vicetone, Cozi Zuehlsdorff",
            pick(sp("Nevada", "Vicetone, Cozi Zuehlsdorff", 209), "Vicetone - Nevada (feat. Cozi Zuehlsdorff) [Monstercat Official…", "Monstercat Uncaged", 208)?.artist,
        )
        assertNull(pick(sp("Nevada", "Someone Else", 209), "Vicetone - Nevada", "Monstercat Uncaged", 208))
    }

    @Test
    fun unmixedAlbumVersionIsTheSameRecording() {
        assertEquals("Hung Up", pick(sp("Hung Up", "Madonna", 336), "Hung Up (Unmixed Album Version)", "Madonna", 336)?.title)
        assertNull(pick(sp("Hung Up - Radio Version", "Madonna", 336), "Hung Up (Unmixed Album Version)", "Madonna", 336))
        assertEquals("Runaway (U & I)", pick(sp("Runaway (U & I)", "Galantis", 227), "Runaway (U & I) [L]", "Galantis", 227)?.title)
        assertEquals("Your Eyes", pick(sp("Your Eyes", "Barney Sku, Taqiya Zaman", 107), "Your Eyes", "Barney Sku - Topic", 107)?.title)
    }
}
