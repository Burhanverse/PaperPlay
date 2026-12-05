package io.max.paperplay.core.app

import io.max.paperplay.core.integrations.HttpFetcher
import io.max.paperplay.core.integrations.HttpRequest
import io.max.paperplay.core.integrations.HttpResponse
import io.max.paperplay.core.library.EnrichState
import io.max.paperplay.core.library.Song
import io.max.paperplay.core.library.laterStamp
import io.max.paperplay.core.metadata.CoverOption
import io.max.paperplay.core.metadata.ExternalMatch
import io.max.paperplay.core.metadata.MbMatch
import io.max.paperplay.core.metadata.MetadataOption
import io.max.paperplay.core.metadata.busyDelay
import io.max.paperplay.core.metadata.cleanTitle
import io.max.paperplay.core.metadata.firstArtist
import io.max.paperplay.core.metadata.httpsUrl
import io.max.paperplay.core.metadata.musicBrainzQuery
import io.max.paperplay.core.metadata.pickExternal
import io.max.paperplay.core.metadata.pickMatch
import io.max.paperplay.core.metadata.releaseGroupOf
import io.max.paperplay.core.metadata.searchTitle
import io.max.paperplay.core.metadata.userAgent
import io.max.paperplay.core.metadata.extraStorefronts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Clock

/** Song-info run progress: [done] looked up so far of [total], and the song being looked up. */
data class EnrichProgress(val done: Int, val total: Int, val current: String)

/** A service answered "busy" (503 or 429); ask again later. */
private class ServiceBusy : Exception()

/**
 * Looks songs up online and writes what it finds back to the library. Deezer first, then Spotify (only with the owner's own
 * sign-in); when neither is sure, MusicBrainz, Deezer and TheAudioDB are asked at once, then iTunes and LRCLIB when none has a
 * safe match. The best safe result wins and the others fill its gaps (year, genre, cover). Several songs are looked up in parallel.
 * Last.fm, Discogs and Genius need keys and are not used here. Also backs the manual picker (search,
 * apply a result, set a cover). Covers themselves are fetched by [CoverService].
 */
class MetadataEnricher(
    /** [CoverService.writeCoverFile]: the one place cover files are written. */
    private val writeCover: (uid: String, bytes: ByteArray) -> String?,
    private val repo: LibraryRepository,
    private val http: HttpFetcher,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val mbIntervalMs: Long = 1100L,
    private val itunesIntervalMs: Long = 3500L,
    private val retryAfterMs: Long = 60_000L,
    private val maxBusyRetries: Int = 6,
    private val workers: Int = 4,
    private val deezerIntervalMs: Long = 150L,
    private val audioDbIntervalMs: Long = 2100L,
    private val mbBusyDelayMs: Long = 2000L,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Lines for the Activity log (Song info): each song's result, which sources failed, and why a run stopped. */
    @Volatile var log: (String) -> Unit = {}
    private var worker: Job? = null
    private var retryJob: Job? = null
    @Volatile private var stopped = false
    @Volatile private var failures = 0
    private val mbGate = Gate(mbIntervalMs)
    private val itunesGate = Gate(itunesIntervalMs)
    private val deezerGate = Gate(deezerIntervalMs)
    private val audioDbGate = Gate(audioDbIntervalMs)
    private val lrclibGate = Gate(300L)
    @Volatile private var lrclibUntil = 0L // no LRCLIB requests before this time (after a 429)
    @Volatile private var deezerHiddenUntil = 0L // Deezer's search shows nothing here (not offered in this country) until this time

    /**
     * Searches Spotify for a song with the owner's own sign-in; set by the app. Returns null when not signed in or Spotify asked to
     * wait, and the source is then left out without a word.
     */
    @Volatile var spotifySearch: (suspend (String) -> List<ExternalMatch>?)? = null

    /** Spaces calls to one service so its rate limit is kept however many workers ask. */
    private inner class Gate(private val interval: Long) {
        private val lock = Mutex()
        private var next = 0L
        suspend fun pass() {
            val wait = lock.withLock {
                val now = clock()
                val at = maxOf(now, next)
                next = at + interval
                at - now
            }
            if (wait > 0) delay(wait)
        }
    }

    private class Dz(val match: ExternalMatch, val albumId: Long?)
    private val groups = HashMap<String, String?>()
    private val groupMutex = Mutex() // several workers look releases up at once

    private val _running = MutableStateFlow(false)

    /** True while the song-info run is going. */
    val running: StateFlow<Boolean> = _running

    private val _progress = MutableStateFlow<EnrichProgress?>(null)

    /** Progress of the current run, null when idle. The Tasks page shows it. */
    val progress: StateFlow<EnrichProgress?> = _progress

    private val _failure = MutableStateFlow<String?>(null)

    /** Why the last run stopped early (offline, service busy); null otherwise. It retries by itself. */
    val failure: StateFlow<String?> = _failure

    /** Songs not yet looked up. */
    fun waiting(): Int = repo.repo.db.songsQueries.countPendingToEnrich().executeAsOne().toInt()

    /** Ends the run after the song being looked up. [kick] starts it again. */
    fun stop() {
        stopped = true
        retryJob?.cancel()
    }

    /** Looks up pending songs one by one. Safe to call repeatedly; stops on a network failure and tries again later. */
    fun kick() {
        if (worker?.isActive == true) return
        stopped = false
        retryJob?.cancel()
        worker = scope.launch {
            _running.value = true
            repo.enrichRunning.value = true
            try {
                runPending()
                if (!stopped && !genresFilled) { genresFilled = true; runCatching { fillGenres() }; runCatching { refineLabelGenres() } }
            } finally {
                _running.value = false
                repo.enrichRunning.value = false
                _progress.value = null
            }
        }
    }

    private suspend fun runPending() {
        val lock = Mutex()
        val seen = HashSet<String>()
        val queue = ArrayDeque<Song>()
        val unsaved = ArrayList<Pair<String, (Song) -> Song>>()
        var done = 0
        var total = waiting()
        var lastProgress = 0L
        var lastFlush = clock()
        var failed: String? = null

        // Saves the collected results in one transaction (one change signal). Call under [lock].
        fun flush() {
            if (unsaved.isEmpty()) return
            val rows = unsaved.mapNotNull { (uid, change) ->
                repo.songByUniqueId(uid)?.takeIf { it.enrich_state == EnrichState.PENDING }?.let(change)
            }
            unsaved.clear()
            repo.replaceSongs(rows)
            lastFlush = clock()
            total = done + waiting()
        }

        coroutineScope {
            repeat(workers.coerceAtLeast(1)) {
                launch {
                    var busy = 0
                    while (!stopped && failed == null) {
                        val song = lock.withLock {
                            if (queue.isEmpty()) {
                                repo.repo.db.songsQueries.pendingToEnrich(0).executeAsList()
                                    .filter { it.unique_id !in seen }.forEach { queue.addLast(it) }
                            }
                            queue.removeFirstOrNull()?.also { seen += it.unique_id }
                        } ?: break
                        lock.withLock {
                            val now = clock()
                            if (done % 10 == 0 || now - lastProgress >= 1000L) {
                                lastProgress = now
                                _progress.value = EnrichProgress(done, maxOf(total, done), song.title)
                            }
                        }
                        try {
                            val change = lookup(song)
                            lock.withLock {
                                if (change != null) unsaved += song.unique_id to change
                                done++
                                failures = 0
                                _failure.value = null
                                if (unsaved.size >= 20 || clock() - lastFlush >= 10_000L) flush()
                            }
                            busy = 0
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: ServiceBusy) {
                            lock.withLock { queue.addFirst(song) }
                            if (busy >= maxBusyRetries) { failed = "A lookup service is busy"; break }
                            delay(busyDelay(busy++))
                        } catch (e: Exception) {
                            failed = "No connection"
                        }
                    }
                }
            }
        }
        // Also reached when the run is cancelled: what was looked up is kept.
        lock.withLock { flush() }
        failed?.let { giveUp(it) } ?: run { if (!stopped) _failure.value = null }
    }

    @Volatile private var genresFilled = false

    /**
     * Gives a genre to songs that were looked up but got none (MusicBrainz and LRCLIB send none). First from the artist's other songs,
     * when most of them share one kind of music (no network); then from iTunes, once per song (the ids asked are kept in a pref).
     * The genre a person typed is never touched.
     */
    suspend fun fillGenres() {
        val all = repo.repo.db.songsQueries.allSongs().executeAsList()
        val missing = all.filter { it.genre.isNullOrBlank() && !it.user_edited && it.enrich_state != EnrichState.PENDING }
        if (missing.isEmpty()) return
        fun artistKey(a: String) = io.max.paperplay.core.metadata.splitArtistsClean(a).firstOrNull()?.lowercase()
        val known = all.filter { !it.genre.isNullOrBlank() }.groupBy { artistKey(it.artist) }
        val left = ArrayList<Song>()
        var filled = 0
        for (s in missing) {
            val theirs = known[artistKey(s.artist)].orEmpty()
            val top = theirs.groupBy { io.max.paperplay.core.metadata.genreFamily(it.genre) }.filterKeys { it != null }.maxByOrNull { it.value.size }
            if (top != null && top.value.size >= 2 && top.value.size * 10 >= theirs.size * 6) {
                val name = top.value.groupingBy { it.genre!! }.eachCount().maxBy { it.value }.key
                repo.updateCover(uniqueId = s.unique_id, genre = name, notify = false)
                filled++
            } else left += s
        }
        val tried = repo.pref(GENRE_TRIED_PREF).orEmpty().split(',').filter { it.isNotEmpty() }.toMutableSet()
        var asked = 0
        for (s in left) {
            if (stopped) break
            if (s.unique_id in tried || s.artist.isBlank() || s.artist == "Unknown artist") continue
            val term = "${searchTitle(cleanTitle(s.title, s.artist))} ${firstArtist(s.artist)}"
            val hit = try { itunesMatch(term, s.title, s.artist, s.duration_sec.toInt()) } catch (e: CancellationException) { throw e } catch (e: Exception) { break }
            hit?.genre?.takeIf { it.isNotBlank() }?.let { repo.updateCover(uniqueId = s.unique_id, genre = it, notify = false); filled++ }
            tried += s.unique_id
            if (++asked % 20 == 0) { repo.setPref(GENRE_TRIED_PREF, tried.joinToString(",")); repo.invalidate() }
        }
        repo.setPref(GENRE_TRIED_PREF, tried.joinToString(","))
        repo.invalidate()
        log("Genres filled for $filled of ${missing.size} songs that had none")
        io.max.paperplay.player.PlayLog.log("lookup", "genres filled for $filled of ${missing.size} songs that had none (${missing.size - left.size} from the artist's other songs, $asked asked online)")
    }

    /**
     * Songs whose genre is only a store's label (Christian, Worldwide...; see isLabelGenre) get the style Deezer gives their album, when that is a
     * real style ("R&B", "Rock") and not another label. Asked once per song (`genre_refined` pref); a genre a person typed is never touched.
     */
    suspend fun refineLabelGenres() {
        val songs = repo.repo.db.songsQueries.allSongs().executeAsList().filter { !it.user_edited && io.max.paperplay.core.metadata.isLabelGenre(it.genre) }
        if (songs.isEmpty()) return
        val tried = repo.pref(GENRE_REFINED_PREF).orEmpty().split(',').filter { it.isNotEmpty() }.toMutableSet()
        var changed = 0
        for (s in songs) {
            if (stopped) break
            if (s.unique_id in tried) continue
            val term = "${searchTitle(cleanTitle(s.title, s.artist))} ${firstArtist(s.artist)}"
            val style = try {
                val list = deezerRaw(term)
                val hit = pickExternal(list.map { it.match }, s.title, s.artist, s.duration_sec.toInt())
                list.firstOrNull { it.match === hit }?.albumId?.let { deezerAlbum(it).first }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { break }
            tried += s.unique_id
            if (style != null && !io.max.paperplay.core.metadata.isLabelGenre(style) && io.max.paperplay.core.metadata.genreFamily(style) != "Devotional") {
                repo.updateCover(uniqueId = s.unique_id, genre = style, notify = false)
                changed++
            }
        }
        repo.setPref(GENRE_REFINED_PREF, tried.joinToString(","))
        repo.invalidate()
        log("Store label genres (Christian, Worldwide...) changed to the album's style: $changed of ${songs.size}")
        io.max.paperplay.player.PlayLog.log("lookup", "store label genres re-filed by style: $changed of ${songs.size}")
    }

    /** Waits 1x, 5x then 30x [retryAfterMs] (1 min, 5 min, 30 min) between tries while lookups keep failing. */
    private fun giveUp(why: String) {
        _failure.value = why
        log("Stopped: $why. Trying again in ${retryAfterMs * when (failures) { 0 -> 1L; 1 -> 5L; else -> 30L } / 60_000} min")
        if (stopped) return
        val wait = retryAfterMs * when (failures) { 0 -> 1L; 1 -> 5L; else -> 30L }
        failures++
        retryJob = scope.launch {
            delay(wait)
            kick()
        }
    }

    /** Looks one song up and writes the result. Throws when nothing could be asked, so it is asked again. */
    suspend fun enrich(song: Song) {
        val change = lookup(song) ?: return
        val row = repo.songByUniqueId(song.unique_id)?.takeIf { it.enrich_state == EnrichState.PENDING } ?: return
        repo.replaceSong(change(row))
    }

    /**
     * Looks one song up online. The result is a change to apply to the row as it is when saved (so a cover or
     * edit made meanwhile is kept), or null when there is nothing to save. Throws when nothing could be asked.
     */
    private suspend fun lookup(song: Song): ((Song) -> Song)? {
        val fresh = repo.songByUniqueId(song.unique_id) ?: return null
        if (fresh.enrich_state != EnrichState.PENDING) return null
        if (fresh.user_edited) return { it.copy(enrich_state = EnrichState.DONE) }
        val title = fresh.title
        val artist = fresh.artist
        val dur = fresh.duration_sec.toInt()
        val known = knownArtist(artist)
        val term = searchTerm(title, artist)
        // Deezer answers fast, and its hit is checked on title, artist and length. When it is sure of the song, the slow sources are
        // skipped (MusicBrainz is limited to one request a second and AudioDB to one every two), so most songs take a fraction of a
        // second instead of waiting in line. When Deezer is not sure (or shows nothing in this country), Spotify is asked next, the
        // same way. A song neither is sure of still asks every source, as before.
        val fast = repo.pref("lookups_fast") != "false"
        val dzFirst = if (fast) probe(15_000) { deezerRaw(term) } else null
        val dzSure = dzFirst?.getOrNull()?.let { l -> pickExternal(l.map { it.match }, title, artist, dur) } != null
        val spR = if (dzSure) null else probe(15_000) { spotify(term) }
        val spList = spR?.getOrNull().orEmpty()
        val spHit = pickExternal(spList, title, artist, dur)
        // Also when Deezer was not asked (it shows nothing in some countries): a sure Spotify hit skips the slow sources. Requiring a Deezer
        // answer here sent every Spotify hit through MusicBrainz and AudioDB anyway, which made lookups crawl (owner's phone, 29 Nov).
        val (mbR, dzR, adbR) = if (dzSure || spHit != null) {
            Triple(Result.success(emptyList<MbMatch>()), dzFirst ?: Result.success(emptyList()), Result.success(emptyList<ExternalMatch>()))
        } else coroutineScope {
            val mb = async { probe(45_000) { search(title, artist) } }
            val dz = if (dzFirst != null) null else async { probe(15_000) { deezerRaw(term) } }
            val adb = async { probe(15_000) { audioDb(searchTitle(cleanTitle(title, artist)), firstArtist(artist)) } }
            Triple(mb.await(), dzFirst ?: dz!!.await(), adb.await())
        }
        val match = mbR.getOrNull()?.let { pickMatch(it, dur) }
        val dzList = dzR.getOrNull() ?: emptyList()
        val dzHit = pickExternal(dzList.map { it.match }, title, artist, dur)
        val adbHit = adbR.getOrNull()?.let { pickExternal(it, title, artist, dur) }
        var itunesHit: ExternalMatch? = null
        var itunesFailed = false
        if (match == null && dzHit == null && spHit == null && adbHit == null) {
            val r = probe(45_000) { itunesMatch(term, title, artist, dur) }
            itunesHit = r.getOrNull()
            itunesFailed = r.isFailure
        }
        // LRCLIB (a lyrics library) knows many songs the others do not, such as film songs, with artist, album and length.
        var lrclibHit: ExternalMatch? = null
        var relaxedHit: ExternalMatch? = null
        var lrclibList: List<ExternalMatch> = emptyList()
        var guessHit: ExternalMatch? = null
        if (match == null && dzHit == null && spHit == null && adbHit == null && itunesHit == null) {
            val lr = probe(15_000) { lrclib(searchTitle(cleanTitle(title, artist)), artist) }
            lrclibList = lr.getOrNull().orEmpty()
            lrclibHit = pickExternal(lrclibList, title, artist, dur)
            if (lrclibHit == null && !known) {
                // A song with no artist: first the file name read as "Artist - Title" (either way round), then the title alone when
                // every result with that exact title is by one artist, then the closest title within 8 seconds of its length.
                guessHit = fromFileName(fresh.file_name, title, dur)
                    ?: io.max.paperplay.core.metadata.pickTitleOnly(
                        dzList.map { it.match } + spList + lrclibList + mbR.getOrNull().orEmpty().map { it.asExternal() }, title, dur,
                    )
                if (guessHit == null) relaxedHit = io.max.paperplay.core.metadata.pickRelaxed(dzList.map { it.match } + spList + lrclibList, title, dur)
            }
        }
        // Many uploads are named "Title - Artist" but are read as "Artist - Title" (and some tags are filled the wrong way round), so the two
        // are swapped. When nothing matched, try them the other way round.
        var swappedHit: ExternalMatch? = null
        if (match == null && dzHit == null && spHit == null && adbHit == null && itunesHit == null && lrclibHit == null && relaxedHit == null &&
            guessHit == null && known
        ) {
            val sTerm = searchTerm(artist, title)
            val sList = probe(15_000) { deezerRaw(sTerm) }.getOrNull().orEmpty().map { it.match } +
                probe(15_000) { spotify(sTerm) }.getOrNull().orEmpty() +
                probe(15_000) { lrclib(searchTitle(cleanTitle(artist, title)), title) }.getOrNull().orEmpty()
            swappedHit = pickExternal(sList, artist, title, dur)
        }
        if (match == null) io.max.paperplay.player.PlayLog.log(
            "lookup",
            "\"$title\" by \"$artist\" ${dur}s: MusicBrainz ${mbR.describe { it.size }}, Deezer ${if (deezerHidden()) "hidden in this country" else dzR.describe { it.size }}" +
                ", Spotify ${spR?.let { r -> if (r.isSuccess && r.getOrNull() == null) "off" else r.describe { it.orEmpty().size } } ?: "not asked"}, AudioDB ${adbR.describe { it.size }}" +
                (if (itunesFailed) ", iTunes failed" else "") + ", LRCLIB ${lrclibList.size}" + (if (swappedHit != null) ", swapped title and artist" else "") +
                // Spotify's first answers when none was taken, so a rejected match can be read in the log (title, artist, length).
                (if (spHit == null && spList.isNotEmpty()) ", Spotify had: " + spList.take(3).joinToString(" | ") { "${it.title} / ${it.artist} / ${it.lengthSec}s" } else "") +
                " -> " + (dzHit ?: spHit ?: adbHit ?: itunesHit ?: lrclibHit ?: guessHit ?: relaxedHit ?: swappedHit)?.let { "${it.source}: ${it.artist} - ${it.title} (${it.lengthSec}s)" }.orEmpty().ifEmpty { "no match" },
        )
        val primary = dzHit ?: spHit ?: adbHit ?: itunesHit ?: lrclibHit ?: guessHit ?: relaxedHit ?: swappedHit
        if (match == null && primary == null) {
            if (mbR.exceptionOrNull() is ServiceBusy) throw ServiceBusy()
            if (mbR.isFailure && dzR.isFailure && itunesFailed) throw (mbR.exceptionOrNull() ?: IllegalStateException("offline"))
        }
        // Gaps in the winner are filled from the other safe hits.
        val extras = listOfNotNull(dzHit, spHit, adbHit, itunesHit, lrclibHit, guessHit, relaxedHit, swappedHit)
        var genre = extras.firstNotNullOfOrNull { it.genre }
        var year = match?.year ?: extras.firstNotNullOfOrNull { it.year }
        var coverUrl = extras.firstNotNullOfOrNull { it.coverUrl }
        // Where Deezer's search shows nothing, the same recording can still be read by its ISRC (from MusicBrainz or Spotify): its
        // album gives the genre and year, and its cover fills a gap. It only fills gaps; the matched song stays as it is.
        var dzAlbumId = dzList.firstOrNull { it.match === dzHit }?.albumId
        if (dzHit == null && (genre == null || year == null || coverUrl == null) && (match != null || primary != null)) {
            val isrc = match?.isrc ?: extras.firstNotNullOfOrNull { it.isrc }
            if (isrc != null) {
                val d = probe(10_000) { deezerIsrc(isrc) }.getOrNull()
                if (d != null) {
                    dzAlbumId = d.albumId
                    year = year ?: d.match.year
                    coverUrl = coverUrl ?: d.match.coverUrl
                }
            }
        }
        val albumId = dzAlbumId
        // Spotify gives no genre: one quick iTunes search fills it for a song another source matched.
        if (genre == null && primary != null && itunesHit == null) {
            genre = probe(15_000) { itunesMatch(term, title, artist, dur) }.getOrNull()?.genre
        }
        if ((genre == null || year == null) && albumId != null) {
            val d = probe(10_000) { deezerAlbum(albumId) }.getOrNull()
            if (d != null) { genre = genre ?: d.first; year = year ?: d.second }
        }
        // MusicBrainz and LRCLIB send no genre, and a matched song is never looked up again, so ask iTunes for it now.
        if (genre == null && (match != null || primary != null) && itunesHit == null) {
            genre = probe(20_000) { itunesMatch(term, title, artist, dur) }.getOrNull()?.genre?.takeIf { it.isNotBlank() }
        }
        run {
            val failedSources = listOfNotNull(
                "MusicBrainz".takeIf { mbR.isFailure }, "Deezer".takeIf { dzR.isFailure }, "Spotify".takeIf { spR?.isFailure == true },
                "AudioDB".takeIf { adbR.isFailure }, "iTunes".takeIf { itunesFailed },
            )
            val found = when { match != null -> "found on MusicBrainz"; primary != null -> "found on ${primary.source}"; else -> "no match" }
            log("\"$title\" by $artist: $found" + (genre?.let { ", genre $it" } ?: ", no genre") +
                (if (failedSources.isNotEmpty()) " (${failedSources.joinToString()} did not answer)" else ""))
        }
        return { now ->
          if (now.user_edited) now.copy(enrich_state = EnrichState.DONE) else {
        val stamp = laterStamp(clock(), now.tags_at)
        when {
            match != null -> now.copy(
                title = match.title, artist = match.artist, album = match.album, release_id = match.releaseId,
                cover_url = coverUrl ?: now.cover_url, genre = genre ?: now.genre,
                year = year?.toLong() ?: now.year, metadata_source = "MusicBrainz", enrich_state = EnrichState.DONE, tags_at = stamp,
            )
            primary != null -> now.copy(
                title = primary.title, artist = primary.artist,
                album = primary.album.ifEmpty { extras.firstNotNullOfOrNull { it.album.ifEmpty { null } } ?: "" },
                cover_url = coverUrl ?: now.cover_url, genre = genre ?: now.genre,
                year = year?.toLong() ?: now.year, metadata_source = primary.source,
                enrich_state = EnrichState.DONE, tags_at = stamp,
            )
            else -> now.copy(title = cleanTitle(now.title, now.artist), enrich_state = EnrichState.NO_MATCH)
        }
          }
        }
    }

    /** Runs one source with a time limit; its failure is a value, not a throw. */
    private suspend fun <T> probe(timeoutMs: Long, block: suspend () -> T): Result<T> =
        try {
            Result.success(withTimeout(timeoutMs) { block() })
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    private suspend fun itunesMatch(term: String, title: String, artist: String, dur: Int): ExternalMatch? {
        pickExternal(itunes(term), title, artist, dur)?.let { return it }
        for (country in extraStorefronts(title, artist)) {
            pickExternal(runCatching { itunes(term, country) }.getOrDefault(emptyList()), title, artist, dur)?.let { return it }
        }
        return null
    }

    /** Looks these songs up again, even if they matched before. Edited songs are left alone. */
    fun retrySongs(songs: List<Song>): Int {
        // Read and written in one transaction: whole rows are written back, and what changed in between (a favorite, a play, a delete) would be undone.
        val n = repo.batch {
            val rows = songs.mapNotNull { s -> repo.songByUniqueId(s.unique_id)?.takeIf { !it.user_edited } }
                .map { it.copy(enrich_state = EnrichState.PENDING) }
            repo.replaceSongs(rows)
            rows.size
        }
        if (n > 0) kick()
        return n
    }

    // Searching

    /** Candidates from MusicBrainz for a title and artist, best first. */
    suspend fun search(title: String, artist: String): List<MbMatch> {
        fun quoted(s: String) = "\"" + s.replace(Regex("[\"\\\\]"), " ") + "\""
        val recording = quoted(searchTitle(cleanTitle(title, artist)))
        val query = if (!knownArtist(artist)) "recording:$recording"
        else "recording:$recording AND artist:${quoted(firstArtist(artist))}"
        val res = mbGet(httpsUrl("musicbrainz.org", "/ws/2/recording", mapOf("query" to query, "fmt" to "json", "limit" to "8")))
        if (res.status == 503 || res.status == 429) throw ServiceBusy()
        if (res.status != 200) return emptyList()
        return objects(parse(res), "recordings").map { MbMatch.fromJson(it) }
    }

    /**
     * Searches every service for whatever was typed. A service that fails adds nothing. Results
     * whose length matches [durationSec] come first when it is known.
     */
    suspend fun searchOnline(term: String, durationSec: Int = 0): List<MetadataOption> {
        val words = musicBrainzQuery(term)
        if (words.isEmpty()) return emptyList()
        val all = coroutineScope {
            val mb = async {
                runCatching {
                    val res = mbGet(httpsUrl("musicbrainz.org", "/ws/2/recording", mapOf("query" to words, "fmt" to "json", "limit" to "10")))
                    if (res.status != 200) emptyList()
                    else objects(parse(res), "recordings").map { MetadataOption.fromMusicBrainz(MbMatch.fromJson(it)) }
                }.getOrDefault(emptyList())
            }
            val dz = async { runCatching { deezerRaw(term).map { MetadataOption.fromExternal(it.match) } }.getOrDefault(emptyList()) }
            val tn = async { runCatching { itunes(term).map { MetadataOption.fromExternal(it) } }.getOrDefault(emptyList()) }
            val adb = async {
                runCatching {
                    val t = term.split(" - ", limit = 2)
                    if (t.size < 2) emptyList() else audioDb(t[1].trim(), t[0].trim()).map { MetadataOption.fromExternal(it) }
                }.getOrDefault(emptyList())
            }
            mb.await() + dz.await() + adb.await() + tn.await()
        }
        if (durationSec <= 0) return all
        val (near, far) = all.partition { o -> (o.lengthSec ?: Int.MAX_VALUE).let { l -> kotlin.math.abs(l - durationSec) <= 5 } }
        return near + far
    }

    /** Covers from Deezer and iTunes for a search. A failed service gives none. */
    suspend fun coverOptions(term: String): List<CoverOption> {
        val all = coroutineScope {
            // A search the owner typed does not wait in the background workers' queue for each service, and a slow service is dropped after 8 s.
            val a = async { runCatching { withTimeout(8_000) { deezerRaw(term, queued = false).map { it.match } } }.getOrDefault(emptyList()) }
            val b = async { runCatching { withTimeout(8_000) { itunes(term, queued = false) } }.getOrDefault(emptyList()) }
            a.await() + b.await()
        }
        val seen = HashSet<String>()
        val own = all.filter { !it.coverUrl.isNullOrBlank() && seen.add(it.coverUrl) }
            .map { CoverOption(it.coverUrl!!, listOf(it.album, it.artist).filter { s -> s.isNotEmpty() }.joinToString(" - ")) }
        // The same release often comes from two sources under different links, so drop repeats by name, then put
        // the results that share the most words with the search first (the services return loose matches).
        val words = term.lowercase().split(Regex("\\W+")).filter { it.length > 1 }
        val named = HashSet<String>()
        return own.filter { o -> o.label.isBlank() || named.add(o.label.lowercase().trim()) }
            .sortedByDescending { o -> val l = o.label.lowercase(); words.count { it in l } }
    }

    private val coverSources by lazy { io.max.paperplay.core.metadata.CoverSources(http, clock) }

    // Applying a pick

    /**
     * Writes a picked result to [song] as the owner's own edit, then sets its cover from the
     * release or the result's cover link. False when no cover could be fetched (the text is still saved).
     */
    suspend fun applyOption(song: Song, m: MetadataOption): Boolean {
        val row = repo.songByUniqueId(song.unique_id) ?: return false
        repo.replaceSong(
            row.copy(
                title = m.title, artist = m.artist, album = m.album, release_id = m.releaseId, cover_url = m.coverUrl,
                year = m.year?.toLong(), genre = m.genre ?: row.genre, metadata_source = m.source,
                user_edited = true, enrich_state = EnrichState.DONE, tags_at = laterStamp(clock(), row.tags_at),
            ),
        )
        val bytes = runCatching { archiveCover(m.releaseId) ?: m.coverUrl?.let { image(it) } }.getOrNull() ?: return false
        // The cover is the album's: the other songs of the album, under its old name or the one just found, get it too.
        val songs = (listOf(row) + albumMates(row.album, row.artist) + albumMates(m.album, m.artist)).distinctBy { it.unique_id }
        return setCoverBytes(songs, bytes)
    }

    /** Library songs of [album] by [artist] ([CoverSources.albumKey]); none for a blank album or a compilation, whose songs have their own covers. */
    /** The songs of [album] by [artist] (as covers are shared), none for a compilation. */
    fun albumMates(album: String, artist: String): List<Song> {
        if (io.max.paperplay.core.metadata.isCompilationAlbum(album)) return emptyList()
        val key = io.max.paperplay.core.metadata.CoverSources.albumKey(album, artist) ?: return emptyList()
        return repo.albumSongs(album).filter { io.max.paperplay.core.metadata.CoverSources.albumKey(it.album, it.artist) == key }
    }

    /** Sets a cover from [url] on [songs]. False if it could not be downloaded. */
    suspend fun setCoverFromUrl(songs: List<Song>, url: String): Boolean {
        val bytes = runCatching {
            io.max.paperplay.core.metadata.CoverSources.upscaled(url).firstNotNullOfOrNull { coverSources.fetchImage(it) } ?: image(url)
        }.getOrNull() ?: return false
        return setCoverBytes(songs, bytes)
    }

    /**
     * Sets a cover from image bytes on [songs], marked as chosen. The file is written once by [writeCover] (shrunk to display size,
     * named from its content), so the songs share it. False when it could not be written.
     */
    fun setCoverBytes(songs: List<Song>, bytes: ByteArray): Boolean {
        val path = writeCover(songs.firstOrNull()?.unique_id ?: return false, bytes) ?: return false
        val at = clock()
        for (s in songs) {
            val row = repo.songByUniqueId(s.unique_id) ?: continue
            repo.replaceSong(row.copy(cover_path = path, cover_hi_res = true, cover_at = laterStamp(at, row.cover_at)))
        }
        return true
    }

    // Services

    private fun deezerHidden(): Boolean = clock() < deezerHiddenUntil

    private suspend fun deezerRaw(term: String, queued: Boolean = true): List<Dz> {
        // Deezer is not offered in some countries (India among them): its search then finds songs ("total": 99) but lists none, for
        // every song. It is not asked again for 6 hours, so the others are not kept waiting; lookups by ISRC still work there.
        if (deezerHidden()) return emptyList()
        if (queued) deezerGate.pass()
        val res = get(httpsUrl("api.deezer.com", "/search", mapOf("q" to term, "limit" to "8")))
        if (res.status != 200) return emptyList()
        val root = parse(res)
        if (io.max.paperplay.core.metadata.deezerHidesResults(root)) {
            if (!deezerHidden()) {
                deezerHiddenUntil = clock() + 6 * 3600_000L
                log("Deezer shows no songs in this country; its search is skipped for 6 hours")
                io.max.paperplay.player.PlayLog.log("lookup", "Deezer search lists no songs here (region); skipped for 6 h, ISRC lookups still used")
            }
            return emptyList()
        }
        return objects(root, "data").map { o ->
            Dz(ExternalMatch.fromDeezer(o), ((o["album"] as? JsonObject)?.get("id") as? JsonPrimitive)?.content?.toLongOrNull())
        }
    }

    /** One Deezer track by its ISRC (works even where the search lists nothing), or null when Deezer does not know it. */
    private suspend fun deezerIsrc(isrc: String): Dz? {
        if (!Regex("[A-Za-z0-9]{12}").matches(isrc)) return null
        deezerGate.pass()
        val res = get(httpsUrl("api.deezer.com", "/track/isrc:${isrc.uppercase()}"))
        if (res.status != 200) return null
        val o = parse(res)?.takeIf { it["error"] == null && it["id"] != null } ?: return null
        return Dz(ExternalMatch.fromDeezer(o), ((o["album"] as? JsonObject)?.get("id") as? JsonPrimitive)?.content?.toLongOrNull())
    }

    /** Spotify search with the owner's sign-in; null when it is not connected. */
    private suspend fun spotify(term: String): List<ExternalMatch>? = spotifySearch?.invoke(term)

    /**
     * For a song with no artist: its file name read as "Artist - Title" (or "Title - Artist"), searched and accepted only on the same
     * safe rule as a tagged song (title, artist and length). Null when the name has no artist part or nothing fits.
     */
    private suspend fun fromFileName(fileName: String, title: String, dur: Int): ExternalMatch? {
        val (fa, ft) = parseFileName(fileName)
        if (fa.isBlank() || ft.isBlank() || !knownArtist(fa)) return null
        val fTerm = searchTerm(ft, fa)
        val list = probe(15_000) { spotify(fTerm) }.getOrNull().orEmpty() +
            probe(15_000) { deezerRaw(fTerm) }.getOrNull().orEmpty().map { it.match } +
            probe(15_000) { lrclib(searchTitle(cleanTitle(ft, fa)), fa) }.getOrNull().orEmpty()
        return pickExternal(list, ft, fa, dur) ?: pickExternal(list, fa, ft, dur)
    }

    /** Genre and year of a Deezer album. */
    private suspend fun deezerAlbum(id: Long): Pair<String?, Int?> {
        deezerGate.pass()
        val res = get(httpsUrl("api.deezer.com", "/album/$id"))
        if (res.status != 200) return null to null
        val root = parse(res) ?: return null to null
        val genre = objects(root["genres"] as? JsonObject, "data").firstOrNull()?.let { (it["name"] as? JsonPrimitive)?.content }
        return genre to io.max.paperplay.core.metadata.yearOf((root["release_date"] as? JsonPrimitive)?.content)
    }

    private fun <T> Result<T>.describe(size: (T) -> Int): String = fold({ "${size(it)} results" }, { "failed" })

    /** LRCLIB search by title (and artist when known): artist, album and length of each result. No cover. */
    private suspend fun lrclib(title: String, artist: String): List<ExternalMatch> {
        if (title.isBlank() || clock() < lrclibUntil) return emptyList()
        lrclibGate.pass()
        if (clock() < lrclibUntil) return emptyList()
        val known = artist.isNotBlank() && artist != "Unknown artist"
        val res = get(httpsUrl("lrclib.net", "/api/search", mapOf("track_name" to title, "artist_name" to if (known) firstArtist(artist) else null)))
        if (res.status == 429) {
            // Retry-After in seconds; missing or invalid means 60 s, and it is capped at 5 min. All workers share the deadline.
            val secs = res.headers.entries.firstOrNull { it.key.equals("Retry-After", true) }?.value?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: 60L
            lrclibUntil = maxOf(lrclibUntil, clock() + secs.coerceAtMost(300L) * 1000L)
        }
        if (res.status != 200) return emptyList()
        val arr = runCatching { json.parseToJsonElement(res.text) as? kotlinx.serialization.json.JsonArray }.getOrNull() ?: return emptyList()
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
        return arr.filterIsInstance<JsonObject>().take(10).map { o ->
            ExternalMatch(
                source = "LRCLIB", title = o.s("trackName") ?: "", artist = o.s("artistName") ?: "", album = o.s("albumName") ?: "",
                lengthSec = ((o["duration"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0).toInt(),
            )
        }.filter { it.title.isNotBlank() }
    }

    /** TheAudioDB track lookup (free public key); needs a known artist. */
    private suspend fun audioDb(title: String, artist: String): List<ExternalMatch> {
        if (artist.isBlank() || artist == "Unknown artist" || title.isBlank()) return emptyList()
        audioDbGate.pass()
        val res = get(httpsUrl("www.theaudiodb.com", "/api/v1/json/2/searchtrack.php", mapOf("s" to artist, "t" to title)))
        if (res.status != 200) return emptyList()
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
        return objects(parse(res), "track").map { o ->
            ExternalMatch(
                source = "TheAudioDB", title = o.s("strTrack") ?: "", artist = o.s("strArtist") ?: "", album = o.s("strAlbum") ?: "",
                lengthSec = (o.s("intDuration")?.toIntOrNull() ?: 0) / 1000,
                coverUrl = o.s("strTrackThumb"), genre = o.s("strGenre"),
            )
        }
    }

    private suspend fun itunes(term: String, country: String? = null, queued: Boolean = true): List<ExternalMatch> {
        if (queued) itunesGate.pass()
        val res = get(httpsUrl("itunes.apple.com", "/search", mapOf("term" to term, "media" to "music", "entity" to "song", "limit" to "8", "country" to country)))
        if (res.status != 200) return emptyList()
        return objects(parse(res), "results").map { ExternalMatch.fromItunes(it) }
    }

    /**
     * MusicBrainz allows one request a second, so calls are spaced. When it is overloaded it answers 503 to a share of all requests
     * (about one in three at busy hours), so a busy answer is asked again twice, after Retry-After or 2 then 4 seconds, before the
     * song counts as not answered.
     */
    private suspend fun mbGet(url: String): HttpResponse {
        var attempt = 0
        while (true) {
            mbGate.pass()
            val res = get(url)
            if ((res.status != 503 && res.status != 429) || attempt >= 2) return res
            val after = res.headers.entries.firstOrNull { it.key.equals("Retry-After", true) }?.value?.trim()?.toLongOrNull()?.times(1000)
            delay((after ?: (mbBusyDelayMs shl attempt)).coerceIn(0L, 10_000L))
            attempt++
        }
    }

    private suspend fun get(url: String): HttpResponse =
        http.send(HttpRequest(url, headers = mapOf("User-Agent" to userAgent())))

    /** An image's bytes, or null when the link has none. A busy answer is tried once more. */
    private suspend fun image(url: String): ByteArray? {
        var res = get(url)
        if (res.status == 429 || res.status >= 500) { delay(2000); res = get(url) }
        return res.body.takeIf { res.status == 200 && it.size > 100 }
    }

    /** The release's front cover, else that of another release of the same album; the 1200 px picture first, as Change cover takes it. */
    private suspend fun archiveCover(releaseId: String?): ByteArray? {
        if (releaseId == null) return null
        largest("https://coverartarchive.org/release/$releaseId/front-500")?.let { return it }
        val group = releaseGroup(releaseId) ?: return null
        return largest("https://coverartarchive.org/release-group/$group/front-500")
    }

    private suspend fun largest(url: String): ByteArray? =
        io.max.paperplay.core.metadata.CoverSources.upscaled(url).firstNotNullOfOrNull { image(it) }

    private suspend fun releaseGroup(releaseId: String): String? {
        groupMutex.withLock { if (groups.containsKey(releaseId)) return groups[releaseId] }
        val res = mbGet(httpsUrl("musicbrainz.org", "/ws/2/release/$releaseId", mapOf("inc" to "release-groups", "fmt" to "json")))
        if (res.status != 200) return null
        val root = parse(res) ?: return null
        return releaseGroupOf(root).also { group -> groupMutex.withLock { groups[releaseId] = group } }
    }

    private fun parse(res: HttpResponse): JsonObject? =
        runCatching { json.parseToJsonElement(res.text) as? JsonObject }.getOrNull()

    private fun objects(root: JsonObject?, key: String): List<JsonObject> =
        (root?.get(key) as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()
}

/** False for an empty artist and the "Unknown artist" placeholder. */
internal fun knownArtist(artist: String): Boolean = artist.isNotBlank() && artist != "Unknown artist"

/** The words searched for a song: its title and first artist, or the title alone when the artist is not known. */
internal fun searchTerm(title: String, artist: String): String {
    val t = searchTitle(cleanTitle(title, artist))
    return if (knownArtist(artist)) "$t ${firstArtist(artist)}" else t
}

private fun MbMatch.asExternal() = ExternalMatch("MusicBrainz", title, artist, album, lengthSec ?: 0, year = year, isrc = isrc)

/** Songs already asked online for a genre by [MetadataEnricher.fillGenres], comma separated, so a song with none is asked once. */
private const val GENRE_TRIED_PREF = "genre_tried"

/** Songs with a store label genre already checked by [MetadataEnricher.refineLabelGenres], comma separated. */
private const val GENRE_REFINED_PREF = "genre_refined"
