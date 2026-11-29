package io.max.paperplay.ui.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.max.paperplay.core.integrations.ImportStore
import io.max.paperplay.core.integrations.SpotifyLoginError
import io.max.paperplay.core.integrations.acceptMatch
import io.max.paperplay.core.integrations.importPlaylist
import io.max.paperplay.core.integrations.reviewCandidates
import io.max.paperplay.core.library.MissingTrack
import io.max.paperplay.core.library.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SPOTIFY = "https://open.spotify.com"

/** Settings > Spotify import. Reads a playlist link; with a Spotify login it reads every track. */
@Composable
internal fun SpotifyPage(backend: CoreBackend) {
    val store = remember { ImportStore(backend.services.library.repo, backend.services.driver) }
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var reviewing by remember { mutableStateOf<Long?>(null) }

    val toast = LocalListActions.current?.notice
    // Imports or refreshes one playlist: what to tell the person, and whether it worked.
    suspend fun importOne(url: String): Pair<String, Boolean> = try {
        val r = withContext(Dispatchers.Default) { importPlaylist(store, url, backend.http, backend.services.spotify::fetchPlaylist) }
        val more = if (r.limited) " Spotify's public page lists only the first 100 tracks." else ""
        "${r.name}: ${r.matched} in your library, ${r.missing} not yet.$more" to true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        (e.message ?: "The import failed.") to false
    }
    fun run(url: String) {
        busy = true
        message = null
        toast?.invoke("Refreshing from Spotify...")
        scope.launch {
            message = importOne(url).first
            busy = false
            version++
            message?.let { toast?.invoke(it) }
        }
    }
    // "Refreshing 3 of 12" while every imported playlist is refreshed, one after another.
    var refreshingAll by remember { mutableStateOf<String?>(null) }
    fun refreshAll(urls: List<String>) {
        if (urls.isEmpty()) return
        busy = true
        message = null
        scope.launch {
            var failed = 0
            try {
                for ((i, url) in urls.withIndex()) {
                    val step = "Refreshing ${i + 1} of ${urls.size}"
                    refreshingAll = step
                    toast?.invoke("$step from Spotify...")
                    if (!importOne(url).second) failed++
                    version++
                }
                message = "Refreshed ${urls.size - failed} of ${urls.size} playlists." + if (failed > 0) " $failed could not be read." else ""
            } finally {
                refreshingAll = null
                busy = false
                version++
            }
            message?.let { toast?.invoke(it) }
        }
    }

    SpotifyAccountSection(backend)

    // The account's own playlists, one tap to import or refresh (the paste box below stays for links of other people's playlists).
    val account = backend.services.spotify
    var mine by remember { mutableStateOf<List<io.max.paperplay.core.integrations.SpotifyListing>?>(null) }
    var loadingMine by remember { mutableStateOf(false) }
    @Suppress("UNUSED_EXPRESSION") version
    val importedNow = remember(version) { store.livePlaylists().associateBy { "${it.source_url}" } }
    LaunchedEffect(account.connected) {
        if (account.connected) {
            loadingMine = true
            mine = withContext(Dispatchers.Default) { runCatching { account.userPlaylists() }.getOrNull() }
            loadingMine = false
        } else mine = null
    }
    if (account.connected) {
        SettingsSection("Your Spotify playlists") {
        when {
            loadingMine -> Text("Loading your playlists", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            mine == null -> Text("Could not read your playlists. Check the connection above and reopen this page.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            mine!!.isEmpty() -> Text("No playlists on this account.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Playlists already in the app first, then the rest, each group in Spotify's order.
            else -> for ((i, l) in mine!!.sortedBy { importedNow["$SPOTIFY/playlist/${it.id}"] == null }.withIndex()) {
                if (i > 0) RowDivider()
                val url = "$SPOTIFY/playlist/${l.id}"
                val have = importedNow[url]
                SettingsRow(
                    l.name, icon = Icons.Rounded.QueueMusic,
                    subtitle = listOfNotNull(l.total?.let { "$it tracks" }, l.owner, if (have != null) "In your app" else null).joinToString(" · "),
                ) { OutlinedButton({ run(url) }, enabled = !busy) { Text(if (have != null) "Refresh" else "Import") } }
            }
        }
        }
    }

    SettingsSection("Import a link") {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Paste a Spotify playlist link. Songs you already have join a new playlist. The rest wait there and join when they show up in your library.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth(), label = { Text("Playlist link") }, singleLine = true)
        Button({ run(link.trim()) }, enabled = link.isNotBlank() && !busy) { Text(if (busy) "Importing" else "Import") }
        message?.let { Text(it, color = MaterialTheme.colorScheme.onSurface) }
    }
    }

    @Suppress("UNUSED_EXPRESSION") version
    val imported = remember(version) { store.livePlaylists().filter { "${it.source_url}".startsWith(SPOTIFY) } }
    if (imported.isNotEmpty()) SettingsSection("Imported playlists") {
    SettingsRow(
        "Refresh all", icon = Icons.Rounded.Sync,
        subtitle = refreshingAll ?: "Reads all ${imported.size} playlists from Spotify again, one after another",
        enabled = !busy, onClick = { refreshAll(imported.map { "${it.source_url}" }) },
    )
    for (p in imported) {
        RowDivider()
        val waiting = remember(version) { store.missing(p.id) }
        SettingsRow(p.name, icon = Icons.Rounded.QueueMusic, subtitle = if (waiting.isEmpty()) "Everything is in your library" else "${waiting.size} not in your library yet",
            onClick = { reviewing = if (reviewing == p.id) null else p.id }) {
            OutlinedButton({ run("${p.source_url}") }, enabled = !busy) { Text("Refresh") }
        }
        if (reviewing == p.id) ReviewList(backend, store, waiting) { version++ }
    }
    }
}

@Composable
private fun ReviewList(backend: CoreBackend, store: ImportStore, waiting: List<MissingTrack>, onChange: () -> Unit) {
    // Songs the index has for tracks still missing: a plus button copies one, or the app does it on its own.
    if (backend.pref("index_auto_copy") == "true") {
        Text("Songs are fetched automatically", Modifier.padding(horizontal = 36.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        for (t in waiting.take(30)) {
            Column(Modifier.padding(vertical = 2.dp)) {
                Text("${t.title} - ${t.artist}", Modifier.padding(horizontal = 36.dp), style = MaterialTheme.typography.titleSmall)
                IndexMatchRow(backend, t.title, t.artist, t.duration_sec.toInt())
            }
        }
    }
    // Reads and compares the whole library, so not while drawing.
    val found by androidx.compose.runtime.produceState<Map<String, List<io.max.paperplay.core.library.Song>>?>(null, waiting) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { reviewCandidates(store, waiting) }
    }
    // A write waits while an index or scan holds the library, so not where the screen is drawn. One tap per track.
    val scope = rememberCoroutineScope()
    var accepting by remember { mutableStateOf(setOf<String>()) }
    val accept = { t: MissingTrack, s: Song ->
        if (t.track_key !in accepting) {
            accepting = accepting + t.track_key
            scope.launch {
                try {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { acceptMatch(store, t, s) }
                    onChange()
                } finally {
                    accepting = accepting - t.track_key
                }
            }
        }
    }
    val candidates = found ?: return
    val withMatches = waiting.filter { candidates[it.track_key].orEmpty().isNotEmpty() }
    if (withMatches.isEmpty()) {
        Text("No close matches in your library to review.", Modifier.padding(horizontal = 36.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    for (t in withMatches) {
        Column(Modifier.padding(horizontal = 36.dp, vertical = 4.dp)) {
            Text("${t.title} - ${t.artist}", style = MaterialTheme.typography.titleSmall)
            for (s in candidates[t.track_key].orEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${s.title} - ${s.artist}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton({ accept(t, s) }, enabled = t.track_key !in accepting) { Text("This one") }
                }
            }
        }
    }
}

/** Client id, log in and log out. The login lets imports read every track, not the first 100. */
@Composable
internal fun SpotifyAccountSection(backend: CoreBackend) {
    val account = backend.services.spotify
    val env = io.max.paperplay.ui.LocalAppEnv.current
    val scope = rememberCoroutineScope()
    var clientId by remember { mutableStateOf(account.clientId.orEmpty()) }
    var connected by remember { mutableStateOf(account.connected) }
    var user by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showId by remember { mutableStateOf(false) }
    val redirect = env?.authRedirect
    val redirectUri = env?.authRedirectUri.orEmpty()

    LaunchedEffect(connected) {
        user = if (connected) withContext(Dispatchers.Default) { runCatching { account.userName() }.getOrNull() } else null
    }

    SettingsSection("Spotify account") {
    // Logged in: one row with who and a Log out button; the setup text and client id only matter before that.
    if (connected) {
        SettingsRow(if (user != null) "Logged in as $user" else "Logged in", icon = Icons.Rounded.AccountCircle, subtitle = "Your playlists are listed below") {
            OutlinedButton({ account.disconnect(); connected = false; message = null }) { Text("Log out") }
        }
    }
    if (!connected) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Log in with your own Spotify app to import whole playlists, not only the first 100 tracks. It works for playlists you own or share. " +
                "Create an app in the Spotify developer dashboard and add this redirect link to it: $redirectUri",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            clientId, { clientId = it; account.clientId = it }, Modifier.fillMaxWidth(),
            label = { Text("Client id") }, singleLine = true, enabled = !connected,
            // Hidden by default so it is not read off the screen; the eye shows it.
            visualTransformation = if (showId) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
            trailingIcon = {
                androidx.compose.material3.IconButton({ showId = !showId }) {
                    androidx.compose.material3.Icon(if (showId) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showId) "Hide client id" else "Show client id")
                }
            },
        )
        run {
            Button(
                {
                    busy = true
                    message = null
                    scope.launch {
                        message = try {
                            account.clientId = clientId
                            account.connect(redirect!!, redirectUri)
                            connected = true
                            null
                        } catch (e: SpotifyLoginError) {
                            e.message
                        } catch (e: Exception) {
                            "The login failed."
                        }
                        busy = false
                    }
                },
                enabled = clientId.isNotBlank() && !busy && redirect != null,
            ) { Text(if (busy) "Waiting for Spotify" else "Log in") }
            if (redirect == null) Text("Logging in is not available here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    message?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
    }
}

@org.jetbrains.compose.ui.tooling.preview.Preview
@Composable
private fun SpotifySectionPhonePreview() {
    io.max.paperplay.ui.theme.PaperPlayTheme {
        androidx.compose.foundation.layout.Box(Modifier.padding(16.dp)) {
            SectionLabel("Spotify account")
        }
    }
}

@org.jetbrains.compose.ui.tooling.preview.Preview
@Composable
private fun SpotifySectionDesktopPreview() {
    io.max.paperplay.ui.theme.PaperPlayTheme {
        androidx.compose.foundation.layout.Box(Modifier.padding(32.dp)) {
            SectionLabel("Spotify account")
        }
    }
}
