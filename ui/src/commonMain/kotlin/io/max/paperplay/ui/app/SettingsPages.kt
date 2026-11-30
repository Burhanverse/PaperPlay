package io.max.paperplay.ui.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.max.paperplay.core.recs.TasteSettings
import io.max.paperplay.core.recs.WeatherPlace
import io.max.paperplay.ui.state.ShuffleUi
import io.max.paperplay.ui.state.SmartShuffleModeUi
import kotlinx.coroutines.launch

/** Settings > Mixes > Mixes and learning. */
@Composable
internal fun MixLearnPage(
    backend: CoreBackend,
    onOpenExcluded: () -> Unit = {},
    onClear: () -> Unit,
) {
    val t by backend.taste.collectAsState()
    val toast = LocalAppToast.current
    SectionLabel("Mixes")
    SwitchRow("Show daily mixes on Home", t.showMixes, { v -> backend.updateTaste { it.copy(showMixes = v) } }, Icons.Rounded.AutoAwesome)
    SettingsRow(
        "Refresh daily mixes",
        icon = Icons.Rounded.Refresh,
        subtitle = "Rebuild today's mixes now",
        onClick = { backend.refreshMixes(); toast?.invoke("Refreshing daily mixes", null, null) },
    )
    val keep by backend.keepPlaying.collectAsState()
    SwitchRow("Keep playing when a list ends", keep, { v -> backend.setKeepPlaying(v) },
        subtitle = "Adds a related song from your whole library, picked the way mixes are, instead of stopping")
    SectionLabel("Smart Shuffle")
    val pb by backend.playbackMeta.collectAsState()
    val smartMode by backend.smartShuffleMode.collectAsState()
    SwitchRow(
        "Smart Shuffle",
        pb.shuffleMode == ShuffleUi.Smart,
        { on -> backend.setShuffleMode(if (on) ShuffleUi.Smart else ShuffleUi.Off) },
        Icons.Rounded.AutoAwesome,
        subtitle = "Adapts your upcoming queue from how tracks sound and what you skip",
    )
    ChoiceRow(SmartShuffleModeUi.entries, smartMode, { it.label }, { backend.setSmartShuffleMode(it) })
    val counts by produceState<Pair<Long, Int>?>(null, pb.current?.id) {
        value = backend.analysedSongCounts()
    }
    val analysisSubtitle = counts?.let { (analysed, total) ->
        if (backend.audioAnalysisSupported) "$analysed of $total songs analysed"
        else "$analysed of $total songs analysed (uses tags and listening history on desktop)"
    } ?: "Counting analysed songs"
    SettingsRow("Audio analysis", icon = Icons.Rounded.GraphicEq, subtitle = analysisSubtitle)
    SectionLabel("Learn your taste from")
    SwitchRow("Favorites", t.learnsFrom(TasteSettings.FAVORITES_KEY), { v -> backend.updateTaste { it.copy(sources = it.sources + (TasteSettings.FAVORITES_KEY to v)) } }, Icons.Rounded.Favorite)
    for ((key, name) in remember { backend.playlistKeys() }) {
        SwitchRow(name, t.learnsFrom(key), { v -> backend.updateTaste { it.copy(sources = it.sources + (key to v)) } }, Icons.Rounded.QueueMusic, "Playlist")
    }
    SwitchRow("What I play and skip", t.useListens, { v -> backend.updateTaste { it.copy(useListens = v) } },
        subtitle = "How much of each song you hear, at what time, and what you play after it. Stays on this device")
    SectionLabel("Song information")
    SwitchRow("Look up lyrics and genres", t.lookups, { v -> backend.updateTaste { it.copy(lookups = v) } },
        subtitle = "Looks up about one song a second in the background")
    SectionLabel("Learned data")
    val excluded by produceState<List<io.max.paperplay.ui.state.SongUi>?>(null) {
        value = backend.rejectedFromMixes()
    }
    val excludedSubtitle = when (val list = excluded) {
        null -> "Checking excluded songs"
        else -> if (list.isEmpty()) "None" else if (list.size == 1) "1 song" else "${list.size} songs"
    }
    NavRow("Excluded from mixes", subtitle = excludedSubtitle, icon = Icons.Rounded.Block, onClick = onOpenExcluded)
    SettingsRow("Clear what mixes have learned", icon = Icons.Rounded.DeleteSweep, onClick = onClear,
        subtitle = "Every listen, play and skip counts, and the \"Never in mixes\" choices")
}

/** Settings > Mixes and learning > Excluded from mixes: undo "Never in mixes" choices. */
@Composable
internal fun ExcludedMixesPage(backend: CoreBackend) {
    var bump by remember { mutableStateOf(0) }
    val excluded by produceState<List<io.max.paperplay.ui.state.SongUi>?>(null, bump) {
        value = backend.rejectedFromMixes()
    }
    val toast = LocalAppToast.current
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val list = excluded
        when {
            list == null -> Text("Loading excluded songs", color = MaterialTheme.colorScheme.onSurfaceVariant)
            list.isEmpty() -> Text("No songs are excluded from mixes.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                Text(
                    "Songs marked \"Never in mixes\" stay out of Daily Mixes and autoplay until you allow them again.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                for (song in list) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(song.title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text(song.artist, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(
                            onClick = {
                                backend.unrejectFromMix(song.id)
                                bump++
                                toast?.invoke("Allowed in future mixes", null, null)
                            },
                            modifier = Modifier.semantics {
                                contentDescription = "Allow ${song.title} in mixes again"
                            },
                        ) {
                            Text("Allow")
                        }
                    }
                }
            }
        }
    }
}

/** Settings > Mixes > Weather. Only the chosen city's coordinates are sent, to Open-Meteo. */
@Composable
internal fun WeatherPage(backend: CoreBackend) {
    val place by backend.weatherPlace.collectAsState()
    val kind by backend.weather.collectAsState()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<WeatherPlace>?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Weather mixes need a city. Only its coordinates are sent, to Open-Meteo, at most once an hour. Nothing is sent until you pick one.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        place?.let { p ->
            SettingsRow(p.name, icon = Icons.Rounded.Cloud, subtitle = kind?.let { "Right now: ${it.name.lowercase()}" } ?: "Checking the weather")
            OutlinedButton({ backend.setPlace(null) }) { Text("Turn weather off") }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("City") }, singleLine = true)
        Button({ busy = true; scope.launch { results = backend.searchPlaces(query); busy = false } }, enabled = query.isNotBlank() && !busy) {
            Text(if (busy) "Searching" else "Search")
        }
        results?.let { found ->
            if (found.isEmpty()) Text("No city found. Try just the city name.", color = MaterialTheme.colorScheme.error)
            found.forEach { p -> NavRow(p.name, icon = Icons.Rounded.Place) { backend.setPlace(p); results = null; query = "" } }
        }
    }
}

/** Settings > Devices > Connection. */
@Composable
internal fun ConnectionPage(conn: ConnectionUi, backend: CoreBackend) {
    val state = when {
        conn.ready -> "Connected as your bot"
        conn.state.isEmpty() -> "Not connected"
        else -> "Connecting (${conn.state.removePrefix("authorizationState")})"
    }
    SettingsSection("Telegram") {
        SettingsRow("Main bot", icon = Icons.Rounded.Send, subtitle = state) {
            if (!conn.ready) OutlinedButton(backend::connect) { Text("Reconnect") }
        }
        if (conn.error != null) { RowDivider(); SettingsRow("Last problem", icon = Icons.Rounded.ErrorOutline, subtitle = conn.error) }
        RowDivider()
        SettingsRow("Channels", icon = Icons.Rounded.Forum, subtitle = "${conn.chats.size} added")
    }
    LanConnectionPage(backend)
}

@org.jetbrains.compose.ui.tooling.preview.Preview
@Composable
private fun ConnectionPagePhonePreview() {
    io.max.paperplay.ui.theme.PaperPlayTheme {
        androidx.compose.foundation.layout.Box(Modifier.size(390.dp, 300.dp)) {
            SettingsRow("Telegram", icon = Icons.Rounded.Send, subtitle = "Connected as your bot")
        }
    }
}

@org.jetbrains.compose.ui.tooling.preview.Preview
@Composable
private fun ConnectionPageDesktopPreview() {
    io.max.paperplay.ui.theme.PaperPlayTheme {
        androidx.compose.foundation.layout.Box(Modifier.size(1024.dp, 300.dp)) {
            SettingsRow("Telegram", icon = Icons.Rounded.Send, subtitle = "Connected as your bot")
        }
    }
}
