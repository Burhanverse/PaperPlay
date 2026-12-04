package io.max.paperplay.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.max.paperplay.core.library.RewindData
import io.max.paperplay.ui.components.AppIcon
import io.max.paperplay.ui.components.CoverImage
import io.max.paperplay.ui.state.SongUi
import io.max.paperplay.ui.theme.LocalAmbientClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The Rewind card on Home, set by the shell only while Rewind is on; null hides it. Both Home layouts, on the phone and the PC, read it. */
val LocalRewindCard = compositionLocalOf<(@Composable (Modifier) -> Unit)?> { null }

/**
 * This year's Rewind as a small paper card: minutes so far and the top song over a moving paper background, opening the full story.
 * The year is read off the main thread; nothing shows until it is there, or at all when nothing was heard this year.
 */
@Composable
internal fun RewindHomeCard(backend: CoreBackend, modifier: Modifier = Modifier) {
    var data by remember { mutableStateOf<Pair<RewindData, Map<String, SongUi>>?>(null) }
    LaunchedEffect(backend) { data = withContext(Dispatchers.Default) { backend.rewindThisYear() } }
    val (r, songs) = data ?: return
    var story by remember { mutableStateOf(false) }
    if (story) RewindStory(r, songs, isThisYear = true, onPlay = { list, i -> backend.play(list, i) }, startMusic = { backend.startRewindMusic(r) }) { story = false }
    val scheme = MaterialTheme.colorScheme
    val accent = scheme.primary
    val top = r.topSongs.firstOrNull()
    val clock = LocalAmbientClock.current
    clock?.subscribe()
    Box(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 720.dp)
            .clip(RoundedCornerShape(24.dp)).clickable { story = true },
    ) {
        Box(Modifier.matchParentSize()) {
            if (clock != null) PaperBackdrop(Paper.Blooms, accent, clock) else Box(Modifier.matchParentSize().background(scheme.surface))
            PaperGrain()
        }
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "PAPERPLAY REWIND ${r.year}  ·  SO FAR",
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace, letterSpacing = 2.sp),
                color = scheme.onSurfaceVariant,
            )
            Text(plural(r.totalMs / 60_000, "minute"), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black, color = accent)
            if (top != null) Row(verticalAlignment = Alignment.CenterVertically) {
                CoverImage(songs[top.song.uid]?.coverUri, top.song.uid, size = 48.dp, radius = 6.dp)
                Column(Modifier.padding(start = 12.dp)) {
                    Text("Top song", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    Text(top.song.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Button({ story = true }, Modifier.padding(top = 6.dp).height(40.dp), colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = scheme.surface)) {
                AppIcon(Icons.Rounded.PlayArrow, null)
                Text("Play your Rewind", Modifier.padding(start = 6.dp))
            }
        }
    }
}
