package io.max.paperplay.ui.app

import io.max.paperplay.ui.theme.hoverCard
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import io.max.paperplay.ui.components.modernSurface
import io.max.paperplay.ui.components.AppIcon
import io.max.paperplay.ui.components.uniqueKeys

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AssistChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import io.max.paperplay.ui.theme.pressScale
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import org.jetbrains.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.max.paperplay.ui.components.CoverImage
import io.max.paperplay.ui.state.CollectionUi
import io.max.paperplay.ui.state.GroupUi
import io.max.paperplay.ui.state.HomeUi
import io.max.paperplay.ui.state.LibraryUi
import io.max.paperplay.ui.state.Load
import io.max.paperplay.ui.state.ShelfKindUi
import io.max.paperplay.ui.state.SongUi
import io.max.paperplay.ui.theme.hsl

private val cardSize = 150.dp
/** Playlist cards are smaller so more of them show at once; the row swipes sideways for the rest. */
private val playlistCardSize = 112.dp

@Composable
fun HomeScreen(
    lib: LibraryUi, home: HomeUi, favorites: List<SongUi>, currentId: String?,
    conn: ConnectionUi, scan: State<ScanUi?>, actions: ListActions, onOpen: (Detail) -> Unit, bottomPadding: Dp, modifier: Modifier = Modifier,
    name: String = "",
    /** False until the lists Home shows have all arrived; the page waits for it so it does not change while it animates in. */
    warm: Boolean = true,
    onProfile: (() -> Unit)? = null,
    onLibraryTab: ((Int) -> Unit)? = null,
    onRefreshMixes: (() -> Unit)? = null,
) {
    if (io.max.paperplay.ui.theme.LocalModernTokens.current.enabled && io.max.paperplay.ui.isPhone) {
        ModernHomeScreen(
            lib = lib,
            home = home,
            favorites = favorites,
            currentId = currentId,
            actions = actions,
            onOpen = onOpen,
            onProfile = onProfile,
            onLibraryTab = onLibraryTab,
            bottomPadding = bottomPadding,
            modifier = modifier,
            name = name,
            warm = warm,
            onRefreshMixes = onRefreshMixes,
        )
        return
    }
    val songs = (lib.songs as? Load.Ready)?.value.orEmpty()
    val readTelegram = LocalTelegramLists.current
    val telegram = readTelegram()
    // Quick tiles: favorites, every playlist, then generated collections (with "On repeat" first) sized so every column is full.
    val tileRows = remember(favorites, lib.playlists, home.tiles, actions) {
        val pinned = buildList<Pair<GroupUi, () -> Unit>> {
            if (favorites.isNotEmpty()) add(GroupUi("fav", "Favorites", coverUris = favorites.map { it.coverUri }.shuffled()) to { actions.play(favorites, 0) })
            lib.playlists.forEach { g -> add(g.copy(coverUris = g.coverUris.shuffled()) to { onOpen(Detail.Playlist(g.id, g.name)) }) }
        }
        val addCount = io.max.paperplay.core.recs.HomeTileGrid.selectTilesForEvenGrid(pinned.size, home.tiles.size, targetTotal = 6)
        val generated = home.tiles.take(addCount).map { c ->
            val tileCovers = c.coverUris.ifEmpty { listOf(c.coverUri) }
            val sub = if (c.id == io.max.paperplay.core.recs.HomeShelves.ON_REPEAT_ID) c.subtitle else ""
            GroupUi(c.id, c.name, subtitle = sub, coverUris = tileCovers) to { onOpen(Detail.Songs(c.name, c.songs)) }
        }
        val all = pinned + generated
        val colSize = io.max.paperplay.core.recs.HomeTileGrid.defaultColumnHeight(all.size)
        all.chunked(colSize)
    }
    // Recently played and Recently added stay as rows of songs. Every other shelf becomes one card on a single "More for you" row.
    val recentPlayed = remember(home.shelves) { home.shelves.firstOrNull { it.title == "Recently played" } }
    val recentAdded = remember(home.shelves) { home.shelves.firstOrNull { it.title == "Recently added" } }
    val moreCards = remember(home.shelves) {
        home.shelves.filter { it.title != "Recently played" && it.title != "Recently added" }.mapNotNull { sh ->
            val all = (if (sh.kind == ShelfKindUi.Songs) sh.songs else sh.groups.flatMap { it.songs }).distinctBy { it.id }
            if (all.isEmpty()) null else {
                val withArt = all.filter { it.coverUri != null }
                // A cover from inside the list, the same one all day.
                val art = withArt.getOrNull(if (withArt.isEmpty()) 0 else (sh.title.hashCode() and 0x7fffffff) % withArt.size)?.coverUri
                Triple(sh.title, art, all)
            }
        }
    }
    // No placeholders: the greeting is there at once and the tiles and cards fly in as soon as the page is on hand (last launch's, or the real
    // one), whether or not the library has finished loading. A plan that never comes (nothing to plan) is given up after four seconds.
    var waited by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay(4_000); waited = true }
    val hasPlan = home.tiles.isNotEmpty() || home.shelves.isNotEmpty()
    val ready = (hasPlan && warm) || waited
    // The fly-in plays for what is drawn in the first moments only; anything scrolled into view later just appears.
    androidx.compose.runtime.LaunchedEffect(ready) { if (ready) { kotlinx.coroutines.delay(2_200); introDone = true } }
    val message = remember { homeMessages.random() }
    val rewindCard = LocalRewindCard.current
    BoxWithConstraints(modifier) {
    // A wide window (desktop) gets a denser top: tiles at a fixed width beside a compact recently played row.
    val wide = maxWidth >= 900.dp
    // A phone on its side: greeting beside the Rewind card, three columns of tiles.
    val land = io.max.paperplay.ui.isPhone && maxWidth > maxHeight
    val homeListState = androidx.compose.foundation.lazy.rememberLazyListState()
    DesktopScrollHost(homeListState, Modifier.fillMaxSize()) { scrollMod ->
    LazyColumn(scrollMod, state = homeListState, contentPadding = PaddingValues(bottom = bottomPadding)) {
        if (land && ready && rewindCard != null) item(key = "rewind") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(0.8f)) { HomeHeader(name, message) }
                Box(Modifier.weight(1.2f)) { rewindCard(Modifier.staggerIn(0)) }
            }
        } else {
        item { HomeHeader(name, message) }
        if (ready && rewindCard != null) item(key = "rewind") { rewindCard(Modifier.staggerIn(0)) }
        }
        if (ready && wide && (recentPlayed != null || tileRows.isNotEmpty())) item(key = "hero") {
            Row(Modifier.fillMaxWidth().padding(top = 0.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // Two columns of three tiles, each a set width, so they stay compact however wide the window is.
                if (tileRows.isNotEmpty()) Row(Modifier.padding(start = 16.dp, top = 44.dp).staggerIn(1), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tileRows.take(2).forEachIndexed { ci, column ->
                        Column(Modifier.width(244.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            column.forEachIndexed { ri, (g, click) -> QuickTile(g, click, ci * 3 + ri) }
                        }
                    }
                }
                if (recentPlayed != null) Column(Modifier.weight(1f).staggerIn(0)) {
                    SongShelf(recentPlayed.title, recentPlayed.songs, currentId, actions, order = 0, size = 120.dp)
                }
            }
        } else {
        if (ready && recentPlayed != null) item(key = "recent_played") { Box(Modifier.staggerIn(0)) { SongShelf(recentPlayed.title, recentPlayed.songs, currentId, actions, order = 0) } }
        if (ready && tileRows.isNotEmpty()) item {
            // Each column holds three tiles; two columns fill the screen and the rest wait a swipe away.
            LazyRow(Modifier.padding(top = 12.dp).staggerIn(1), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tileRows) { column ->
                    val columnIndex = tileRows.indexOf(column)
                    Column(Modifier.fillParentMaxWidth(if (land) (if (tileRows.size > 3) 0.31f else 0.325f) else if (tileRows.size > 2) 0.46f else 0.485f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        column.forEachIndexed { rowIndex, (g, click) -> QuickTile(g, click, columnIndex * 3 + rowIndex) }
                    }
                }
            }
        }
        }
        if (ready && home.mixes.isNotEmpty()) item {
            Column(Modifier.staggerIn(2)) {
                Row(
                    Modifier.fillMaxWidth().padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) { Section("Your daily mixes") }
                    if (onRefreshMixes != null) {
                        androidx.compose.material3.IconButton(onClick = onRefreshMixes) {
                            AppIcon(Icons.Rounded.Refresh, "Refresh daily mixes", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(home.mixes.size, key = { home.mixes[it].id }) { i -> val m = home.mixes[i]; MixCard(m, Modifier.snapIn(i, 200)) { onOpen(Detail.Mix(m.name, m.id, m.songs, m.subtitle, m.slotLabel)) } }
                }
            }
        } else if (ready && songs.isNotEmpty()) item {
            Text("Daily mixes appear as Paper Play learns your music.", Modifier.padding(16.dp, 20.dp, 16.dp, 0.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ready && lib.playlists.isNotEmpty()) item {
            Column(Modifier.staggerIn(3)) {
                Section("Your playlists")
                LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(lib.playlists, key = { it.id }) { g ->
                        Column(Modifier.width(playlistCardSize + 16.dp).clip(RoundedCornerShape(cornerRadius(10.dp, CornerArea.Covers) + 8.dp)).clickable { onOpen(Detail.Playlist(g.id, g.name)) }.padding(8.dp)) {
                            CoverGrid(g.coverUris, g.id, playlistCardSize, 10.dp)
                            Text(g.name, Modifier.padding(top = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
        }
        // The main chat's topics and starred channels, apart from the playlists you made; swipe sideways for the rest.
        if (ready && telegram.isNotEmpty()) item {
            Column(Modifier.staggerIn(4)) {
                Section("From Telegram")
                LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(telegram, key = { it.key }) { t ->
                        Column(Modifier.width(cardSize + 16.dp).clip(RoundedCornerShape(cornerRadius(10.dp, CornerArea.Covers) + 8.dp)).clickable { onOpen(Detail.Songs(t.name, t.songs)) }.padding(8.dp)) {
                            CoverGrid(t.songs.mapNotNull { it.coverUri }.distinct().take(4), t.key, cardSize, 10.dp)
                            Text(t.name, Modifier.padding(top = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text("${t.songs.size} songs", maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (ready && recentAdded != null) item(key = "recent_added") { Box(Modifier.staggerIn(5)) { SongShelf(recentAdded.title, recentAdded.songs, currentId, actions, order = 5) } }
        if (ready && moreCards.isNotEmpty()) item(key = "more_for_you") {
            Column(Modifier.staggerIn(6)) {
                Section("More for you")
                LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                    items(moreCards.distinctBy { it.first }, key = { it.first }) { (title, art, list) ->
                        MediaCard(art, "more:$title", title, "${list.size} songs") { onOpen(Detail.Songs(title, list)) }
                    }
                }
            }
        }
    }
    }
    }
}

/** A quick tile: the cover mosaic and a name (plus optional count subtitle), flying in with the start-up animation. */
@Composable
private fun QuickTile(g: GroupUi, click: () -> Unit, order: Int) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).snapIn(order, 0).partSurface(LookGroup.Cards, MaterialTheme.colorScheme.surfaceContainerHigh, appShape(12.dp))
            .hoverCard(grow = 1.02f, shape = appShape(12.dp))
            .semantics(mergeDescendants = true) {
                if (g.subtitle.isNotBlank()) contentDescription = "${g.name}, ${g.subtitle}"
            }
            .clickable(onClick = click),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverGrid(g.coverUris, g.id, 56.dp, 0.dp)
        if (g.subtitle.isNotBlank()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Text(g.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(g.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Text(g.name, Modifier.padding(horizontal = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
        }
    }
}

/** A section slides up a little and fades in, one after another by [order], the first time it is shown; scrolling back does not replay it. */
@Composable
private fun Modifier.staggerIn(order: Int): Modifier {
    val reduce = io.max.paperplay.ui.theme.LocalReduceMotion.current || LocalUiPrefs.current?.homeAnimation == false
    var shown by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(reduce) }
    val p = remember { androidx.compose.animation.core.Animatable(if (shown) 1f else 0f) }
    val spec = io.max.paperplay.ui.theme.motionEffectTween<Float>(
        durationMs = io.max.paperplay.ui.theme.Motion.Spatial.StaggerEnterMs,
        easing = io.max.paperplay.ui.theme.Motion.Emphasized,
    )
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (shown) return@LaunchedEffect
        kotlinx.coroutines.delay(order * io.max.paperplay.ui.theme.Motion.Spatial.StaggerStepMs)
        p.animateTo(1f, spec)
        shown = true
    }
    return graphicsLayer { alpha = p.value; translationY = (1f - p.value) * 24.dp.toPx() }
}

/** Set when the first moments of the page are over; see [snapIn]. */
private var introDone = false

/**
 * The start-up animation: a tile or card flies in from the left, the right or the bottom (by its [index]) and snaps into
 * place cleanly (critically damped, zero overshoot), one after another from [startMs]. Plays only during the initial appear.
 */
@Composable
private fun Modifier.snapIn(index: Int, startMs: Int): Modifier {
    val reduce = io.max.paperplay.ui.theme.LocalReduceMotion.current || LocalUiPrefs.current?.homeAnimation == false
    val play = remember { !introDone && !reduce }
    if (!play) return this
    val p = remember { androidx.compose.animation.core.Animatable(0f) }
    val spec = io.max.paperplay.ui.theme.motionSpatialSpring<Float>(io.max.paperplay.ui.theme.Motion.Spatial.EnterStiffness)
    androidx.compose.runtime.LaunchedEffect(Unit) {
        // The first frames that draw this content are the slow ones (covers go to the graphics memory); the items wait, unseen, until
        // those have passed, so the movement does not start on a long frame and jump.
        repeat(3) { androidx.compose.runtime.withFrameNanos { } }
        kotlinx.coroutines.delay(startMs + index * io.max.paperplay.ui.theme.Motion.Spatial.StaggerStepMs)
        p.animateTo(1f, spec)
    }
    val from = index % 3
    return graphicsLayer {
        val away = 1f - p.value
        when (from) {
            0 -> translationX = -size.width * 1.3f * away
            1 -> translationX = size.width * 1.3f * away
            else -> translationY = size.height * 2.2f * away
        }
        // No tilt: a rotated layer made every cover in it be uploaded to the graphics memory again on every frame (measured: about a
        // thousand uploads in half a second, against about a hundred without it), which is what made the animation stutter.
        alpha = (p.value * 4f).coerceIn(0f, 1f)
        // Fade each piece as it is drawn instead of drawing the whole card into a separate buffer first: that buffer made every cover in it
        // be uploaded to the graphics memory again on every frame of the animation (about a thousand uploads in half a second).
        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
    }
}

private val homeMessages = listOf(
    "Ready when you are.", "What are we playing today?", "Your music, your way.", "Good tunes are waiting.",
    "Press play on something great.", "Let the music pick the mood.", "Find your next favorite song.", "Turn it up.",
)

/** Greeting with the user's name and one message that stays fixed while the screen is open. */
@Composable
private fun HomeHeader(name: String, message: String) {
    val h = io.max.paperplay.ui.currentHour()
    val greeting = if (h < 12) "Good morning" else if (h < 18) "Good afternoon" else "Good evening"
    val who = name.trim()
    Column(Modifier.barSurface().padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 16.dp)) {
        Text(if (who.isEmpty()) greeting else "$greeting, $who", style = MaterialTheme.typography.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(message, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun statusToastText(
    conn: ConnectionUi,
    scan: ScanUi?,
    songCount: Int,
    playbackError: String? = null,
    offline: Boolean = false,
): String? = when {
    playbackError != null -> playbackError
    offline && songCount == 0 -> "Offline: nothing on this device yet. Add a music folder in Settings, or turn offline mode off"
    offline -> "Offline: only songs on this device"
    !conn.hasCredentials && songCount == 0 -> "No songs yet. Add a music folder in Settings, Library, More tools"
    conn.error != null -> conn.error
    !conn.ready && conn.state.isNotEmpty() -> "Connecting to Telegram…"
    scan != null -> scan.text
    songCount == 0 && conn.ready -> "No songs yet. Add the chat that holds your music in Settings."
    else -> null
}

/** Connection and scan status as a slim pill over the bottom of the page: swipe it sideways to dismiss; it takes the page colour. */
@Composable
fun StatusToast(
    conn: ConnectionUi,
    scanState: State<ScanUi?>,
    songCount: Int,
    tint: Color,
    modifier: Modifier = Modifier,
    playbackError: String? = null,
    offline: Boolean = false,
) {
    val scan = scanState.value
    val text = statusToastText(conn, scan, songCount, playbackError, offline)
    val isError = playbackError != null || conn.error != null
    var dismissed by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableStateOf(0f) }
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    // Scan progress changes every second, so a swipe dismisses the whole run, not just the line that was showing.
    val key = if (text != null && text == scan?.text) "scan" else text
    if (text == null) { dismissed = null; offset = 0f }
    // A dismissal belongs to one scan run: when the scan ends, the next one shows again.
    if (scan == null && dismissed == "scan") dismissed = null
    androidx.compose.runtime.LaunchedEffect(key) { if (key != dismissed) offset = 0f }
    // A message that stays (not scan progress, which keeps changing) goes away after 20 seconds.
    androidx.compose.runtime.LaunchedEffect(if (scan != null && conn.error == null) null else text) {
        if (text != null && scan == null) { kotlinx.coroutines.delay(20_000); dismissed = text }
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = text != null && key != dismissed,
        modifier = modifier,
        enter = androidx.compose.animation.slideInVertically { it / 2 } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.slideOutVertically { it / 2 } + androidx.compose.animation.fadeOut(),
    ) {
        val tokens = io.max.paperplay.ui.theme.LocalModernTokens.current
        val scheme = MaterialTheme.colorScheme
        val bg = androidx.compose.ui.graphics.lerp(tint, scheme.onSurface, 0.16f)
        val fg = if (tokens.enabled) tokens.onGlass else if (bg.luminance() < 0.5f) Color.White else Color.Black
        val toastMod = if (tokens.enabled) {
            Modifier.modernSurface(io.max.paperplay.ui.components.ModernSurfaceTier.Overlay, RoundedCornerShape(16.dp), LookGroup.Overlays)
        } else {
            Modifier.toastSurface(bg, fg)
        }
        Column(
            Modifier.padding(horizontal = 16.dp).widthIn(max = 440.dp).fillMaxWidth()
                .offset { androidx.compose.ui.unit.IntOffset(offset.toInt(), 0) }
                .graphicsLayer { alpha = (1f - kotlin.math.abs(offset) / 600f).coerceIn(0f, 1f) }
                .then(toastMod)
                .pointerInput(key) {
                    detectHorizontalDragGestures(
                        // On dismiss the offset stays so the toast keeps sliding out; it resets when the toast comes back.
                        onDragEnd = { if (kotlin.math.abs(offset) > 80f) dismissed = key else offset = 0f },
                        onDragCancel = { offset = 0f },
                    ) { _, dx -> offset += dx }
                }
                .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(
                    if (isError) androidx.compose.material.icons.Icons.Rounded.ErrorOutline else androidx.compose.material.icons.Icons.Rounded.Sync,
                    null, Modifier.size(20.dp), tint = fg.copy(alpha = 0.8f),
                )
                Text(
                    text ?: last,
                    Modifier.padding(start = 12.dp),
                    color = fg,
                    maxLines = if (playbackError != null) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (scan != null && !isError) {
                val f = scan.fraction
                val m = Modifier.fillMaxWidth().padding(top = 8.dp).height(3.dp).clip(RoundedCornerShape(2.dp))
                if (f != null) LinearProgressIndicator({ f.toFloat() }, m, color = fg, trackColor = fg.copy(alpha = 0.22f), gapSize = 0.dp, drawStopIndicator = {})
                else LinearProgressIndicator(m, color = fg, trackColor = fg.copy(alpha = 0.22f), gapSize = 0.dp)
            }
        }
    }
}

@Composable
fun SongShelf(title: String, songs: List<SongUi>, currentId: String?, actions: ListActions, order: Int = 99, size: Dp = cardSize) {
    val keys = remember(songs) { songs.map { it.id }.uniqueKeys() }
    Column {
        Section(title)
        LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
            items(songs.size, key = { keys[it] }) { i ->
                val s = songs[i]
                MediaCard(s.coverUri, s.id, s.title, s.artist, titleColor = if (s.id == currentId) MaterialTheme.colorScheme.primary else null, modifier = if (order < 99) Modifier.snapIn(i, 40 + order * 60) else Modifier, size = size) { actions.play(songs, i) }
            }
        }
    }
}

/** A cover with a title and subtitle under it; round for artists. */
@Composable
fun MediaCard(coverUri: String?, key: String, title: String, subtitle: String?, circle: Boolean = false, titleColor: Color? = null, modifier: Modifier = Modifier, size: Dp = cardSize, onClick: () -> Unit) {
    val align = if (circle) Alignment.CenterHorizontally else Alignment.Start
    // The press area follows the cover's corners 8 dp out: round over a round picture, the title below keeps 18 dp.
    val around = if (circle) size / 2 + 8.dp else cornerRadius(10.dp, CornerArea.Covers) + 8.dp
    val pressShape = RoundedCornerShape(topStart = around, topEnd = around, bottomStart = if (circle) 18.dp else around, bottomEnd = if (circle) 18.dp else around)
    Column(modifier.width(size + 16.dp).hoverCard(spotlight = false, grow = 1.04f).clip(pressShape).clickable(onClick = onClick).padding(8.dp), horizontalAlignment = align) {
        CoverImage(coverUri, key, size = size, radius = if (circle) size / 2 else 10.dp)
        Text(
            title, Modifier.padding(top = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
            color = titleColor ?: MaterialTheme.colorScheme.onSurface, textAlign = if (circle) TextAlign.Center else TextAlign.Start,
        )
        if (!subtitle.isNullOrEmpty()) Text(
            subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = if (circle) TextAlign.Center else TextAlign.Start,
        )
    }
}

private val moodColors = mapOf(
    "happy" to Color(0xFFB8860B), "sad" to Color(0xFF34568B), "drive" to Color(0xFFB5482A), "rain" to Color(0xFF3F6B7D),
    "chill" to Color(0xFF2F7D6B), "focus" to Color(0xFF4F5B93), "party" to Color(0xFFA8326E), "night" to Color(0xFF3B2F6B),
    "love" to Color(0xFFB03A5B), "workout" to Color(0xFFA33A2A),
)

private val moodIcons = mapOf(
    "happy" to Icons.Rounded.WbSunny, "sad" to Icons.Rounded.WaterDrop, "drive" to Icons.Rounded.DirectionsCar, "rain" to Icons.Rounded.Umbrella,
    "chill" to Icons.Rounded.Spa, "focus" to Icons.Rounded.CenterFocusStrong, "party" to Icons.Rounded.Celebration, "night" to Icons.Rounded.NightsStay,
    "love" to Icons.Rounded.Favorite, "workout" to Icons.Rounded.FitnessCenter,
)

/** A daily mix: its covers washed in the mood's colour, with its name. */
@Composable
private fun MixCard(mix: CollectionUi, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val color = moodColors[mix.id] ?: MaterialTheme.colorScheme.primary
    val spoken = listOf(mix.name, mix.slotLabel, mix.subtitle).filter { it.isNotBlank() }.joinToString(", ")
    Column(
        modifier
            .width(cardSize + 16.dp)
            .clip(RoundedCornerShape(18.dp))
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        Box(Modifier.size(cardSize).clip(RoundedCornerShape(10.dp))) {
            CoverGrid(mix.coverUris, mix.id, cardSize, 0.dp)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), color.copy(alpha = 0.95f)))))
            Column(Modifier.fillMaxSize().padding(10.dp)) {
                moodIcons[mix.id]?.let { AppIcon(it, null, Modifier.size(22.dp), tint = Color.White) }
                Spacer(Modifier.weight(1f))
                Text(mix.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, color = Color.White)
            }
        }
        Text(mix.subtitle, Modifier.padding(top = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Browse by genre: a tile per genre, largest first, with a cover tilted into the corner. */
@Composable
fun GenreGrid(songs: List<SongUi>, bottomPadding: Dp, onOpen: (Detail) -> Unit, modifier: Modifier = Modifier) {
    // Grouped by kind of music, so "Hip-Hop/Rap", "Rap" and "Rap/Hip Hop" are one tile and names in other languages join their English one.
    // Songs the lyrics lookup found to have no singing join Instrumental too.
    val genres = androidx.compose.runtime.remember(songs) {
        songs.flatMap { s -> genresOf(s).map { it to s } }.groupBy({ it.first }, { it.second }).entries.map { it.key to it.value }.sortedByDescending { it.second.size }
    }
    val noGenre = androidx.compose.runtime.remember(songs) { songs.filter { io.max.paperplay.core.metadata.genreFamily(it.genre) == null && !it.instrumental } }
    // Decades from the release year, most played first inside each; only decades with a few songs.
    val decades = androidx.compose.runtime.remember(songs) {
        songs.filter { decadeOf(it) != null }.groupBy { it.year!! / 10 * 10 }
            .filterValues { it.size >= 3 }.toSortedMap().map { (d, list) -> decadeName(d) to list.sortedByDescending { it.plays } }
    }
    // Languages from the letters of the title (Tamil, Korean, Japanese...) and from genres that are a language (Tamil, K-Pop, Bollywood...).
    val languages = androidx.compose.runtime.remember(songs) {
        songs.flatMap { s -> languagesOf(s).map { it to s } }
            .groupBy({ it.first }, { it.second }).filterValues { it.size >= 3 }.entries.sortedByDescending { it.value.size }.map { it.key to it.value }
    }
    if (genres.isEmpty() && noGenre.isEmpty() && decades.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Genres appear here as song info is found.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    // The songs you have from Deezer's "<decade> hits" lists, fetched once per run (Deezer may need a VPN in some countries).
    var hits by remember(decades) { mutableStateOf(decades.mapNotNull { (d, _) -> keptHits[d]?.takeIf { it.size >= 3 }?.let { "$d hits" to it } }) }
    androidx.compose.runtime.LaunchedEffect(decades.map { it.first }) {
        for ((d, _) in decades) if (d !in keptHits) keptHits[d] = decadeHits(d, songs)
        hits = decades.mapNotNull { (d, _) -> keptHits[d]?.takeIf { it.size >= 3 }?.let { "$d hits" to it } }
    }
    var allGenres by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val bold = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    // The person's edits: hidden groups, new names, songs taken out (GroupEdits). Read again whenever one changes.
    val prefs = LocalUiPrefs.current
    val editVersion = GroupEdits.version.intValue
    val hiddenGroups = remember(editVersion) { GroupEdits.hidden(prefs) }
    fun edited(kind: String, items: List<Pair<String, List<SongUi>>>): List<Triple<String, String, List<SongUi>>> =
        items.map { (n, l) -> "$kind:$n" to l }.filter { it.first !in hiddenGroups }
            .map { (k, l) -> Triple(k, GroupEdits.name(prefs, k), GroupEdits.songsOf(prefs, k, l)) }.filter { it.third.isNotEmpty() }
    val shownDecades = remember(decades, editVersion) { edited("decade", decades) }
    val shownLanguages = remember(languages, editVersion) { edited("language", languages) }
    val shownGenres = remember(genres, editVersion) { edited("genre", genres) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var hiddenOpen by remember { mutableStateOf(false) }
    @Composable
    fun tile(group: Triple<String, String, List<SongUi>>) = Box {
        val (key, name, list) = group
        GenreTile(name, list, onLongClick = { menuFor = key }) { onOpen(Detail.Songs(name, list, key)) }
        androidx.compose.material3.DropdownMenu(expanded = menuFor == key, onDismissRequest = { menuFor = null }) {
            androidx.compose.material3.DropdownMenuItem(text = { Text("Rename") }, onClick = { menuFor = null; renaming = key })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Hide this group") }, onClick = { menuFor = null; prefs?.let { GroupEdits.setHidden(it, key, true) } })
        }
    }
    renaming?.let { key ->
        var text by remember(key) { mutableStateOf(GroupEdits.name(prefs, key)) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename group") },
            text = { androidx.compose.material3.OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { androidx.compose.material3.TextButton({ prefs?.let { GroupEdits.rename(it, key, text) }; renaming = null }) { Text("Save") } },
            dismissButton = { androidx.compose.material3.TextButton({ renaming = null }) { Text("Cancel") } },
        )
    }
    if (hiddenOpen) androidx.compose.material3.AlertDialog(
        onDismissRequest = { hiddenOpen = false },
        title = { Text("Hidden groups") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                for (key in hiddenGroups.sorted()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(GroupEdits.name(prefs, key), Modifier.weight(1f))
                    androidx.compose.material3.TextButton({ prefs?.let { GroupEdits.setHidden(it, key, false) } }) { Text("Show") }
                }
                if (hiddenGroups.isEmpty()) Text("None")
            }
        },
        confirmButton = { androidx.compose.material3.TextButton({ hiddenOpen = false }) { Text("Close") } },
    )
    BoxWithConstraints(modifier) {
        val cols = (maxWidth / 180.dp).toInt().coerceIn(2, 6)
        val full: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> androidx.compose.foundation.lazy.grid.GridItemSpan = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }
        @Composable
        fun header(text: String) = Text(text, Modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp), style = bold)
        // A sideways row of smaller tiles, for decades and languages.
        @Composable
        fun row(items: List<Triple<String, String, List<SongUi>>>) = LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items, key = { it.first }) { g ->
                Box(Modifier.width(156.dp)) { tile(g) }
            }
        }
        LazyVerticalGrid(
            GridCells.Fixed(cols), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, bottomPadding + 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (shownDecades.isNotEmpty()) {
                item(key = "h-decades", span = full) { header("Decades") }
                item(key = "decades", span = full) { row(shownDecades) }
            }
            if (hits.isNotEmpty()) {
                item(key = "h-hits", span = full) { header("Hits of the decades") }
                item(key = "hits", span = full) { row(edited("hits", hits)) }
            }
            if (shownLanguages.isNotEmpty()) {
                item(key = "h-languages", span = full) { header("Languages") }
                item(key = "languages", span = full) { row(shownLanguages) }
            }
            item(key = "browse", span = full) { header("Genres") }
            // The six biggest at first; the rest one tap away, so the page stays short.
            val shown = if (allGenres) shownGenres else shownGenres.take(6)
            items(shown, key = { it.first }) { g -> tile(g) }
            if (allGenres && noGenre.isNotEmpty()) item(key = "no-genre") { GenreTile("No genre yet", noGenre) { onOpen(Detail.Songs("No genre yet", noGenre)) } }
            if (shownGenres.size > 6) item(key = "all-genres", span = full) {
                androidx.compose.material3.TextButton({ allGenres = !allGenres }) {
                    Text(if (allGenres) "Fewer genres" else "All genres (${shownGenres.size + if (noGenre.isNotEmpty()) 1 else 0})")
                }
            }
            // Long-press a group to rename or hide it; hidden ones come back from here.
            if (hiddenGroups.isNotEmpty()) item(key = "hidden-groups", span = full) {
                androidx.compose.material3.TextButton({ hiddenOpen = true }) { Text("Hidden groups (${hiddenGroups.size})") }
            }
        }
    }
}

/** "80s" for 1980, "2000s" from 2000 on. */
/**
 * The Search page groups a song is in, by kind. One rule for the page and for an open group, so a song whose genre is edited
 * leaves the open group at once.
 */
internal fun genresOf(s: SongUi): List<String> {
    val family = io.max.paperplay.core.metadata.genreFamily(s.genre)
    // Songs the lyrics lookup found to have no singing join Instrumental too.
    return listOfNotNull(family) + if (s.instrumental && family != "Instrumental") listOf("Instrumental") else emptyList()
}

internal fun languagesOf(s: SongUi): List<String> =
    (s.languages + listOfNotNull(languageOfGenre(io.max.paperplay.core.metadata.genreFamily(s.genre)))).distinct()

internal fun decadeOf(s: SongUi): String? = s.year?.takeIf { it in 1900..2100 }?.let { decadeName(it / 10 * 10) }

/** The current songs of a group ([GroupEdits] key) out of [all], or null for a group that cannot be worked out again (hits). */
internal fun membersOf(group: String, all: List<SongUi>): List<SongUi>? {
    val name = group.substringAfter(':')
    val inGroup: (SongUi) -> Boolean = when (group.substringBefore(':')) {
        "genre" -> { s -> name in genresOf(s) }
        "language" -> { s -> name in languagesOf(s) }
        "decade" -> { s -> decadeOf(s) == name }
        else -> return null
    }
    return all.filter(inGroup)
}

private fun decadeName(start: Int): String = if (start >= 2000) "${start}s" else "${start % 100}s".padStart(3, '0')

/** A library song's language, by the same rules as the Search page's Language groups; null when none is known. */
internal fun languageOfSong(s: io.max.paperplay.core.library.Song): String? =
    io.max.paperplay.core.metadata.songLanguage(s)
        ?: io.max.paperplay.core.metadata.languagesOfText(s.title, s.artist, s.album).firstOrNull()
        ?: languageOfGenre(io.max.paperplay.core.metadata.genreFamily(s.genre))

/** The language a genre stands for, where it is one. */
private fun languageOfGenre(family: String?): String? = when (family) {
    "Tamil", "Telugu", "Malayalam", "Punjabi", "Kannada" -> family
    "Bollywood" -> "Hindi"
    "K-Pop" -> "Korean"
    "J-Pop" -> "Japanese"
    "Mandopop" -> "Chinese"
    "Latin" -> "Spanish"
    else -> null
}
private val previewHomeSongs = listOf(
    SongUi("1", "Supermassive Black Hole", "Muse", "Black Holes and Revelations", genre = "Rock", durationSec = 209),
    SongUi("2", "Starlight", "Muse", "Black Holes and Revelations", genre = "Rock", durationSec = 240),
)

private val previewActions = ListActions(play = { _, _ -> }, shuffle = {}, setFavorite = { _, _ -> }, addToPlaylist = {}, notice = {})

@Preview
@Composable
private fun MediaCardPreview() {
    MediaCard(coverUri = null, key = "preview_art", title = "Muse", subtitle = "Artist", circle = true, onClick = {})
}

@Preview
@Composable
private fun SongShelfPreview() {
    SongShelf(title = "Recently Added", songs = previewHomeSongs, currentId = "1", actions = previewActions)
}

/**
 * One genre in the style of the Home mix cards: its own covers fill the tile, darkened toward the bottom with a hint of the first cover's colour,
 * and the name and song count sit in the lower corner. It takes its colour from the music instead of a made-up colour per genre, so it
 * sits with the rest of the app.
 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun GenreTile(genre: String, list: List<SongUi>, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val covers = remember(list) { list.mapNotNull { it.coverUri }.distinct().take(4) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val tint = coverScheme(covers.firstOrNull(), dark = true)?.primary ?: MaterialTheme.colorScheme.primary
    val shape = appShape(24.dp, CornerArea.Cards)
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(
        Modifier.aspectRatio(1.25f)
            .pressScale(press, io.max.paperplay.ui.theme.Motion.Micro.CardPressScale)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .combinedClickable(interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current, onLongClick = onLongClick, onClick = onClick),
    ) {
        CoverGrid(covers, "genre:$genre", 180.dp, 0.dp, Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0.0f to tint.copy(alpha = 0.22f),
                    0.45f to Color.Black.copy(alpha = if (dark) 0.35f else 0.25f),
                    1.0f to Color.Black.copy(alpha = 0.86f),
                ),
            ),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
            Text(
                genre, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
            )
            Text("${list.size} ${if (list.size == 1) "song" else "songs"}", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.78f))
        }
    }
}

@Preview
@Composable
private fun GenreGridPreview() {
    GenreGrid(songs = previewHomeSongs, bottomPadding = 0.dp, onOpen = {})
}

@Preview
@Composable
private fun HomeScreenPreview() {
    HomeScreen(
        lib = LibraryUi(songs = Load.Ready(previewHomeSongs)),
        home = HomeUi(),
        favorites = previewHomeSongs,
        currentId = null, scan = remember { mutableStateOf(null) },
        conn = ConnectionUi(ready = true),
        actions = previewActions,
        onOpen = {},
        bottomPadding = 0.dp,
    )
}


@Preview(name = "Header", showBackground = true)
@Composable
private fun HomeHeaderPreview() = io.max.paperplay.ui.PreviewFrame { HomeHeader("Max", "Turn it up.") }

@Preview(name = "Status toast", showBackground = true)
@Composable
private fun StatusToastPreview() = io.max.paperplay.ui.PreviewFrame {
    StatusToast(
        conn = ConnectionUi(ready = true), scanState = remember { mutableStateOf<ScanUi?>(ScanUi("Reading channel 3 of 5", 0.4)) },
        songCount = 120, tint = MaterialTheme.colorScheme.primary,
    )
}

@Preview(name = "Mix card", showBackground = true)
@Composable
private fun MixCardPreview() = io.max.paperplay.ui.PreviewFrame {
    MixCard(CollectionUi(id = "mix1", name = "Daily Mix 1", subtitle = "Muse, Queen and more"), onClick = {})
}

/** Decade hits fetched this run, by decade name ("80s"); an empty list when Deezer gave nothing. */
private val keptHits = HashMap<String, List<SongUi>>()

/**
 * Your songs that are on Deezer's most popular "<decade> hits" playlist, in the playlist's order. Matched on the cleaned title and an artist
 * in common. Empty when Deezer cannot be reached (blocked in some countries) or nothing matches.
 */
private suspend fun decadeHits(decade: String, songs: List<SongUi>): List<SongUi> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching {
        val http = io.max.paperplay.core.integrations.defaultHttpFetcher()
        suspend fun json(url: String): kotlinx.serialization.json.JsonObject? {
            val r = http.send(io.max.paperplay.core.integrations.HttpRequest(url))
            return if (r.status != 200) null else kotlinx.serialization.json.Json.parseToJsonElement(r.text) as? kotlinx.serialization.json.JsonObject
        }
        fun kotlinx.serialization.json.JsonObject.list(key: String) =
            (this[key] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it as? kotlinx.serialization.json.JsonObject }.orEmpty()
        fun kotlinx.serialization.json.JsonObject.text(key: String) = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val digits = decade.filter(Char::isDigit)
        val playlist = json("https://api.deezer.com/search/playlist?q=${digits}s%20hits")?.list("data")
            ?.firstOrNull { it.text("title").contains(digits) } ?: return@runCatching emptyList()
        val tracks = json("https://api.deezer.com/playlist/${playlist.text("id")}/tracks?limit=300")?.list("data").orEmpty()
        val byKey = songs.groupBy { io.max.paperplay.core.integrations.looseTitleKey(it.title, it.artist) }
        tracks.mapNotNull { t ->
            val artist = ((t["artist"] as? kotlinx.serialization.json.JsonObject)?.text("name")).orEmpty().lowercase()
            byKey[io.max.paperplay.core.integrations.looseTitleKey(t.text("title"), artist)]
                ?.firstOrNull { s -> artist.isNotEmpty() && (s.artist.lowercase().contains(artist) || artist.contains(s.artist.lowercase().substringBefore(',').trim())) }
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())
}
