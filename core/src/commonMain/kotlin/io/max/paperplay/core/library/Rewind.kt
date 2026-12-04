package io.max.paperplay.core.library

import io.max.paperplay.core.app.dayOf
import io.max.paperplay.core.metadata.genreFamily
import io.max.paperplay.core.metadata.isCompilationAlbum
import io.max.paperplay.core.metadata.splitArtists
import io.max.paperplay.core.sync.ListenRow

/** What Rewind needs to know about a library song. */
data class RewindSong(
    val uid: String, val title: String, val artist: String, val album: String, val genre: String?,
    val favorite: Boolean, val favoriteAt: Long,
)

data class RewindSongTotal(val song: RewindSong, val ms: Long, val plays: Long)
data class RewindName(val name: String, val ms: Long)
data class RewindAlbum(val album: String, val artist: String, val ms: Long)
data class RewindGenre(val name: String, val ms: Long, val percent: Int)
data class RewindDay(val day: String, val ms: Long)

/** One year of listening, summed over every device. */
data class RewindData(
    val year: Int,
    val totalMs: Long,
    /** Songs heard to at least 90 %. */
    val fullPlays: Long,
    val distinctSongs: Int,
    val distinctArtists: Int,
    val activeDays: Int,
    val longestStreak: Int,
    /** Devices that listened this year (the device ids in the listening rows). */
    val devices: Int,
    /** Milliseconds per month, January first. */
    val monthMs: List<Long>,
    val busiestDay: RewindDay?,
    val topSongs: List<RewindSongTotal>,
    val topArtists: List<RewindName>,
    val topAlbums: List<RewindAlbum>,
    val topGenres: List<RewindGenre>,
    /** Songs first heard this year (no listen in any earlier year, on any device). */
    val newSongs: Int,
    val topNewSong: RewindSongTotal?,
    /** Songs made a favourite this year that still are, most listened first. */
    val newFavorites: List<RewindSongTotal>,
    /** Milliseconds per listening day ("2026-12-04", UTC like `listen_stats`), for the calendar. */
    val dayMs: Map<String, Long> = emptyMap(),
)

const val REWIND_TOP = 10

/**
 * Builds Rewind for [year] from the listening rows of every device ([rows], `listen_stats`). Rows are per device, so adding them
 * up counts every listen once; LAN and Telegram sync copy every device's rows to every device, so each device gets the same answer.
 * Days are the UTC days `listen_stats` is kept in. Ties are broken by name or id, so the order is the same everywhere.
 */
fun computeRewind(year: Int, rows: List<ListenRow>, songs: List<RewindSong>): RewindData {
    val prefix = "${year.toString().padStart(4, '0')}-"
    val byId = songs.associateBy { it.uid }
    val songMs = HashMap<String, Long>()
    val songPlays = HashMap<String, Long>()
    val dayMs = HashMap<String, Long>()
    val firstDay = HashMap<String, String>()
    val devices = HashSet<String>()
    for (r in rows) {
        if (r.ms <= 0L && r.plays <= 0L) continue
        val first = firstDay[r.key]
        if (first == null || r.day < first) firstDay[r.key] = r.day
        if (!r.day.startsWith(prefix)) continue
        songMs[r.key] = (songMs[r.key] ?: 0L) + r.ms
        songPlays[r.key] = (songPlays[r.key] ?: 0L) + r.plays
        dayMs[r.day] = (dayMs[r.day] ?: 0L) + r.ms
        devices += r.origin
    }

    val totals = songMs.keys.mapNotNull { k -> byId[k]?.let { RewindSongTotal(it, songMs[k]!!, songPlays[k] ?: 0L) } }
        .sortedWith(compareByDescending<RewindSongTotal> { it.ms }.thenByDescending { it.plays }.thenBy { it.song.uid })

    val artistMs = HashMap<String, Long>()
    val albumMs = HashMap<String, Pair<String, Long>>()
    val genreMs = HashMap<String, Long>()
    for (t in totals) {
        for (a in splitArtists(t.song.artist).distinct()) artistMs[a] = (artistMs[a] ?: 0L) + t.ms
        val album = t.song.album.trim()
        if (album.isNotEmpty() && !isCompilationAlbum(album)) {
            val cur = albumMs[album]
            albumMs[album] = (cur?.first ?: t.song.artist) to ((cur?.second ?: 0L) + t.ms)
        }
        genreFamily(t.song.genre)?.takeIf { !it.equals("unknown", ignoreCase = true) }?.let { g -> genreMs[g] = (genreMs[g] ?: 0L) + t.ms }
    }
    val taggedMs = genreMs.values.sum()

    val months = LongArray(12)
    for ((day, ms) in dayMs) day.substring(5, 7).toIntOrNull()?.takeIf { it in 1..12 }?.let { months[it - 1] += ms }

    val activeDays = dayMs.keys.mapNotNull(::epochDayOf).sorted()
    var longest = 0
    var run = 0
    var prev = Long.MIN_VALUE
    for (d in activeDays) {
        run = if (d == prev + 1) run + 1 else 1
        if (run > longest) longest = run
        prev = d
    }

    val newOnes = totals.filter { firstDay[it.song.uid]?.startsWith(prefix) == true }
    val favorites = songs.filter { it.favorite && it.favoriteAt > 1L && dayOf(it.favoriteAt).startsWith(prefix) }
        .map { s -> RewindSongTotal(s, songMs[s.uid] ?: 0L, songPlays[s.uid] ?: 0L) }
        .sortedWith(compareByDescending<RewindSongTotal> { it.ms }.thenByDescending { it.song.favoriteAt }.thenBy { it.song.uid })

    return RewindData(
        year = year,
        totalMs = dayMs.values.sum(),
        fullPlays = songPlays.values.sum(),
        distinctSongs = songMs.size,
        distinctArtists = artistMs.size,
        activeDays = dayMs.size,
        longestStreak = longest,
        devices = devices.size,
        monthMs = months.toList(),
        busiestDay = dayMs.entries.maxWithOrNull(compareBy<Map.Entry<String, Long>> { it.value }.thenByDescending { it.key })?.let { RewindDay(it.key, it.value) },
        topSongs = totals.take(REWIND_TOP),
        topArtists = artistMs.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(REWIND_TOP).map { RewindName(it.key, it.value) },
        topAlbums = albumMs.entries.sortedWith(compareByDescending<Map.Entry<String, Pair<String, Long>>> { it.value.second }.thenBy { it.key })
            .take(REWIND_TOP).map { RewindAlbum(it.key, it.value.first, it.value.second) },
        topGenres = genreMs.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(5).map { RewindGenre(it.key, it.value, ((it.value * 100.0) / taggedMs).toInt()) },
        newSongs = newOnes.size,
        topNewSong = newOnes.firstOrNull(),
        newFavorites = favorites,
        dayMs = dayMs.toMap(),
    )
}

/** Years that have listening, newest first. */
fun rewindYears(rows: List<ListenRow>): List<Int> =
    rows.asSequence().filter { it.ms > 0L || it.plays > 0L }.mapNotNull { it.day.take(4).toIntOrNull() }.distinct().sortedDescending().toList()

/** Days since 1970-01-01 for "YYYY-MM-DD", the inverse of [dayOf]. */
internal fun epochDayOf(day: String): Long? {
    if (day.length != 10 || day[4] != '-' || day[7] != '-') return null
    val y0 = day.substring(0, 4).toLongOrNull() ?: return null
    val m = day.substring(5, 7).toLongOrNull()?.takeIf { it in 1..12 } ?: return null
    val d = day.substring(8, 10).toLongOrNull()?.takeIf { it in 1..31 } ?: return null
    val y = if (m <= 2) y0 - 1 else y0
    val era = y.floorDiv(400L)
    val yoe = y - era * 400
    val doy = (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146_097 + doe - 719_468
}

/**
 * The year Rewind must be switched back on for, or null. From 1 December ([today] is "2026-12-01", UTC like `listen_stats`) it comes
 * back on once a year, so the whole year can be seen, even if it was turned off; [lastAutoYear] is the year this last happened,
 * so turning it off again in December keeps it off.
 */
fun rewindDueYear(today: String, lastAutoYear: Int?): Int? {
    val year = today.substring(0, 4).toIntOrNull() ?: return null
    val month = today.substring(5, 7).toIntOrNull() ?: return null
    return if (month == 12 && lastAutoYear != year) year else null
}
