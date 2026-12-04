package io.max.paperplay.core.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoversSectionTest {
    private class Dev(val covers: MutableMap<String, Pair<Long, ByteArray>>, val here: Set<String>) {
        val saved = ArrayList<Triple<String, Long, String?>>()
        val section = CoversSection(
            stamp = { covers.values.sumOf { it.first }.toString() },
            rows = { covers.map { (id, c) -> CoverRow(id, c.first, "u-$id", c.second) } },
            localAt = { id -> if (id in here) covers[id]?.first ?: 0L else null },
            save = { id, at, bytes, url -> covers[id] = at to bytes; saved += Triple(id, at, url) },
        )
    }

    @Test fun aNewerHandChosenCoverTravelsAndApplyingTwiceChangesNothing() {
        val a = Dev(mutableMapOf("s1" to (5L to byteArrayOf(1, 2, 3)), "s2" to (9L to byteArrayOf(4))), setOf("s1", "s2"))
        val b = Dev(mutableMapOf("s1" to (7L to byteArrayOf(9))), setOf("s1", "s2"))
        val file = a.section.build()!!
        // s1 here is newer (7 > 5): kept; s2 is new here: taken
        assertEquals(1, b.section.apply(file))
        assertEquals(listOf<Triple<String, Long, String?>>(Triple("s2", 9L, "u-s2")), b.saved)
        assertEquals(0, b.section.apply(file))
        assertTrue(b.covers["s1"]!!.second.contentEquals(byteArrayOf(9)))
    }

    @Test fun aSongThisDeviceDoesNotHaveIsSkippedAndNothingBuildsEmpty() {
        val a = Dev(mutableMapOf("s1" to (5L to byteArrayOf(1))), setOf("s1"))
        val b = Dev(mutableMapOf<String, Pair<Long, ByteArray>>(), emptySet())
        assertEquals(0, b.section.apply(a.section.build()!!))
        assertNull(b.section.build())
    }
}
