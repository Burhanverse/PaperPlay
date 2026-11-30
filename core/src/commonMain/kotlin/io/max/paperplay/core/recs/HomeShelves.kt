package io.max.paperplay.core.recs

import io.max.paperplay.core.library.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.random.Random

enum class ShelfKind { SONGS, ALBUMS, ARTISTS }

/** One row of the Home page. Albums and artists come with a cover to show that no other row has used. */
class MixShelf(
    val title: String,
    val kind: ShelfKind,
    /** The songs of a [ShelfKind.SONGS] row. */
    val songs: List<Song>,
    /** The albums or artists of the other kinds. */
    val groups: List<MixGroup> = emptyList(),
)

class MixGroup(val name: String, val cover: Song, val songs: List<Song>)

/** A generated collection for the quick tiles. */
class MixTile(
    val title: String,
    val cover: Song,
    val songs: List<Song>,
    val covers: List<Song> = listOf(cover),
    val id: String = title,
)

class HomeMix(val tiles: List<MixTile>, val shelves: List<MixShelf>)

private const val SHELF_MAX = 12
private const val SHELF_MIN = 4
private const val STALE_AFTER_MS = 30L * 24 * 3_600_000

/** Pure grid-planning helpers so neither Default nor Modern Home ever leaves an empty trailing pill slot. */
object HomeTileGrid {
    /**
     * Returns how many generated tiles to append after [pinnedCount] user-pinned items (e.g. Favorites/playlists)
     * so the combined count is even (no orphan slot in a 2-column grid) while staying near [targetTotal].
     */
    fun selectTilesForEvenGrid(pinnedCount: Int, availableTiles: Int, targetTotal: Int = 6): Int {
        if (availableTiles <= 0) return 0
        if (pinnedCount >= targetTotal) {
            return if (pinnedCount % 2 == 1) 1 else 0
        }
        val raw = minOf(availableTiles, targetTotal - pinnedCount)
        return if ((pinnedCount + raw) % 2 == 1) {
            if (availableTiles > raw) raw + 1 else (raw - 1).coerceAtLeast(0)
        } else {
            raw
        }
    }

    /** Column height for Default Home's 2+ column quick-tile grid so every column is full. */
    fun defaultColumnHeight(total: Int): Int = when {
        total <= 0 -> 1
        total <= 6 -> (total / 2).coerceAtLeast(1)
        total % 3 == 0 -> 3
        else -> 2
    }
}

object HomeShelves {
    const val ON_REPEAT_ID = "on_repeat"
    const val ON_REPEAT_TITLE = "On repeat"
    const val ON_REPEAT_WINDOW_MS = 30L * 86_400_000L
    const val ON_REPEAT_MIN_HEARD_MS = 30_000L
    const val ON_REPEAT_MIN_COUNT = 2
    const val ON_REPEAT_MAX = 50

    /**
     * Plans the Home page so nothing repeats: a song, or any song sharing its cover, appears at most once across
     * every row. Variety comes from a shuffle seeded by the [day], so the page stays put during a day and differs
     * the next. Songs in [gone] (the deletion record) are left out. Runs on [Dispatchers.Default] and is cancellable.
     */
    suspend fun plan(
        songs: List<Song>,
        recent: List<Song>,
        favorites: List<Song>,
        day: Moment,
        tileCount: Int = 6,
        gone: Map<String, Long> = emptyMap(),
        onRepeat: List<Song> = emptyList(),
        scoreOf: ((Song) -> Double)? = null,
    ): HomeMix = withContext(Dispatchers.Default) {
        val ctx = currentCoroutineContext()
        val live = songs.filter { it.unique_id !in gone }
        val random = Random(day.year * 1000 + day.month * 40 + day.day)
        val seen = HashSet<String>()
        // Songs on an album look the same on a shelf, even though each has its own file.
        fun keyOf(s: Song): String = if (s.album.isNotEmpty()) "album:${s.album}" else s.cover_path ?: s.unique_id
        fun <T> shuffled(items: Iterable<T>): List<T> = items.toMutableList().also { it.shuffle(random) }
        fun rankForDay(items: List<Song>): List<Song> {
            if (scoreOf == null) return shuffled(items)
            return items
                .map { s -> s to (scoreOf(s) + (random.nextDouble() - 0.5) * 0.12) }
                .sortedByDescending { it.second }
                .map { it.first }
        }

        // Takes up to the maximum unseen songs. Claims them only if the row is worth showing.
        fun take(pool: Iterable<Song>): List<Song>? {
            val picked = ArrayList<Song>()
            val keys = LinkedHashSet<String>()
            for (s in pool) {
                val key = keyOf(s)
                if (key in seen || !keys.add(key)) continue
                picked.add(s)
                if (picked.size == SHELF_MAX) break
            }
            if (picked.size < SHELF_MIN) return null
            seen.addAll(keys)
            return picked
        }

        fun groupBy(keyFn: (Song) -> String?): LinkedHashMap<String, MutableList<Song>> {
            val groups = LinkedHashMap<String, MutableList<Song>>()
            for (s in live) {
                val key = keyFn(s)
                if (!key.isNullOrEmpty()) groups.getOrPut(key) { ArrayList() }.add(s)
            }
            return groups
        }

        // Single-song "albums" would just repeat the song, so only real ones count.
        val albums = groupBy { it.album }.apply { entries.removeIf { e -> e.value.size < 2 } }
        val artists = groupBy { firstArtist(it.artist) }
        val genres = groupBy { io.max.paperplay.core.metadata.genreFamily(it.genre) }

        // The first unused cover in a group, claimed for it.
        fun coverFor(list: List<Song>): Song? = list.firstOrNull { seen.add(keyOf(it)) }

        val shelves = ArrayList<MixShelf>()
        fun addSongs(title: String, pool: Iterable<Song>) {
            take(pool)?.let { shelves.add(MixShelf(title, ShelfKind.SONGS, it)) }
        }

        fun groupShelf(title: String, kind: ShelfKind, pool: Iterable<Map.Entry<String, List<Song>>>): MixShelf? {
            val picked = ArrayList<MixGroup>()
            for (e in pool) {
                if (picked.size == SHELF_MAX) break
                val cover = coverFor(e.value)
                if (cover != null) picked.add(MixGroup(e.key, cover, e.value))
            }
            return if (picked.size >= SHELF_MIN) MixShelf(title, kind, emptyList(), picked) else null
        }

        fun addGroups(title: String, kind: ShelfKind, pool: Iterable<Map.Entry<String, List<Song>>>) {
            groupShelf(title, kind, pool)?.let { shelves.add(it) }
        }

        addSongs("Recently played", recent.filter { it.unique_id !in gone })

        // "On repeat" is placed first among generated tiles when >= 4 live songs qualify, using up to 4 unseen collage covers.
        val tiles = ArrayList<MixTile>()
        val liveRepeat = onRepeat
            .asSequence()
            .filter { it.unique_id !in gone }
            .distinctBy { it.unique_id }
            .take(ON_REPEAT_MAX)
            .toList()
        if (tileCount > 0 && liveRepeat.size >= SHELF_MIN) {
            val repeatCovers = ArrayList<Song>(4)
            for (s in liveRepeat) {
                if (seen.add(keyOf(s))) {
                    repeatCovers += s
                    if (repeatCovers.size == 4) break
                }
            }
            if (repeatCovers.isNotEmpty()) {
                tiles += MixTile(ON_REPEAT_TITLE, repeatCovers.first(), liveRepeat, covers = repeatCovers, id = ON_REPEAT_ID)
            }
        }

        // Chosen here, though shown further down: each album can only appear once on the page, and rows of songs
        // would otherwise use them all up first.
        val albumRow = groupShelf("Albums", ShelfKind.ALBUMS, shuffled(albums.entries))
        ctx.ensureActive()

        // Collections for the tiles, which name a whole group rather than one song.
        val topGenres = genres.entries.sortedByDescending { it.value.size }
        val tilePool = buildList {
            for (g in shuffled(topGenres.filter { it.value.size >= SHELF_MIN }.take(8))) add("${g.key} mix" to rankForDay(g.value))
            for (a in shuffled(artists.entries.filter { it.value.size >= SHELF_MIN })) add("${a.key} mix" to rankForDay(a.value))
        }
        for ((title, list) in tilePool) {
            if (tiles.size == tileCount) break
            val cover = coverFor(list)
            if (cover != null) tiles.add(MixTile(title, cover, list))
        }

        addSongs("Picked for today", shuffled(live.filter { it.last_played_at == null }))

        // What's been played lately decides what to suggest more of.
        val liveRecent = recent.filter { it.unique_id !in gone }
        val recentArtists = liveRecent.mapTo(LinkedHashSet()) { firstArtist(it.artist) }
        for (a in recentArtists.filter { (artists[it]?.size ?: 0) >= SHELF_MIN }.take(2)) {
            addSongs("More from $a", shuffled(artists.getValue(a)))
        }

        albumRow?.let { shelves.add(it) }
        addSongs("Recently added", live)

        val recentGenres = liveRecent.mapNotNullTo(LinkedHashSet()) { io.max.paperplay.core.metadata.genreFamily(it.genre) }
        val genre = recentGenres.firstOrNull { (genres[it]?.size ?: 0) >= SHELF_MIN }
        if (genre != null) addSongs("More $genre", shuffled(genres.getValue(genre)))
        ctx.ensureActive()

        addGroups("Artists", ShelfKind.ARTISTS, shuffled(artists.entries.filter { it.value.size >= 2 }))
        addSongs("Your favorites", shuffled(favorites.filter { it.unique_id !in gone }))

        val stale = day.epochMs - STALE_AFTER_MS
        addSongs(
            "Back in rotation",
            live.filter { it.last_played_at != null && it.last_played_at < stale }.sortedBy { it.last_played_at ?: Long.MAX_VALUE },
        )

        // Whatever hasn't appeared yet, so the page keeps offering something new.
        addSongs("More to explore", shuffled(live))

        HomeMix(tiles, shelves)
    }
}
