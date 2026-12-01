package io.max.paperplay.core.metadata

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SongLanguageTest {
    private fun lines(s: String, n: Int = 12) = (1..n).joinToString("\n") { "[00:${it.toString().padStart(2, '0')}.00] $s" }

    @Test
    fun titleTagWins() = assertEquals("Tamil", songLanguage("Powerhouse (From \"Coolie\") (Tamil)", lines("i love you and you love me")))

    @Test
    fun nativeScriptLyrics() {
        assertEquals("Japanese", songLanguage("Peace Sign", lines("僕らは今 走り出した 君の声が聞こえる")))
        assertEquals("Malayalam", songLanguage("Aaro Nenjil", lines("ആരോ നെഞ്ചിൽ ഒരു പാട്ടു മൂളുന്നു")))
        assertEquals("Urdu", songLanguage("Ik Lamha", lines("ایک لمحہ تیرے بنا گزرے نہیں")))
    }

    @Test
    fun latinLyricsByCommonWords() {
        assertEquals("English", songLanguage("Without Me", lines("i know that you love me and it is all on you")))
        assertEquals("Hindi", songLanguage("Mere Bina", lines("tu hi meri dil hai main tera hoon na")))
    }

    @Test
    fun unsureIsNull() {
        assertNull(songLanguage("Tank!", null))
        assertNull(songLanguage("Short", "[00:01.00] la la la"))
    }
}
