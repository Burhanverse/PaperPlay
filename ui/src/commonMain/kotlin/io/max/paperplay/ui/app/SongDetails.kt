package io.max.paperplay.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.max.paperplay.ui.components.CoverImage
import io.max.paperplay.ui.components.LocalOpenLog
import io.max.paperplay.ui.components.LocalSongSavedData
import io.max.paperplay.ui.components.LocalSongSource
import io.max.paperplay.ui.logic.formatDuration
import io.max.paperplay.ui.state.SongUi

/** One label and value of a song info page; [onClick] makes the value a link. */
internal class InfoRow(val label: String, val value: String, val onClick: (() -> Unit)? = null)

/** The chat a song's post is in (a tap opens the post) and the bot that owns it, for both song info pages. */
@Composable
internal fun sourceRows(songId: String): List<InfoRow> {
    val sourceOf = LocalSongSource.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val s = remember(songId) { sourceOf?.invoke(songId) } ?: return emptyList()
    return listOf(InfoRow("Channel", s.chat, s.link?.let { l -> { uri.openUri(l) } }), InfoRow("Bot", s.bot))
}

/** Cover, title, artists and album at the top of a song info page; a tap on an artist or the album closes the page and opens it. */
@Composable
internal fun SongInfoHeader(song: SongUi, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val open = LocalOpenDetail.current
    CompositionLocalProvider(LocalOpenDetail provides open?.let { o -> { d: Detail -> onDismiss(); o(d) } }) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverImage(song.coverUri, song.id, size = 72.dp, radius = 12.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(song.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                ArtistLinks(song.artist, MaterialTheme.typography.bodyLarge, scheme.primary)
                if (song.album.isNotBlank()) AlbumLink(song.album, MaterialTheme.typography.bodyMedium, scheme.onSurfaceVariant)
            }
        }
    }
}

/** The rounded page both song info dialogs sit on, scrolling when it is taller than the window. */
@Composable
internal fun SongInfoSurface(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val modernTokens = io.max.paperplay.ui.theme.LocalModernTokens.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Surface(
            Modifier.widthIn(max = 480.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = if (modernTokens.enabled) modernTokens.overlayBg else overlayColor(),
            tonalElevation = if (modernTokens.enabled) 0.dp else 6.dp,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
        }
    }
}

/** The song menu's Song info: what the song is, the file, where its post is and which bot owns it. */
@Composable
internal fun SongMenuInfoDialog(song: SongUi, onDismiss: () -> Unit) {
    val savedDataOf = LocalSongSavedData.current
    val openLog = LocalOpenLog.current
    var saved by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    saved?.let { rows -> SavedDataDialog(song, rows) { saved = null }; return }
    val kbps = if (song.durationSec > 0) song.sizeBytes * 8 / song.durationSec / 1000 else 0L
    val songRows = listOfNotNull(
        song.genre?.ifBlank { null }?.let { InfoRow("Genre", it) },
        song.year?.let { InfoRow("Year", it.toString()) },
        InfoRow("Length", formatDuration(song.durationSec.toLong())),
        InfoRow("Plays", song.plays.toString()),
    )
    val fileRows = listOfNotNull(
        InfoRow("Format", song.qualityLabel ?: if (song.lossless) "Lossless" else "Lossy"),
        if (kbps > 0) InfoRow("Bitrate", "$kbps kbps") else null,
        if (song.sizeBytes > 0) InfoRow("Size", "${song.sizeBytes / 100_000 / 10.0} MB") else null,
    )
    val source = sourceRows(song.id)
    SongInfoSurface(onDismiss) {
        SongInfoHeader(song, onDismiss)
        InfoSection("Song", songRows)
        InfoSection("File", fileRows)
        InfoSection("Source", source)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (savedDataOf != null) TextButton({ saved = savedDataOf(song.id) }) { Text("Saved data") }
            if (openLog != null) TextButton({ onDismiss(); openLog() }) { Text("Log") }
            Spacer(Modifier.weight(1f))
            TextButton(onDismiss) { Text("Close") }
        }
    }
}

/** A titled card of label and value rows. */
@Composable
internal fun InfoSection(title: String, rows: List<InfoRow>) {
    if (rows.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = scheme.primary)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(scheme.onSurface.copy(alpha = 0.05f)).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (r in rows) Row {
                Text(r.label, Modifier.width(104.dp), color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                val click = r.onClick
                Text(
                    r.value, if (click == null) Modifier.weight(1f) else Modifier.weight(1f).clickable(onClick = click),
                    style = MaterialTheme.typography.bodyMedium, color = if (click == null) scheme.onSurface else scheme.primary,
                )
            }
        }
    }
}

/** Song info > Saved data: every saved column of the song and what the app works out from it, to copy into a bug report. */
@Composable
private fun SavedDataDialog(song: SongUi, rows: List<Pair<String, String>>, onDismiss: () -> Unit) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Saved data", maxLines = 1) },
        text = {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    rows.forEach { (k, v) ->
                        Column {
                            Text(k, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(v.ifEmpty { "(empty)" }, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
        dismissButton = {
            TextButton({
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(song.title + "\n" + rows.joinToString("\n") { (k, v) -> "$k: $v" }))
                copied = true
            }) { Text(if (copied) "Copied" else "Copy all") }
        },
    )
}
