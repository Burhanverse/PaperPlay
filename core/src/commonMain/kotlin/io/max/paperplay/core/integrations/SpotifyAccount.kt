package io.max.paperplay.core.integrations

import io.max.paperplay.core.app.SecretStore
import io.max.paperplay.core.backup.SecretKeys
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.time.Clock
import kotlin.time.Instant

class SpotifyLoginError(message: String) : Exception(message)

/** One of the account's playlists, as the list shows it. */
data class SpotifyListing(val id: String, val name: String, val total: Int?, val owner: String?, val ownerId: String? = null)

/**
 * The owner's own Spotify login, with a client id they made and PKCE (no client secret).
 * It lets a playlist import read every track through the Web API instead of the first 100
 * of the public page. The refresh token and client id live in the secret store.
 */
class SpotifyAccount(private val secrets: SecretStore, private val http: HttpFetcher) {
    private var accessToken: String? = null
    private var expiresAtMs = 0L

    var clientId: String?
        get() = secrets.get(SecretKeys.SPOTIFY_CLIENT_ID)?.takeIf { it.isNotBlank() }
        set(v) {
            val t = v?.trim().orEmpty()
            if (t.isEmpty()) secrets.remove(SecretKeys.SPOTIFY_CLIENT_ID) else secrets.put(SecretKeys.SPOTIFY_CLIENT_ID, t)
        }

    val connected: Boolean get() = secrets.get(SecretKeys.SPOTIFY_REFRESH_TOKEN) != null

    /** Signed in with permission to change playlists. Logins from before this was asked for need a new sign-in. */
    val canWrite: Boolean get() = connected && secrets.get(SecretKeys.SPOTIFY_SCOPE)?.contains("playlist-modify") == true

    private var meId: String? = null

    /** The logged-in account's own playlists, the only ones Spotify lets it add to (collaborative ones aside). */
    suspend fun ownPlaylists(): List<SpotifyListing>? {
        val me = meId ?: get("https://api.spotify.com/v1/me")?.takeIf { it.status == 200 }
            ?.let { runCatching { (Json.parseToJsonElement(it.text) as? JsonObject)?.str("id") }.getOrNull() }?.also { meId = it } ?: return null
        return userPlaylists()?.filter { it.ownerId == me }
    }

    /**
     * Finds the song on Spotify (same title, artist and length within 5 s, as Song info matches) and adds it to [playlistId]. Spotify
     * takes only its own tracks, never a file. Returns what happened, for the log.
     */
    suspend fun addSong(playlistId: String, title: String, artist: String, durationSec: Int): String {
        if (!canWrite) return "Sign in to Spotify again to allow adding songs."
        val hits = searchTracks(io.max.paperplay.core.app.searchTerm(title, artist)) ?: return "Spotify did not answer the search; try again later."
        val hit = io.max.paperplay.core.metadata.pickExternal(hits, title, artist, durationSec)
            ?: return "\"$title\" is not on Spotify (no track with the same title, artist and length)."
        val id = hit.spotifyId ?: return "Spotify's answer had no track id."
        val t = accessToken() ?: return "Not signed in to Spotify."
        val body = """{"uris":["spotify:track:$id"]}""".encodeToByteArray()
        val h = mapOf("Authorization" to "Bearer $t", "Content-Type" to "application/json")
        var res = http.send(HttpRequest("https://api.spotify.com/v1/playlists/$playlistId/items", "POST", h, body))
        // Older API name, in case the new one is not served.
        if (res.status == 404) res = http.send(HttpRequest("https://api.spotify.com/v1/playlists/$playlistId/tracks", "POST", h, body))
        return when (res.status) {
            200, 201 -> "Added \"${hit.title}\" by ${hit.artist} to the Spotify playlist."
            401, 403 -> "Spotify refused (${res.status}): sign in to Spotify again and use a playlist you own."
            else -> "Spotify answered with error ${res.status}; nothing was added."
        }
    }

    fun disconnect() {
        secrets.remove(SecretKeys.SPOTIFY_SCOPE)
        secrets.remove(SecretKeys.SPOTIFY_REFRESH_TOKEN)
        accessToken = null
    }

    /** Signs in through the browser; [redirect] returns the callback on [redirectUri]. */
    suspend fun connect(redirect: AuthRedirect, redirectUri: String) {
        val id = clientId ?: throw SpotifyLoginError("Enter your client id first.")
        val verifier = randomText(64)
        val state = randomText(16)
        val challenge = base64Url(sha256(verifier.encodeToByteArray()))
        val url = urlWith(
            "https://accounts.spotify.com/authorize",
            mapOf(
                "client_id" to id,
                "response_type" to "code",
                "redirect_uri" to redirectUri,
                "scope" to SCOPES,
                "state" to state,
                "code_challenge_method" to "S256",
                "code_challenge" to challenge,
            ),
        )
        // Kept on disk while the browser is open: Android may end the app there, and the return link then resumes it.
        secrets.put(SecretKeys.SPOTIFY_PENDING, listOf(state, verifier, redirectUri).joinToString("\n"))
        try {
            finish(redirect.authorize(url, redirectUri), id, state, verifier, redirectUri)
        } finally {
            secrets.remove(SecretKeys.SPOTIFY_PENDING)
        }
    }

    /**
     * Finishes a login whose app was ended during the browser step, from the callback [query]. False when no
     * login was waiting or the reply is not for it (nothing changes then). Throws [SpotifyLoginError] if Spotify refuses.
     */
    suspend fun resume(query: Map<String, String>): Boolean {
        val parts = secrets.get(SecretKeys.SPOTIFY_PENDING)?.split("\n") ?: return false
        val id = clientId
        if (parts.size != 3 || id == null || query["state"] != parts[0]) return false
        secrets.remove(SecretKeys.SPOTIFY_PENDING)
        finish(query, id, parts[0], parts[1], parts[2])
        return true
    }

    private suspend fun finish(q: Map<String, String>, id: String, state: String, verifier: String, redirectUri: String) {
        if (q["state"] != state) throw SpotifyLoginError("Spotify's reply did not match. Try again.")
        val code = q["code"] ?: throw SpotifyLoginError("Spotify refused: ${q["error"] ?: "unknown reason"}.")
        token(
            mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to redirectUri,
                "client_id" to id,
                "code_verifier" to verifier,
            ),
        )
    }

    /** The account's display name, or null if it can't be read. */
    suspend fun userName(): String? {
        val res = get("https://api.spotify.com/v1/me") ?: return null
        if (res.status != 200) return null
        val o = runCatching { Json.parseToJsonElement(res.text) as? JsonObject }.getOrNull() ?: return null
        return o.str("display_name") ?: o.str("id")
    }

    /**
     * Reads the whole playlist [id] through the API. Null when not logged in, or when Spotify won't
     * show this playlist to the account (not owned or shared), so the caller can fall back.
     */
    /** The playlists of the logged-in account (its own and followed ones), or null when not logged in or Spotify did not answer. */
    suspend fun userPlaylists(): List<SpotifyListing>? {
        if (!connected) return null
        val out = ArrayList<SpotifyListing>()
        var next: String? = "https://api.spotify.com/v1/me/playlists?limit=50"
        while (next != null && out.size < 500) {
            val res = get(next) ?: return null
            if (res.status != 200) return null
            val page = runCatching { Json.parseToJsonElement(res.text) as? JsonObject }.getOrNull() ?: return null
            for (e in page["items"] as? JsonArray ?: JsonArray(emptyList())) {
                val o = e as? JsonObject ?: continue
                val id = o.str("id") ?: continue
                val total = ((o["tracks"] as? JsonObject)?.get("total") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                val owner = o["owner"] as? JsonObject
                out += SpotifyListing(id, o.str("name") ?: "Playlist", total, owner?.str("display_name"), owner?.str("id"))
            }
            next = page.str("next")
        }
        return out
    }

    suspend fun fetchPlaylist(id: String): FetchedPlaylist? {
        if (!connected) return null
        val about = get("https://api.spotify.com/v1/playlists/$id?fields=name") ?: return null
        if (about.status == 403 || about.status == 404) return null
        if (about.status != 200) throw ImportError(spotifyBusy(about.status))
        val name = (Json.parseToJsonElement(about.text) as? JsonObject)?.str("name") ?: "Imported playlist"
        val tracks = ArrayList<ImportedTrack>()
        var next: String? = "https://api.spotify.com/v1/playlists/$id/items?limit=100"
        while (next != null) {
            val res = get(next) ?: return null
            if (res.status == 403 || res.status == 404) return null
            if (res.status != 200) throw ImportError(spotifyBusy(res.status))
            val page = Json.parseToJsonElement(res.text) as? JsonObject ?: throw ImportError("Spotify's answer could not be read.")
            tracks += parseSpotifyItems(page["items"] as? JsonArray ?: JsonArray(emptyList()))
            next = page.str("next")
        }
        return FetchedPlaylist(name, tracks)
    }

    /** Spotify now and then answers 429 or 5xx for a moment (a 500 item playlist is several requests), so those are retried a few times. */
    @Volatile private var searchUntil = 0L // no searches before this time (after a 429 with a long Retry-After)

    /**
     * Songs matching [term] from the Web API search, for song info. Null when not signed in, while Spotify asked to wait (429), or
     * when it did not answer, so the caller simply goes on without it. A short Retry-After (up to 5 s) is waited once; a longer one
     * pauses searches for that long.
     */
    suspend fun searchTracks(term: String, limit: Int = 10): List<io.max.paperplay.core.metadata.ExternalMatch>? {
        if (!connected || term.isBlank()) return null
        if (Clock.System.now().toEpochMilliseconds() < searchUntil) return null
        val t = accessToken() ?: return null
        val url = spotifySearchUrl(term, limit)
        var res = http.send(HttpRequest(url, headers = mapOf("Authorization" to "Bearer $t")))
        if (res.status == 429) {
            val secs = retryAfterSeconds(res) ?: 30L
            if (secs > 5) {
                searchUntil = Clock.System.now().toEpochMilliseconds() + secs.coerceAtMost(3600L) * 1000L
                return null
            }
            kotlinx.coroutines.delay(secs * 1000)
            res = http.send(HttpRequest(url, headers = mapOf("Authorization" to "Bearer $t")))
            if (res.status == 429) {
                searchUntil = Clock.System.now().toEpochMilliseconds() + (retryAfterSeconds(res) ?: 30L).coerceAtMost(3600L) * 1000L
                return null
            }
        }
        if (res.status == 401) accessToken = null // asked again with a fresh token next time
        if (res.status != 200) return null
        return parseSpotifySearch(res.text)
    }

    private fun retryAfterSeconds(res: HttpResponse): Long? =
        res.headers.entries.firstOrNull { it.key.equals("Retry-After", true) }?.value?.trim()?.toLongOrNull()?.takeIf { it >= 0 }

    private fun spotifyBusy(status: Int) =
        if (status == 429 || status in 500..599) "Spotify is busy right now (error $status). Nothing was changed; try again in a minute."
        else "Spotify answered with error $status."

    private suspend fun get(url: String): HttpResponse? {
        val t = accessToken() ?: return null
        var res = http.send(HttpRequest(url, headers = mapOf("Authorization" to "Bearer $t")))
        var attempt = 0
        while ((res.status == 429 || res.status in 500..599) && attempt < 4) {
            val wait = (res.headers.entries.firstOrNull { it.key.equals("Retry-After", true) }?.value?.toLongOrNull() ?: (1L shl attempt)).coerceIn(1L, 10L)
            kotlinx.coroutines.delay(wait * 1000)
            attempt++
            res = http.send(HttpRequest(url, headers = mapOf("Authorization" to "Bearer $t")))
        }
        return res
    }

    private val tokenLock = kotlinx.coroutines.sync.Mutex()

    // One at a time: a refresh token works once, so two refreshes at the same moment would end the login.
    private suspend fun accessToken(): String? {
        tokenLock.lock()
        return try { freshToken() } finally { tokenLock.unlock() }
    }

    private suspend fun freshToken(): String? {
        val now = Clock.System.now().toEpochMilliseconds()
        accessToken?.let { if (now < expiresAtMs) return it }
        val refresh = secrets.get(SecretKeys.SPOTIFY_REFRESH_TOKEN) ?: return null
        val id = clientId ?: return null
        return try {
            token(mapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to id))
        } catch (e: SpotifyLoginError) {
            null
        }
    }

    private suspend fun token(form: Map<String, String>): String {
        val res = http.send(
            HttpRequest(
                "https://accounts.spotify.com/api/token", "POST",
                mapOf("Content-Type" to "application/x-www-form-urlencoded"), formEncode(form).encodeToByteArray(),
            ),
        )
        if (res.status != 200) {
            // A refused refresh token means the login is over.
            if (form["grant_type"] == "refresh_token" && res.status == 400 && form["refresh_token"] == secrets.get(SecretKeys.SPOTIFY_REFRESH_TOKEN)) disconnect()
            throw SpotifyLoginError("Spotify refused the sign-in (${res.status}). Check your client id.")
        }
        val o = Json.parseToJsonElement(res.text) as? JsonObject ?: throw SpotifyLoginError("Spotify's answer could not be read.")
        val access = o.str("access_token") ?: throw SpotifyLoginError("Spotify's answer could not be read.")
        val secs = (o["expires_in"] as? JsonPrimitive)?.intOrNull ?: 3600
        accessToken = access
        expiresAtMs = Clock.System.now().toEpochMilliseconds() + (secs - 60) * 1000L
        o.str("refresh_token")?.let { secrets.put(SecretKeys.SPOTIFY_REFRESH_TOKEN, it) }
        o.str("scope")?.let { secrets.put(SecretKeys.SPOTIFY_SCOPE, it) }
        return access
    }

    private companion object {
        const val SCOPES = "playlist-read-private playlist-read-collaborative playlist-modify-private playlist-modify-public"
        const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        fun randomText(n: Int): String =
            secureRandomBytes(n).joinToString("") { LETTERS[(it.toInt() and 0xff) % LETTERS.length].toString() }

        /** Base64url without padding. */
        fun base64Url(b: ByteArray): String = buildString {
            var i = 0
            while (i < b.size) {
                val n = ((b[i].toInt() and 0xff) shl 16) or
                    ((if (i + 1 < b.size) b[i + 1].toInt() and 0xff else 0) shl 8) or
                    (if (i + 2 < b.size) b[i + 2].toInt() and 0xff else 0)
                append(B64[(n shr 18) and 63]).append(B64[(n shr 12) and 63])
                if (i + 1 < b.size) append(B64[(n shr 6) and 63])
                if (i + 2 < b.size) append(B64[n and 63])
                i += 3
            }
        }
    }
}

/** Tracks from one page of Spotify's playlist items. Local files and episodes are left out. */
fun parseSpotifyItems(items: JsonArray): List<ImportedTrack> = items.mapNotNull { raw ->
    val entry = raw as? JsonObject ?: return@mapNotNull null
    val t = (entry["item"] ?: entry["track"]) as? JsonObject ?: return@mapNotNull null
    val uri = t.str("uri")?.takeIf { it.startsWith("spotify:track:") } ?: return@mapNotNull null
    val artists = ((t["artists"] as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { (it as? JsonObject)?.str("name") }.joinToString(", ")
    val added = entry.str("added_at")?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }
    ImportedTrack(uri, t.str("name") ?: "", artists, millisToSeconds(t["duration_ms"]), added)
}

/** The Web API track search for [term]. */
fun spotifySearchUrl(term: String, limit: Int = 10): String =
    urlWith("https://api.spotify.com/v1/search", mapOf("q" to term, "type" to "track", "limit" to limit.toString()))

/** The tracks of a Web API search answer; empty when it cannot be read. */
fun parseSpotifySearch(text: String): List<io.max.paperplay.core.metadata.ExternalMatch> {
    val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return emptyList()
    val items = ((root["tracks"] as? JsonObject)?.get("items") as? JsonArray) ?: return emptyList()
    return items.filterIsInstance<JsonObject>().map { io.max.paperplay.core.metadata.ExternalMatch.fromSpotify(it) }.filter { it.title.isNotBlank() }
}
