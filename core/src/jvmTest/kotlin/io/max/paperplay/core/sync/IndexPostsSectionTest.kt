package io.max.paperplay.core.sync

import io.max.paperplay.core.account.ChatPost
import io.max.paperplay.core.account.IndexStore
import io.max.paperplay.core.db.libraryDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IndexPostsSectionTest {
    private val a = IndexStore(libraryDriver())
    private val b = IndexStore(libraryDriver())

    private fun post(m: Long) = ChatPost(-5, m, "u$m", "Song $m", "Artist", 100, 1000, "audio/mpeg", "s$m.mp3", 7, "Album")

    @Test fun readSongsTravelAndApplyingTwiceAddsNothing() {
        a.saveChat(-5, "Chat")
        a.upsertPosts(listOf(post(1), post(2), post(3)), 1)
        val bucket = Math.floorMod(-5L, IndexPostsSection.BUCKETS.toLong()).toInt()
        val from = IndexPostsSection(bucket, { a }, { 10L })
        val to = IndexPostsSection(bucket, { b }, { 10L })
        val file = from.build()!!
        assertEquals(3, to.apply(file).let { b.posts(-5).size })
        assertEquals(3, b.posts(-5).size)
        to.apply(file)
        assertEquals(3, b.posts(-5).size)
    }

    @Test fun nothingReadMeansNothingToSend() {
        a.saveChat(-5, "Chat")
        assertNull(IndexPostsSection(0, { a }, { 10L }).build())
    }
}
