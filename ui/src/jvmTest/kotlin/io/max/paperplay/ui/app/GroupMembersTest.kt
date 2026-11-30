package io.max.paperplay.ui.app

import io.max.paperplay.ui.state.SongUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GroupMembersTest {
    private val jailer = SongUi("j", "Jailer Theme (Instrumental)", "Anirudh Ravichander", genre = "Telugu", year = 2023)

    /** Owner, 30 Nov: Edit tags moved a song from Telugu to Tamil, but the open Telugu group kept showing it. */
    @Test
    fun aSongWhoseGenreChangesLeavesTheGroup() {
        val all = listOf(jailer, SongUi("t", "Other", "Someone", genre = "Telugu"))
        assertEquals(listOf("j", "t"), membersOf("genre:Telugu", all)!!.map { it.id })
        val edited = listOf(jailer.copy(genre = "Tamil"), all[1])
        assertEquals(listOf("t"), membersOf("genre:Telugu", edited)!!.map { it.id })
        assertEquals(listOf("j"), membersOf("genre:Tamil", edited)!!.map { it.id })
        assertEquals(listOf("j"), membersOf("language:Tamil", edited)!!.map { it.id })
        assertEquals(listOf("j"), membersOf("decade:2020s", edited)!!.map { it.id })
    }

    @Test
    fun hitsCannotBeWorkedOutAgain() = assertNull(membersOf("hits:80s hits", listOf(jailer)))
}
