package io.max.paperplay.core.metadata

import io.max.paperplay.core.library.Song
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.objs(key: String): List<JsonObject> = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()

fun yearOf(date: String?): Int? = if (date == null || date.length < 4) null else date.substring(0, 4).toIntOrNull()

class MbMatch(
    val score: Int,
    val title: String,
    val artist: String,
    val album: String,
    val releaseId: String?,
    val lengthSec: Int?,
    val year: Int? = null,
    /** The recording's first ISRC, when MusicBrainz knows one (Deezer can be asked by it where its search is closed). */
    val isrc: String? = null,
) {
    companion object {
        fun fromJson(r: JsonObject): MbMatch {
            val all = r.objs("releases")
            // A recording is on its own album and on compilations; the album, not the generic compilation, is the one wanted.
            val releases = all.sortedBy { rel ->
                val types = ((rel.obj("release-group")?.get("secondary-types")) as? kotlinx.serialization.json.JsonArray)?.map { it.toString() }.orEmpty()
                if (types.any { it.contains("Compilation", ignoreCase = true) } || isCompilationAlbum(rel.str("title") ?: "")) 1 else 0
            }
            val credits = r.objs("artist-credit")
            return MbMatch(
                score = r.int("score") ?: 0,
                title = r.str("title") ?: "",
                artist = credits.joinToString("") { (it.str("name") ?: "") + (it.str("joinphrase") ?: "") },
                album = releases.firstOrNull()?.str("title") ?: "",
                releaseId = releases.firstOrNull()?.str("id"),
                lengthSec = r.int("length")?.let { it / 1000 },
                year = yearOf(r.str("first-release-date")),
                isrc = (r["isrcs"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
            )
        }
    }
}

/** A track from Deezer or iTunes, used when MusicBrainz has no match. */
class ExternalMatch(
    val source: String,
    val title: String,
    val artist: String,
    val album: String,
    val lengthSec: Int,
    val coverUrl: String? = null,
    val genre: String? = null,
    val year: Int? = null,
    val isrc: String? = null,
    /** Spotify's track id, so the song can be added to a Spotify playlist. */
    val spotifyId: String? = null,
) {
    companion object {
        fun fromDeezer(r: JsonObject): ExternalMatch {
            val album = r.obj("album")
            return ExternalMatch(
                source = "Deezer",
                title = r.str("title") ?: "",
                artist = r.obj("artist")?.str("name") ?: "",
                album = album?.str("title") ?: "",
                lengthSec = r.int("duration") ?: 0,
                coverUrl = album?.str("cover_xl"),
                year = yearOf(r.str("release_date")),
                isrc = r.str("isrc"),
            )
        }

        /** One track of a Spotify Web API search (`tracks.items[]`): every artist, the album, its largest picture and its year. */
        fun fromSpotify(r: JsonObject): ExternalMatch {
            val album = r.obj("album")
            val cover = album?.objs("images")?.maxByOrNull { it.int("width") ?: it.int("height") ?: 0 }?.str("url")
            return ExternalMatch(
                source = "Spotify",
                title = r.str("name") ?: "",
                artist = r.objs("artists").mapNotNull { it.str("name") }.joinToString(", "),
                album = album?.str("name") ?: "",
                lengthSec = ((r["duration_ms"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L).let { ((it + 500) / 1000).toInt() },
                coverUrl = cover,
                year = yearOf(album?.str("release_date")),
                isrc = r.obj("external_ids")?.str("isrc"),
                spotifyId = r.str("id"),
            )
        }

        fun fromItunes(r: JsonObject) = ExternalMatch(
            source = "iTunes",
            title = r.str("trackName") ?: "",
            artist = r.str("artistName") ?: "",
            album = r.str("collectionName") ?: "",
            lengthSec = (r.int("trackTimeMillis") ?: 0) / 1000,
            coverUrl = r.str("artworkUrl100")?.replaceFirst("100x100bb", "600x600bb"),
            genre = r.str("primaryGenreName"),
            year = yearOf(r.str("releaseDate")),
        )
    }
}

/**
 * First result that's safely the same recording: the title and artist agree, and the length is
 * within 5 seconds. A file with no length is matched on title and a known artist alone.
 */
/**
 * Albums that collect many artists' hits ("Bravo Hits 95", "Top 100", "Now That's What I Call Music", "Various Artists"). A song is on one
 * of them as well as on its own album, and their cover is a generic one, so they come last (or not at all for a cover).
 */
fun isCompilationAlbum(album: String): Boolean = compilationWords.containsMatchIn(album)

private val compilationWords = Regex(
    "\\bhits?\\s*(of\\s*)?(19|20)?\\d{2}\\b|\\btop\\s*\\d+\\b|\\bbravo\\b|\\bnow\\s+that'?s\\s+what\\b|\\bvarious\\b|\\bcompilation\\b|" +
        "\\bkuschelrock\\b|\\bministry of sound\\b|\\bbest\\s+(of\\s+)?(19|20)\\d\\d\\b|\\bsummer\\s+(hits|party)\\b|\\bworkout\\b|\\bplaylist\\b|" +
        "\\b\\d{2,3}\\s+(best|hits|greatest)\\b|\\bchart\\s*(hits|show|attack)\\b",
    RegexOption.IGNORE_CASE,
)

/**
 * The result that is this song. One that is not on a compilation comes first, and one on the album the song is known to be on before
 * the others. With [allowCompilation] false a compilation is never returned (a cover must not be the generic one).
 */
fun pickExternal(results: List<ExternalMatch>, title: String, artist: String, durationSec: Int, wantAlbum: String = "", allowCompilation: Boolean = true): ExternalMatch? {
    val ours = cleanTitle(title, artist)
    val wantTitle = comparableText(searchTitle(ours))
    val wantArtist = if (artist == "Unknown artist") "" else comparableText(firstArtist(artist))
    if (wantTitle.isEmpty()) return null
    if (durationSec <= 0 && wantArtist.isEmpty()) return null
    val fits = results.filter { r ->
        (durationSec <= 0 || kotlin.math.abs(r.lengthSec - durationSec) <= 5) &&
            (sameTitle(ours, r.title) && (wantArtist.isEmpty() || sameArtist(artist, r.artist)) || artistInTitle(title, r))
    }
    val album = comparableText(wantAlbum)
    return fits.firstOrNull { album.isNotEmpty() && comparableText(r0(it)) == album && !isCompilationAlbum(it.album) }
        ?: fits.firstOrNull { !isCompilationAlbum(it.album) }
        ?: fits.firstOrNull().takeIf { allowCompilation }
}

private fun r0(m: ExternalMatch) = m.album

/** "Vicetone - Nevada" posted by a label's channel: the artist is the part before " - ". */
private fun artistInTitle(title: String, r: ExternalMatch): Boolean {
    val dash = title.indexOf(" - ")
    return dash > 0 && sameArtist(title.substring(0, dash), r.artist) && sameTitle(title.substring(dash + 3), r.title)
}

/**
 * For a song with no artist: the closest result when its title is the same up to a small typo and its length is within 8 seconds.
 * Looser than [pickExternal], so it is only used when nothing else matched and the song has nothing to lose.
 */
fun pickRelaxed(results: List<ExternalMatch>, title: String, durationSec: Int): ExternalMatch? {
    if (durationSec <= 0) return null
    val want = comparableText(searchTitle(cleanTitle(title, "Unknown artist")))
    if (want.length < 4) return null
    return results.filter { kotlin.math.abs(it.lengthSec - durationSec) <= 8 && it.artist.isNotBlank() }
        .minByOrNull { r ->
            val got = comparableText(searchTitle(r.title))
            val d = slips(want, got, 2)
            (if (d > 1) 100 else d * 10) + kotlin.math.abs(r.lengthSec - durationSec)
        }
        ?.takeIf { r -> slips(want, comparableText(searchTitle(r.title)), 1) <= 1 }
}

/**
 * For a song with no artist: the result whose title is the same once spelling is set aside, when every such result is by one artist.
 * With the song's length known it must be within 3 seconds; without it, two different services must agree on that artist. Anything
 * less certain gives null: a wrong artist is worse than none.
 */
fun pickTitleOnly(results: List<ExternalMatch>, title: String, durationSec: Int): ExternalMatch? {
    val want = comparableText(searchTitle(cleanTitle(title, "Unknown artist")))
    if (want.length < 4) return null
    val same = results.filter { r ->
        r.artist.isNotBlank() && comparableText(searchTitle(r.title)) == want &&
            (durationSec <= 0 || (r.lengthSec > 0 && kotlin.math.abs(r.lengthSec - durationSec) <= 3))
    }
    if (same.isEmpty()) return null
    if (same.map { comparableText(firstArtist(it.artist)) }.toSet().size != 1) return null
    if (durationSec <= 0 && same.map { it.source }.toSet().size < 2) return null
    return same.firstOrNull { !isCompilationAlbum(it.album) } ?: same.first()
}

/**
 * True when a Deezer search found songs but shows none of them: Deezer does this where it is not offered (India, for one), and
 * every search there then comes back empty however well it is written.
 */
fun deezerHidesResults(root: JsonObject?): Boolean {
    if (root == null) return false
    val data = root["data"] as? JsonArray ?: return false
    val total = (root["total"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
    return data.isEmpty() && total > 0
}

/** First match safe to apply without asking: score >= 90 and length within 5s. */
fun pickMatch(matches: List<MbMatch>, durationSec: Int): MbMatch? {
    if (durationSec <= 0) return null
    return matches.firstOrNull { m -> m.score >= 90 && m.lengthSec != null && kotlin.math.abs(m.lengthSec - durationSec) <= 5 }
}

/** The album a MusicBrainz release belongs to. */
fun releaseGroupOf(release: JsonObject): String? = release.obj("release-group")?.str("id")

/** A search result the owner can apply to a song, from any service. */
class MetadataOption(
    val source: String,
    val title: String,
    val artist: String,
    val album: String,
    val lengthSec: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val releaseId: String? = null,
    val coverUrl: String? = null,
) {
    companion object {
        fun fromMusicBrainz(m: MbMatch) = MetadataOption(
            "MusicBrainz", m.title, m.artist, m.album, m.lengthSec, m.year, releaseId = m.releaseId,
        )

        fun fromExternal(m: ExternalMatch) = MetadataOption(
            m.source, m.title, m.artist, m.album, m.lengthSec, m.year, m.genre, coverUrl = m.coverUrl,
        )
    }
}

/** A cover found online that the owner can choose. */
class CoverOption(val url: String, val label: String)

enum class CoverWork { None, First, Upgrade }

/**
 * What a song on screen still needs for its cover. A thumbnail with a full-size source is upgraded
 * right away. Covers someone chose or edited are left alone.
 */
fun coverWorkFor(s: Song): CoverWork {
    if (s.cover_path == null) return CoverWork.First
    val hasSource = s.release_id != null || s.cover_url != null
    if (hasSource && !s.cover_hi_res && s.cover_at == 0L && !s.user_edited) return CoverWork.Upgrade
    return CoverWork.None
}

/**
 * What a file's own tags add to what's known. Only gaps are filled: an online match keeps what it
 * found, and a person's edits are never touched. Null when nothing's new.
 */
fun fillFromTags(s: Song, t: EmbeddedTags): Song? {
    if (s.user_edited) return null
    val album = (t.album ?: "").trim()
    val genre = (t.genre ?: "").trim()
    val artist = (t.artist ?: "").trim()
    val year = t.year?.takeIf { it in 1900..2100 }
    var fill = s
    if (s.album.isEmpty() && album.isNotEmpty()) fill = fill.copy(album = album)
    if (s.year == null && year != null) fill = fill.copy(year = year.toLong())
    if (s.genre == null && genre.isNotEmpty()) fill = fill.copy(genre = genre)
    if (s.artist == "Unknown artist" && artist.isNotEmpty()) fill = fill.copy(artist = artist)
    if (fill == s) return null
    return if (s.metadata_source == null) fill.copy(metadata_source = "File tags") else fill
}
