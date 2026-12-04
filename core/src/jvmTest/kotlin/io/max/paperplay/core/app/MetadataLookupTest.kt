package io.max.paperplay.core.app

import io.max.paperplay.core.backup.SecretKeys
import io.max.paperplay.core.db.LibraryDatabase
import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.core.integrations.HttpFetcher
import io.max.paperplay.core.integrations.HttpRequest
import io.max.paperplay.core.integrations.HttpResponse
import io.max.paperplay.core.integrations.SpotifyAccount
import io.max.paperplay.core.integrations.parseSpotifySearch
import io.max.paperplay.core.integrations.spotifySearchUrl
import io.max.paperplay.core.library.EnrichState
import io.max.paperplay.core.library.LibraryRepo
import io.max.paperplay.core.library.Song
import io.max.paperplay.core.metadata.ExternalMatch
import io.max.paperplay.core.metadata.deezerHidesResults
import io.max.paperplay.core.metadata.pickTitleOnly
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Song info lookups: MusicBrainz busy answers, Deezer's closed search, Spotify, and songs with no artist. Answers are trimmed real ones. */
class MetadataLookupTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun newRepo(): Pair<LibraryDatabase, LibraryRepository> {
        var now = 1_000L
        val db = LibraryDatabase(libraryDriver())
        return db to LibraryRepository(LibraryRepo(db) { ++now }) { ++now }
    }

    private fun insert(db: LibraryDatabase, id: Long, title: String, artist: String, duration: Long, file: String = "track_$id.mp3") {
        db.songsQueries.insertSong(
            Song(
                chat_id = -1001234567890L, message_id = id * MESSAGE_ID_STEP, unique_id = "u$id", remote_id = "r$id",
                title = title, artist = artist, album = "", duration_sec = duration, size = 500_000L, mime = "audio/mpeg",
                file_name = file, date = id, cover_path = null, release_id = null, cover_url = null, genre = null, year = null,
                metadata_source = null, favorite = false, cover_hi_res = false, user_edited = false, enrich_state = 0, lyrics = null,
                cached_bytes = 0, last_played_at = null, pinned = false, tags_at = 0, favorite_at = 0, cover_at = 0,
                instrumental = false, mood_scanned_at = 0, plays = 0, skips = 0, topic_id = null, sample_rate = null,
                bit_depth = null, codec = null,
            ),
        )
    }

    private fun ok(text: String, headers: Map<String, String> = emptyMap()) = HttpResponse(200, headers, text.encodeToByteArray())
    private fun status(code: Int, text: String = "", headers: Map<String, String> = emptyMap()) = HttpResponse(code, headers, text.encodeToByteArray())

    private fun enricher(repo: LibraryRepository, http: HttpFetcher) = MetadataEnricher(
        CoverService(Files.createTempDirectory("lookup").toString(), { null }, repo, http, scope)::writeCoverFile, repo, http, scope,
        mbIntervalMs = 0L, itunesIntervalMs = 0L, deezerIntervalMs = 0L, audioDbIntervalMs = 0L, mbBusyDelayMs = 0L,
    )

    /** What Deezer's search answers in India for every song: it found some, but lists none. */
    private val deezerHidden = """{"data":[],"total":172,"next":"https:\/\/api.deezer.com\/search?q=Forever%20Young%20Alphaville&limit=8&index=8"}"""

    private val mbForeverYoung = """{"created":"2026-11-29T13:27:20.583Z","count":1,"offset":0,"recordings":[{"id":"b1","score":100,
        "title":"Forever Young","length":226000,"first-release-date":"1984-09-27","isrcs":["DEA628400101"],
        "artist-credit":[{"name":"Alphaville","artist":{"id":"a1","name":"Alphaville"}}],
        "releases":[{"id":"r1","title":"Forever Young","release-group":{"id":"g1","primary-type":"Album"}}]}]}"""

    private val noResults = """{"resultCount":0,"results":[]}"""

    @Test
    fun busyMusicBrainzIsAskedAgainAndToldWhoIsAsking() = runBlocking {
        val (_, repo) = newRepo()
        val agents = ArrayList<String>()
        var calls = 0
        val http = object : HttpFetcher {
            override suspend fun send(request: HttpRequest): HttpResponse {
                agents += request.headers["User-Agent"].orEmpty()
                // The answer seen on a third of requests at busy hours.
                return if (calls++ == 0) status(503, """{"error": "The MusicBrainz web server is currently busy. Please try again later."}""")
                else ok(mbForeverYoung)
            }
        }
        val found = enricher(repo, http).search("Forever Young", "Alphaville")
        assertEquals(1, found.size)
        assertEquals(226, found.single().lengthSec)
        assertEquals("DEA628400101", found.single().isrc)
        assertTrue(agents.all { it.startsWith("PaperPlay/") && it.contains("( https://") }, "contact missing: $agents")
    }

    @Test
    fun deezerRegionBlockIsSeenAndIsrcFillsGenreAndCover() = runBlocking {
        val (db, repo) = newRepo()
        insert(db, 1, "Forever Young", "Alphaville", 226)
        insert(db, 2, "Big in Japan", "Alphaville", 235)
        var deezerSearches = 0
        val http = object : HttpFetcher {
            override suspend fun send(request: HttpRequest): HttpResponse {
                val u = request.url
                return when {
                    u.startsWith("https://api.deezer.com/search") -> { deezerSearches++; ok(deezerHidden) }
                    u.startsWith("https://api.deezer.com/track/isrc:DEA628400101") -> ok(
                        """{"id":3,"readable":false,"title":"Forever Young","isrc":"DEA628400101","duration":226,"release_date":"1984-09-27",
                        "artist":{"id":9,"name":"Alphaville"},"album":{"id":55,"title":"Forever Young","cover_xl":"https://cdn-images.dzcdn.net/images/cover/x/1000x1000.jpg"}}""",
                    )
                    u.startsWith("https://api.deezer.com/album/55") -> ok("""{"id":55,"genres":{"data":[{"id":85,"name":"Synth-pop"}]},"release_date":"1984-09-27"}""")
                    u.contains("musicbrainz.org") && u.contains("Forever") -> ok(mbForeverYoung)
                    u.contains("musicbrainz.org") -> ok("""{"count":0,"recordings":[]}""")
                    u.contains("itunes.apple.com") -> ok(noResults)
                    else -> status(404)
                }
            }
        }
        val e = enricher(repo, http)
        e.enrich(repo.songByUniqueId("u1")!!)
        e.enrich(repo.songByUniqueId("u2")!!)
        val s = repo.songByUniqueId("u1")!!
        assertEquals("MusicBrainz", s.metadata_source)
        assertEquals("Synth-pop", s.genre)
        assertEquals(1984L, s.year)
        assertEquals("https://cdn-images.dzcdn.net/images/cover/x/1000x1000.jpg", s.cover_url)
        // Once seen, the closed search is not asked again for the next song.
        assertEquals(1, deezerSearches)
    }

    private val spotifyOphelia = """{"tracks":{"href":"x","items":[
        {"name":"The Fate of Ophelia","duration_ms":226073,"external_ids":{"isrc":"USUG12505530"},
         "artists":[{"name":"Taylor Swift"}],
         "album":{"name":"The Life of a Showgirl","release_date":"2025-10-03",
           "images":[{"url":"https://i.scdn.co/image/small","width":64,"height":64},{"url":"https://i.scdn.co/image/big","width":640,"height":640}]}},
        {"name":"The Fate of Ophelia","duration_ms":190000,"artists":[{"name":"Some Cover Band"}],"album":{"name":"Covers","release_date":"2025"}}]}}"""

    @Test
    fun spotifyIsReadAndItsUrlEscaped() {
        val list = parseSpotifySearch(spotifyOphelia)
        assertEquals(2, list.size)
        val t = list.first()
        assertEquals("Spotify", t.source)
        assertEquals("Taylor Swift", t.artist)
        assertEquals("The Life of a Showgirl", t.album)
        assertEquals(226, t.lengthSec)
        assertEquals(2025, t.year)
        assertEquals("https://i.scdn.co/image/big", t.coverUrl)
        assertEquals("USUG12505530", t.isrc)
        assertEquals("https://api.spotify.com/v1/search?q=Golden%20HUNTR%2FX&type=track&limit=10", spotifySearchUrl("Golden HUNTR/X"))
    }

    @Test
    fun spotifyMatchIsUsedAndSkipsTheSlowSources() = runBlocking {
        val (db, repo) = newRepo()
        insert(db, 1, "The Fate of Ophelia", "Taylor Swift", 226)
        val asked = ArrayList<String>()
        val http = object : HttpFetcher {
            override suspend fun send(request: HttpRequest): HttpResponse {
                asked += request.url
                return when {
                    request.url.startsWith("https://api.deezer.com/search") -> ok(deezerHidden)
                    request.url.contains("itunes.apple.com") -> ok("""{"resultCount":1,"results":[{"trackName":"The Fate of Ophelia","artistName":"Taylor Swift","collectionName":"The Life of a Showgirl","trackTimeMillis":226000,"primaryGenreName":"Pop"}]}""")
                    else -> status(404)
                }
            }
        }
        val e = enricher(repo, http)
        val terms = ArrayList<String>()
        e.spotifySearch = { term -> terms += term; parseSpotifySearch(spotifyOphelia) }
        e.enrich(repo.songByUniqueId("u1")!!)
        val s = repo.songByUniqueId("u1")!!
        assertEquals(EnrichState.DONE, s.enrich_state)
        assertEquals("Spotify", s.metadata_source)
        assertEquals("The Life of a Showgirl", s.album)
        assertEquals(2025L, s.year)
        assertEquals("https://i.scdn.co/image/big", s.cover_url)
        assertEquals("Pop", s.genre) // Spotify sends no genre; iTunes fills it
        assertEquals(listOf("The Fate of Ophelia Taylor Swift"), terms)
        assertFalse(asked.any { it.contains("musicbrainz.org") || it.contains("theaudiodb.com") }, "slow sources asked: $asked")
    }

    @Test
    fun spotifyNotConnectedIsSkippedSilently() = runBlocking {
        val (db, repo) = newRepo()
        insert(db, 1, "Forever Young", "Alphaville", 226)
        val http = object : HttpFetcher {
            override suspend fun send(request: HttpRequest): HttpResponse = when {
                request.url.contains("musicbrainz.org") -> ok(mbForeverYoung)
                request.url.contains("itunes.apple.com") -> ok(noResults)
                else -> status(404)
            }
        }
        val e = enricher(repo, http)
        e.spotifySearch = { null }
        e.enrich(repo.songByUniqueId("u1")!!)
        assertEquals("MusicBrainz", repo.songByUniqueId("u1")!!.metadata_source)
    }

    private class Secrets : SecretStore {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun spotifyLongRetryAfterPausesSearches() = runBlocking {
        val secrets = Secrets().apply { put(SecretKeys.SPOTIFY_CLIENT_ID, "cid"); put(SecretKeys.SPOTIFY_REFRESH_TOKEN, "rt") }
        var searches = 0
        val http = object : HttpFetcher {
            override suspend fun send(request: HttpRequest): HttpResponse = when {
                request.url.startsWith("https://accounts.spotify.com/api/token") -> ok("""{"access_token":"at","expires_in":3600}""")
                request.url.startsWith("https://api.spotify.com/v1/search") -> { searches++; status(429, headers = mapOf("retry-after" to "120")) }
                else -> status(404)
            }
        }
        val account = SpotifyAccount(secrets, http)
        assertNull(account.searchTracks("Forever Young Alphaville"))
        assertNull(account.searchTracks("Big in Japan Alphaville"))
        assertEquals(1, searches)
        assertNull(SpotifyAccount(Secrets(), http).searchTracks("anything")) // not signed in: nothing asked
        assertEquals(1, searches)
    }

    @Test
    fun deezerHiddenAnswerIsRecognised() {
        fun root(s: String) = Json.parseToJsonElement(s) as JsonObject
        assertTrue(deezerHidesResults(root(deezerHidden)))
        assertFalse(deezerHidesResults(root("""{"data":[],"total":0}""")))
        assertFalse(deezerHidesResults(root("""{"data":[{"id":1,"title":"x"}],"total":1}""")))
    }

    @Test
    fun unknownArtistIsNotSearchedFor() {
        assertEquals("Tauba Tauba", searchTerm("Tauba Tauba", "Unknown artist"))
        assertEquals("Golden HUNTR/X", searchTerm("Golden", "HUNTR/X, EJAE, AUDREY NUNA, REI AMI, KPop Demon Hunters Cast"))
    }

    private fun m(source: String, title: String, artist: String, len: Int) = ExternalMatch(source, title, artist, "", len)

    @Test
    fun titleOnlyNeedsOneClearArtist() {
        val karan = listOf(m("LRCLIB", "Tauba Tauba", "Karan Aujla", 0), m("Spotify", "Tauba Tauba", "Karan Aujla", 0))
        // No length: two services agree on one artist.
        assertEquals("Karan Aujla", pickTitleOnly(karan, "Tauba Tauba", 0)?.artist)
        // No length and only one service: not sure enough.
        assertNull(pickTitleOnly(karan.take(1), "Tauba Tauba", 0))
        // Two artists with that title: no guess.
        assertNull(pickTitleOnly(karan + m("LRCLIB", "Tauba Tauba", "Someone Else", 0), "Tauba Tauba", 0))
        // Length known: within 3 seconds, one artist.
        assertEquals("Karan Aujla", pickTitleOnly(listOf(m("Spotify", "Tauba Tauba", "Karan Aujla", 180), m("LRCLIB", "Tauba Tauba", "Other", 240)), "Tauba Tauba", 181)?.artist)
        assertNull(pickTitleOnly(listOf(m("Spotify", "Tauba Tauba", "Karan Aujla", 180)), "Tauba Tauba", 190))
        // A different title is never taken, nor a very short one.
        assertNull(pickTitleOnly(listOf(m("Spotify", "Tauba", "Karan Aujla", 0), m("LRCLIB", "Tauba", "Karan Aujla", 0)), "Tauba Tauba", 0))
        assertNull(pickTitleOnly(listOf(m("Spotify", "Fly", "A", 0), m("LRCLIB", "Fly", "A", 0)), "Fly", 0))
    }

    @Test
    fun unknownArtistWithNoLengthMatchesFromItsFileName() = runBlocking {
        val (db, repo) = newRepo()
        insert(db, 1, "Tauba Tauba", "Unknown artist", 0, file = "Tauba Tauba - Karan Aujla.mp3")
        val http = object : HttpFetcher {
            override suspend fun send(request: HttpRequest): HttpResponse = when {
                request.url.startsWith("https://api.deezer.com/search") -> ok(deezerHidden)
                request.url.contains("musicbrainz.org") -> ok("""{"count":0,"recordings":[]}""")
                request.url.contains("itunes.apple.com") -> ok(noResults)
                request.url.contains("lrclib.net") -> ok("[]")
                else -> status(404)
            }
        }
        val e = enricher(repo, http)
        e.spotifySearch = { term ->
            if (term.contains("Karan Aujla")) listOf(ExternalMatch("Spotify", "Tauba Tauba", "Karan Aujla", "Tauba Tauba", 178, year = 2024))
            else listOf(m("Spotify", "Tauba Tauba", "Karan Aujla", 178), m("Spotify", "Tauba Tauba", "A Cover Singer", 200))
        }
        e.enrich(repo.songByUniqueId("u1")!!)
        val s = repo.songByUniqueId("u1")!!
        assertEquals(EnrichState.DONE, s.enrich_state)
        assertEquals("Karan Aujla", s.artist)
        assertEquals(2024L, s.year)
    }

    @Test
    fun unknownArtistWithManyArtistsStaysUnmatched() = runBlocking {
        val (db, repo) = newRepo()
        insert(db, 1, "Tauba Tauba", "Unknown artist", 0, file = "Tauba Tauba.mp3")
        val http = object : HttpFetcher {
            override suspend fun send(request: HttpRequest): HttpResponse = when {
                request.url.startsWith("https://api.deezer.com/search") -> ok(deezerHidden)
                request.url.contains("musicbrainz.org") -> ok("""{"count":0,"recordings":[]}""")
                request.url.contains("itunes.apple.com") -> ok(noResults)
                request.url.contains("lrclib.net") -> ok("""[{"trackName":"Tauba Tauba","artistName":"Karan Aujla","albumName":"Bad Newz","duration":178}]""")
                else -> status(404)
            }
        }
        val e = enricher(repo, http)
        e.spotifySearch = { listOf(m("Spotify", "Tauba Tauba", "Karan Aujla", 178), m("Spotify", "Tauba Tauba", "A Cover Singer", 200)) }
        e.enrich(repo.songByUniqueId("u1")!!)
        val s = repo.songByUniqueId("u1")!!
        assertEquals(EnrichState.NO_MATCH, s.enrich_state)
        assertEquals("Unknown artist", s.artist)
    }

    @Test
    fun unknownArtistAgreedOnByTwoServicesMatches() = runBlocking {
        val (db, repo) = newRepo()
        insert(db, 1, "Tauba Tauba", "Unknown artist", 0, file = "Tauba Tauba.mp3")
        val http = object : HttpFetcher {
            override suspend fun send(request: HttpRequest): HttpResponse = when {
                request.url.startsWith("https://api.deezer.com/search") -> ok(deezerHidden)
                request.url.contains("musicbrainz.org") -> ok("""{"count":0,"recordings":[]}""")
                request.url.contains("itunes.apple.com") -> ok(noResults)
                request.url.contains("lrclib.net") -> ok("""[{"trackName":"Tauba Tauba","artistName":"Karan Aujla","albumName":"Bad Newz","duration":178}]""")
                else -> status(404)
            }
        }
        val e = enricher(repo, http)
        e.spotifySearch = { listOf(m("Spotify", "Tauba Tauba", "Karan Aujla", 178)) }
        e.enrich(repo.songByUniqueId("u1")!!)
        val s = repo.songByUniqueId("u1")!!
        assertNotNull(s.metadata_source)
        assertEquals("Karan Aujla", s.artist)
    }

    /** A MusicBrainz pick in song info brings the 1200 px Cover Art Archive picture, not the 500 px one the phone player shows blurred. */
    @Test
    fun musicBrainzPickSavesTheLargeCover() = runBlocking {
        val (db, repo) = newRepo()
        insert(db, 1, "Fall", "Unknown artist", 140)
        val big = ByteArray(400) { 1 }
        val small = ByteArray(200) { 2 }
        val asked = ArrayList<String>()
        val http = object : HttpFetcher {
            override suspend fun send(request: HttpRequest): HttpResponse {
                asked += request.url
                return when {
                    request.url.endsWith("/release/r1/front-1200") -> HttpResponse(200, emptyMap(), big)
                    request.url.endsWith("/release/r1/front-500") -> HttpResponse(200, emptyMap(), small)
                    else -> status(404)
                }
            }
        }
        val option = io.max.paperplay.core.metadata.MetadataOption("MusicBrainz", "Fall", "Lee Kyung Sik", "OST", 140, releaseId = "r1")
        assertTrue(enricher(repo, http).applyOption(repo.songByUniqueId("u1")!!, option))
        val s = repo.songByUniqueId("u1")!!
        assertTrue(java.io.File(s.cover_path!!).readBytes().contentEquals(big), "saved the small cover; asked $asked")
    }

    /** A Find metadata pick gives its cover to the other songs of the album (old or new album name), not to other albums or compilations. */
    @Test
    fun aPickGivesTheCoverToTheWholeAlbum() = runBlocking {
        val (db, repo) = newRepo()
        insert(db, 1, "Fall", "Lee Kyung Sik", 140)
        insert(db, 2, "Loner", "Lee Kyung Sik", 200)
        insert(db, 3, "Other", "Lee Kyung Sik", 180)
        insert(db, 4, "Hit", "Lee Kyung Sik", 190)
        insert(db, 5, "Theme", "Lee Kyung Sik", 120)
        fun album(id: String, name: String) = repo.replaceSong(repo.songByUniqueId(id)!!.copy(album = name))
        album("u1", "First Life OST"); album("u2", "First Life OST"); album("u3", "Another Album"); album("u4", "Bravo Hits 12")
        album("u5", "Because This Is My First Life")
        val http = object : HttpFetcher {
            override suspend fun send(request: HttpRequest) =
                if (request.url.endsWith("/release/r1/front-1200")) HttpResponse(200, emptyMap(), ByteArray(400) { 3 }) else status(404)
        }
        val option = io.max.paperplay.core.metadata.MetadataOption("MusicBrainz", "Fall", "Lee Kyung Sik", "Because This Is My First Life", 140, releaseId = "r1")
        assertTrue(enricher(repo, http).applyOption(repo.songByUniqueId("u1")!!, option))
        val cover = repo.songByUniqueId("u1")!!.cover_path
        assertNotNull(cover)
        assertEquals(cover, repo.songByUniqueId("u2")!!.cover_path)
        assertEquals(cover, repo.songByUniqueId("u5")!!.cover_path)
        assertNull(repo.songByUniqueId("u3")!!.cover_path)
        assertNull(repo.songByUniqueId("u4")!!.cover_path)
        assertEquals("First Life OST", repo.songByUniqueId("u2")!!.album)
    }

    /** A cover set by hand is written by CoverService.writeCoverFile: one file named from its content, shared by the songs it was set on. */
    @Test
    fun aChosenCoverIsOneSharedContentNamedFile() {
        val (db, repo) = newRepo()
        insert(db, 1, "Fall", "Lee Kyung Sik", 140)
        insert(db, 2, "Loner", "Lee Kyung Sik", 200)
        val http = object : HttpFetcher { override suspend fun send(request: HttpRequest) = status(404) }
        val picture = ByteArray(300) { (it % 7).toByte() }
        assertTrue(enricher(repo, http).setCoverBytes(listOf(repo.songByUniqueId("u1")!!, repo.songByUniqueId("u2")!!), picture))
        val a = repo.songByUniqueId("u1")!!
        val b = repo.songByUniqueId("u2")!!
        assertEquals(a.cover_path, b.cover_path)
        assertTrue(a.cover_path!!.substringAfterLast('/').startsWith("c_"), a.cover_path)
        assertTrue(a.cover_at > 0 && a.cover_hi_res)
    }
}
