package io.max.paperplay.core.dupes

import io.max.paperplay.core.account.ChatPost
import io.max.paperplay.core.account.asSong
import kotlin.test.Test
import kotlin.test.assertEquals

/** Hiding repeats leaves the best copy of each song in the lists and every other copy out, in any chat. */
class HideRepeatsTest {
    private fun song(chat: Long, id: Long, mb: Int, ext: String, title: String = "One Sun One Moon", sec: Int = 240) =
        ChatPost(chat, id, "u$chat$id", title, "Anirudh Ravichander", sec, mb * 1_000_000L, "audio/$ext", "f$id.$ext", id).asSong()

    @Test
    fun theBestCopyStaysAndTheOthersHideAcrossChats() {
        val flac = song(-100, 1, 40, "flac")
        val m4a = song(-200, 2, 22, "m4a", title = "ONE SUN ONE MOON")
        val other = song(-100, 3, 10, "mp3", title = "Hukum")
        assertEquals(setOf(m4a.unique_id), repeatsToHide(listOf(flac, m4a, other), DefaultSongRules))
    }

    @Test
    fun aLongMixIsNotAnotherCopy() {
        val album = song(-100, 1, 10, "mp3")
        val mix = song(-100, 2, 20, "mp3", sec = 480)
        assertEquals(emptySet(), repeatsToHide(listOf(album, mix), DefaultSongRules))
    }
}
