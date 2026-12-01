package io.max.paperplay.core.sync

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Random library states of several devices. Every device stamps its edits with its own clock, so two devices never share a stamp for the
 * same field (stamp = n * k + device); a playlist's import link and waiting list are the same wherever they are known.
 */
class MergePropertyTest {
    private val songs = (0 until 12).map { "s$it" }
    private val lists = (0 until 4).map { "p$it" }

    private fun state(r: Random, device: Int, devices: Int): LibraryState {
        fun stamp() = r.nextLong(1, 1000) * devices + device
        val s = songs.filter { r.nextInt(3) > 0 }.associateWith {
            SongSync("t-$it-$device", r.nextBoolean(), stamp(), r.nextBoolean(), stamp(), r.nextLong(0, 20), r.nextLong(0, 5),
                if (r.nextBoolean()) r.nextLong(1, 10_000) else null)
        }
        val gone = songs.filter { r.nextInt(6) == 0 }.associateWith { r.nextLong(1, 10_000) }
        val p = lists.filter { r.nextBoolean() }.associateWith { u ->
            PlaylistSync(
                "n-$u-$device", stamp(), if (r.nextInt(5) == 0) stamp() else null,
                songs.filter { r.nextInt(3) == 0 }.associateWith { val a = stamp(); ItemSync(a, if (r.nextBoolean()) a + devices * r.nextLong(1, 50) else null) },
                if (r.nextBoolean()) "https://example.org/$u" else null,
                if (r.nextBoolean()) listOf(MissingSync("k-$u", "T", "A", 200, 1, null)) else emptyList(),
            )
        }
        return LibraryState(s, gone, p)
    }

    private fun <T> permutations(l: List<T>): List<List<T>> =
        if (l.size <= 1) listOf(l) else l.indices.flatMap { i -> permutations(l.take(i) + l.drop(i + 1)).map { listOf(l[i]) + it } }

    @Test fun mergeIsIdempotent() {
        val r = Random(11)
        repeat(500) {
            val local = state(r, 0, 2)
            val remote = state(r, 1, 2)
            val once = mergeLibrary(local, remote)
            assertEquals(once, mergeLibrary(once, remote))
            assertEquals(once, mergeLibrary(once, once))
        }
    }

    @Test fun mergeDoesNotDependOnOrder() {
        val r = Random(12)
        repeat(300) {
            val local = state(r, 0, 4)
            val remotes = (1..3).map { state(r, it, 4) }
            val results = permutations(remotes).map { order -> order.fold(local) { acc, x -> mergeLibrary(acc, x) } }
            for (x in results) assertEquals(results.first(), x)
        }
    }

    @Test fun mergeNeverLosesASongThatIsNotGone() {
        val r = Random(13)
        repeat(500) {
            val all = (0 until 3).map { state(r, it, 3) }
            val merged = all.drop(1).fold(all.first()) { acc, x -> mergeLibrary(acc, x) }
            for (k in all.flatMap { it.songs.keys }) {
                assertTrue(k in merged.songs || k in merged.gone, "$k was lost")
            }
            // Only the deletion record removes songs.
            for (k in merged.gone.keys) assertTrue(k !in merged.songs)
        }
    }
}
