package io.max.paperplay.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.max.paperplay.core.library.RewindData
import io.max.paperplay.core.library.RewindSongTotal
import io.max.paperplay.ui.components.AppIcon
import io.max.paperplay.ui.components.CoverImage
import io.max.paperplay.ui.state.SongUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun plural(n: Long, one: String, many: String = one + "s") = "${grouped(n)} ${if (n == 1L) one else many}"

/** Settings > History > Rewind: a year of listening from every linked device. */
@Composable
internal fun RewindPage(backend: CoreBackend) {
    var years by remember { mutableStateOf<List<Int>?>(null) }
    var year by remember { mutableStateOf<Int?>(null) }
    var data by remember { mutableStateOf<Pair<RewindData, Map<String, SongUi>>?>(null) }
    LaunchedEffect(Unit) {
        val found = withContext(Dispatchers.Default) { backend.rewindYears() }
        years = found
        year = found.firstOrNull()
    }
    LaunchedEffect(year) {
        val y = year ?: return@LaunchedEffect
        data = null
        data = withContext(Dispatchers.Default) { backend.rewind(y) }
    }
    val on by backend.rewindOn.collectAsState()
    SwitchRow(
        "Show Rewind on Home", on, backend::setRewindOn, Icons.Rounded.EventRepeat,
        "Turns itself back on on 1 December, so you see the whole year",
    )
    val music by backend.rewindMusic.collectAsState()
    DropdownRow(
        "Music in the story", music, RewindMusic.entries, { it.label }, backend::setRewindMusic, Icons.Rounded.MusicNote,
        "Your top songs play privately and what was playing comes back after",
    )
    val ys = years ?: run {
        Text("Reading", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    if (ys.isEmpty()) {
        Text("Nothing yet. Rewind fills up as you listen.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    if (ys.size > 1) ChoiceRow(ys, year ?: ys.first(), { it.toString() }, { year = it })
    val (r, songs) = data ?: run {
        Text("Reading", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    RewindBody(r, songs, isThisYear = r.year == ys.first(), onPlay = { list, i -> backend.play(list, i) }, startMusic = { backend.startRewindMusic(r) })
}

@Composable
internal fun RewindBody(
    r: RewindData, songs: Map<String, SongUi>, isThisYear: Boolean, onPlay: (List<SongUi>, Int) -> Unit, startMusic: () -> (() -> Unit) = { {} },
) {
    val scheme = MaterialTheme.colorScheme
    var story by remember { mutableStateOf(false) }
    if (story) RewindStory(r, songs, isThisYear, onPlay, startMusic) { story = false }
    // The way in: a card in the theme's colours that opens the full-screen story.
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(scheme.primaryContainer, scheme.tertiaryContainer)))
            .clickable { story = true }.padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(if (isThisYear) "Your ${r.year} so far" else "Your ${r.year}", style = MaterialTheme.typography.titleMedium, color = scheme.onPrimaryContainer)
        Text(plural(r.totalMs / 60_000, "minute"), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black, color = scheme.onPrimaryContainer)
        Text(
            "${fmtSpokenTime(r.totalMs)} of music on ${plural(r.activeDays.toLong(), "day")}" +
                if (r.devices > 1) ", across ${r.devices} devices" else "",
            style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer.copy(alpha = 0.8f),
        )
        Button({ story = true }, Modifier.padding(top = 12.dp)) {
            AppIcon(Icons.Rounded.PlayArrow, null)
            Text("Play your Rewind", Modifier.padding(start = 8.dp))
        }
    }

    SettingsSection("The year in numbers") {
        SettingsRow(plural(r.distinctSongs.toLong(), "song"), icon = Icons.Rounded.MusicNote, subtitle = "${plural(r.fullPlays, "play")} heard to the end")
        RowDivider()
        SettingsRow(plural(r.distinctArtists.toLong(), "artist"), icon = Icons.Rounded.Person)
        RowDivider()
        SettingsRow("${plural(r.longestStreak.toLong(), "day")} in a row", icon = Icons.Rounded.LocalFireDepartment, subtitle = "Longest run of days in a row with music")
        r.busiestDay?.let { d ->
            RowDivider()
            SettingsRow("Busiest day, ${rewindDayLabel(d.day)}", icon = Icons.Rounded.CalendarMonth, subtitle = fmtSpokenTime(d.ms))
        }
    }

    val playable = r.topSongs.mapNotNull { songs[it.song.uid] }
    r.topSongs.firstOrNull()?.let { top ->
        SectionLabel("Your top song")
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val ui = songs[top.song.uid]
            CoverImage(ui?.coverUri, top.song.uid, size = 96.dp, radius = 16.dp)
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(top.song.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(top.song.artist, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(fmtSpokenTime(top.ms), style = MaterialTheme.typography.bodyMedium, color = scheme.primary)
            }
        }
    }
    if (playable.isNotEmpty()) {
        FilledTonalButton({ onPlay(playable, 0) }, Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
            AppIcon(Icons.Rounded.PlayArrow, null)
            Text("Play your top songs", Modifier.padding(start = 8.dp))
        }
    }
    if (r.topSongs.isNotEmpty()) SongList("Top songs", r.topSongs, songs, playable, onPlay)

    if (r.topArtists.isNotEmpty()) {
        SettingsSection("Top artists") {
            r.topArtists.forEachIndexed { i, a ->
                if (i > 0) RowDivider()
                SettingsRow("${i + 1}. ${a.name}", trailing = { Text(fmtTime(a.ms)) })
            }
        }
    }
    if (r.topAlbums.isNotEmpty()) {
        SettingsSection("Top albums") {
            r.topAlbums.take(5).forEachIndexed { i, a ->
                if (i > 0) RowDivider()
                SettingsRow("${i + 1}. ${a.album}", subtitle = a.artist, trailing = { Text(fmtTime(a.ms)) })
            }
        }
    }
    if (r.topGenres.isNotEmpty()) {
        SettingsSection("Top genres") {
            r.topGenres.forEachIndexed { i, g ->
                if (i > 0) RowDivider()
                SettingsRow(g.name, icon = Icons.Rounded.Category, trailing = { Text("${g.percent} %") })
            }
        }
    }

    SectionLabel("Month by month")
    MonthBars(r.monthMs)

    if (r.newSongs > 0) {
        SettingsSection("New to you") {
            SettingsRow(plural(r.newSongs.toLong(), "song"), icon = Icons.Rounded.Explore, subtitle = "Heard for the first time this year")
            r.topNewSong?.let { t ->
                RowDivider()
                SongLine(t, songs[t.song.uid], "Best find, ${fmtTime(t.ms)}") { songs[t.song.uid]?.let { onPlay(listOf(it), 0) } }
            }
        }
    }
    if (r.newFavorites.isNotEmpty()) {
        val favs = r.newFavorites.mapNotNull { songs[it.song.uid] }
        SongList("Favourites added (${r.newFavorites.size})", r.newFavorites.take(10), songs, favs, onPlay)
    }
}

@Composable
private fun SongList(title: String, list: List<RewindSongTotal>, songs: Map<String, SongUi>, playable: List<SongUi>, onPlay: (List<SongUi>, Int) -> Unit) {
    SettingsSection(title) {
        list.forEachIndexed { i, t ->
            if (i > 0) RowDivider()
            val ui = songs[t.song.uid]
            val plays = if (t.plays > 0) " · ${plural(t.plays, "play")}" else ""
            SongLine(t, ui, "${t.song.artist}$plays") {
                val at = playable.indexOfFirst { it.id == t.song.uid }
                if (at >= 0) onPlay(playable, at)
            }
        }
    }
}

@Composable
private fun SongLine(t: RewindSongTotal, ui: SongUi?, subtitle: String, onClick: () -> Unit) {
    SettingsRow(
        t.song.title, subtitle = subtitle, onClick = if (ui != null) onClick else null,
        leading = { CoverImage(ui?.coverUri, t.song.uid, size = 44.dp, radius = 8.dp) },
        trailing = { Text(fmtTime(t.ms)) },
    )
}

@Composable
private fun MonthBars(monthMs: List<Long>) {
    val scheme = MaterialTheme.colorScheme
    val max = monthMs.maxOrNull()?.takeIf { it > 0L } ?: 1L
    val best = monthMs.indexOf(monthMs.max())
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(96.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
            monthMs.forEachIndexed { i, ms ->
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight((ms.toFloat() / max).coerceAtLeast(0.02f))
                            .background(if (i == best && ms > 0L) scheme.primary else scheme.surfaceVariant, RoundedCornerShape(4.dp)),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            REWIND_MONTHS.forEach { Text(it.take(1), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        }
        if (monthMs[best] > 0L) Text("Most music in ${REWIND_MONTHS[best]}: ${fmtSpokenTime(monthMs[best])}", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
    }
}

@org.jetbrains.compose.ui.tooling.preview.Preview
@Composable
private fun RewindBodyPreview() = io.max.paperplay.ui.PreviewFrame {
    val s = io.max.paperplay.core.library.RewindSong("a", "Uprising", "Muse", "The Resistance", "Rock", true, 0L)
    val t = RewindSongTotal(s, 5_400_000, 12)
    Column {
        RewindBody(
            RewindData(
                2026, 360_000_000, 140, 210, 60, 180, 14, 2, List(12) { it * 1_000_000L }, io.max.paperplay.core.library.RewindDay("2026-07-04", 9_000_000),
                listOf(t), listOf(io.max.paperplay.core.library.RewindName("Muse", 5_400_000)),
                listOf(io.max.paperplay.core.library.RewindAlbum("The Resistance", "Muse", 5_400_000)),
                listOf(io.max.paperplay.core.library.RewindGenre("Rock", 5_400_000, 100)), 40, t, listOf(t),
            ),
            emptyMap(), isThisYear = true, onPlay = { _, _ -> },
        )
    }
}
