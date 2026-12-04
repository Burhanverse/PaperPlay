package io.max.paperplay.ui.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.rounded.Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.max.paperplay.core.library.RewindData
import io.max.paperplay.core.library.RewindSongTotal
import io.max.paperplay.core.metadata.splitArtists
import io.max.paperplay.ui.components.AppIcon
import io.max.paperplay.ui.components.CoverImage
import io.max.paperplay.ui.state.SongUi

/** How long a slide stays before the next one, unless held. */
private const val SLIDE_MS = 8000f

private enum class Slide { Intro, Minutes, Days, Months, Genres, Artist, Artists, Song, Songs, Albums, Finds, Favourites, Summary }

/** The slides this year has something to say on, in order. */
private fun slidesOf(r: RewindData): List<Slide> = buildList {
    add(Slide.Intro)
    add(Slide.Minutes)
    if (r.activeDays > 1) add(Slide.Days)
    if (r.monthMs.count { it > 0L } > 1) add(Slide.Months)
    if (r.topGenres.isNotEmpty()) add(Slide.Genres)
    if (r.topArtists.isNotEmpty()) add(Slide.Artist)
    if (r.topArtists.size > 2) add(Slide.Artists)
    if (r.topSongs.isNotEmpty()) add(Slide.Song)
    if (r.topSongs.size > 1) add(Slide.Songs)
    if (r.topAlbums.isNotEmpty()) add(Slide.Albums)
    if (r.newSongs > 0) add(Slide.Finds)
    if (r.newFavorites.isNotEmpty()) add(Slide.Favourites)
    add(Slide.Summary)
}

/** What a slide needs besides the year: the songs to show and play, and a cover per artist (their most played song). */
private class StoryData(val r: RewindData, val songs: Map<String, SongUi>, val isThisYear: Boolean) {
    private val artistSong = HashMap<String, SongUi>()

    init {
        for (t in r.topSongs + r.newFavorites) {
            val ui = songs[t.song.uid] ?: continue
            for (a in splitArtists(t.song.artist)) artistSong.putIfAbsent(a, ui)
        }
    }

    /** The song whose cover stands for [artist]: their most played top song, else any library song of theirs with a cover. */
    fun coverOf(artist: String): SongUi? = artistSong[artist]
        ?: songs.values.firstOrNull { it.coverUri != null && artist in splitArtists(it.artist) }?.also { artistSong[artist] = it }

    fun albumCover(album: String): SongUi? = songs.values.firstOrNull { it.album.trim() == album && it.coverUri != null }
}

/**
 * Rewind told as a full-screen story: one fact per slide over a slowly moving wash of the theme's colours, some over the cover of
 * the song or artist they are about. Slides move on by themselves; a tap on the right or Next goes on, on the left goes back,
 * holding pauses. Arrow keys and Escape work on the PC.
 */
@Composable
internal fun RewindStory(
    r: RewindData, songs: Map<String, SongUi>, isThisYear: Boolean,
    onPlay: (List<SongUi>, Int) -> Unit, startMusic: () -> (() -> Unit), onClose: () -> Unit,
) {
    // The music plays while the story is open; a song chosen from it ends the loan in the player, so stopping then changes nothing.
    androidx.compose.runtime.DisposableEffect(Unit) {
        val stop = startMusic()
        onDispose { stop() }
    }
    // A dialog has no surface of its own, so text and icons would be black without the theme's colour set here.
    Dialog(onClose, io.max.paperplay.ui.edgeToEdgeDialogProperties()) { CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        // Full screen like a story: no status or navigation bar on this window; a swipe from the edge shows them for a moment.
        io.max.paperplay.ui.StandbyHideBars()
        val d = remember(r, songs) { StoryData(r, songs, isThisYear) }
        val slides = remember(r) { slidesOf(r) }
        var index by remember { mutableIntStateOf(0) }
        var paused by remember { mutableStateOf(false) }
        var progress by remember { mutableFloatStateOf(0f) }
        fun go(to: Int) {
            if (to !in slides.indices) return
            progress = 0f
            index = to
        }
        LaunchedEffect(index, paused) {
            if (paused) return@LaunchedEffect
            var last = withFrameMillis { it }
            while (progress < 1f) {
                val now = withFrameMillis { it }
                progress = (progress + (now - last) / SLIDE_MS).coerceAtMost(1f)
                last = now
            }
            if (index < slides.lastIndex) go(index + 1)
        }
        val scheme = MaterialTheme.colorScheme
        val accents = listOf(scheme.primary, scheme.tertiary, scheme.secondary)
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        val playable = remember(d) { r.topSongs.mapNotNull { songs[it.song.uid] } }
        val slowIn = io.max.paperplay.ui.theme.motionEffectTween<Float>(700)
        val slowOut = io.max.paperplay.ui.theme.motionEffectTween<Float>(500)
        // The next slide springs in from the right while the last one slides off to the left and fades quickly, so the two never sit on each other.
        val pageIn = io.max.paperplay.ui.theme.motionEffectTween<Float>(600, 120, io.max.paperplay.ui.theme.Motion.Emphasized)
        val pageOut = io.max.paperplay.ui.theme.motionEffectTween<Float>(220)
        val liftIn = io.max.paperplay.ui.theme.motionSpatialSpring<androidx.compose.ui.unit.IntOffset>(stiffness = 260f, dampingRatio = 0.8f)
        val liftOut = io.max.paperplay.ui.theme.motionEffectTween<androidx.compose.ui.unit.IntOffset>(260)
        val clock = io.max.paperplay.ui.theme.rememberAmbientClock()
        clock.subscribe()
        val shot = rememberGraphicsLayer()
        val scope = rememberCoroutineScope()
        val playTop = { if (playable.isNotEmpty()) { onPlay(playable, 0); onClose() } }

        Box(
            Modifier.fillMaxSize()
                .focusRequester(focus).focusable()
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (e.key) {
                        Key.DirectionRight, Key.Spacebar -> { go(index + 1); true }
                        Key.DirectionLeft -> { go(index - 1); true }
                        Key.Escape -> { onClose(); true }
                        else -> false
                    }
                }
                .pointerInput(slides) {
                    detectTapGestures(
                        onPress = { paused = true; tryAwaitRelease(); paused = false },
                        onTap = { o -> if (o.x < size.width * 0.3f) go(index - 1) else go(index + 1) },
                    )
                },
        ) {
            // Everything but the controls is drawn into [shot], so Share sends the slide as it looks, with its title.
            Box(Modifier.fillMaxSize().drawWithContent { shot.record { this@drawWithContent.drawContent() }; drawLayer(shot) }) {
                AnimatedContent(index, transitionSpec = { fadeIn(slowIn) togetherWith fadeOut(slowOut) }) { i ->
                    PaperBackdrop(paperOf(slides[i]), accents[i % accents.size], clock)
                }
                // The song the slide is about fills the screen behind it, dimmed so the words stay readable.
                AnimatedContent(backdropOf(slides[index], d), transitionSpec = { fadeIn(slowIn) togetherWith fadeOut(slowOut) }) { song ->
                    if (song != null) CoverBackdrop(song)
                }
                PaperGrain()
                Column(Modifier.fillMaxSize().windowInsetsPadding(storyInsets).padding(top = 8.dp)) {
                    Spacer(Modifier.height(44.dp))
                    Row(Modifier.fillMaxWidth().height(36.dp).padding(start = 20.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("PAPERPLAY REWIND ${r.year}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Black, letterSpacing = 2.sp, color = scheme.onSurface)
                    }
                    AnimatedContent(
                        index, Modifier.weight(1f).fillMaxWidth(),
                        transitionSpec = { (fadeIn(pageIn) + slideInHorizontally(liftIn) { it / 6 }) togetherWith (fadeOut(pageOut) + slideOutHorizontally(liftOut) { -it / 10 }) },
                    ) { i ->
                        Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                            Column(
                                Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                val a = accents[i % accents.size]
                                when (slides[i]) {
                                    Slide.Intro -> IntroSlide(d, a)
                                    Slide.Minutes -> MinutesSlide(d, a)
                                    Slide.Days -> DaysSlide(d, a)
                                    Slide.Months -> MonthsSlide(d, a)
                                    Slide.Genres -> GenresSlide(d, a)
                                    Slide.Artist -> ArtistSlide(d, a)
                                    Slide.Artists -> ArtistsSlide(d, a)
                                    Slide.Song -> SongSlide(d, a, onPlay)
                                    Slide.Songs -> SongsSlide(d, a)
                                    Slide.Albums -> AlbumsSlide(d, a)
                                    Slide.Finds -> FindsSlide(d, a)
                                    Slide.Favourites -> FavouritesSlide(d, a)
                                    Slide.Summary -> SummarySlide(d, a, playTop, onAgain = { go(0) })
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(76.dp))
                }
            }
            Column(Modifier.fillMaxSize().windowInsetsPadding(storyInsets).padding(top = 8.dp)) {
                // The slide bars and Close share the top row, right at the top of the screen.
                Row(Modifier.fillMaxWidth().height(44.dp).padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { StoryBars(slides.size, index) { progress } }
                    IconButton(onClose) { AppIcon(Icons.Rounded.Close, "Close Rewind") }
                }
                Spacer(Modifier.weight(1f))
                StoryFooter(
                    index, slides.lastIndex, accents[index % accents.size], { go(index - 1) }, { if (index < slides.lastIndex) go(index + 1) else onClose() },
                    onShare = BackupFiles.shareImage?.let { share ->
                        {
                            scope.launch {
                                val png = shot.toImageBitmap().let { img -> withContext(Dispatchers.Default) { io.max.paperplay.ui.encodePng(img) } }
                                if (png != null) share("paperplay-rewind-${r.year}-${index + 1}.png", png)
                            }
                        }
                    },
                )
            }
        }
    } }
}

/** The paper each slide is drawn on, so no two neighbours look alike. */
private fun paperOf(slide: Slide): Paper = when (slide) {
    Slide.Intro -> Paper.Blooms
    Slide.Minutes -> Paper.Confetti
    Slide.Days -> Paper.Grid
    Slide.Months -> Paper.Pulse
    Slide.Genres -> Paper.Grooves
    Slide.Artist -> Paper.Strips
    Slide.Artists -> Paper.Orbit
    Slide.Song -> Paper.Waves
    Slide.Songs -> Paper.Torn
    Slide.Albums -> Paper.Halftone
    Slide.Finds -> Paper.Scatter
    Slide.Favourites -> Paper.Folds
    Slide.Summary -> Paper.Grid
}

private fun backdropOf(slide: Slide, d: StoryData): SongUi? = when (slide) {
    Slide.Song -> d.r.topSongs.firstOrNull()?.let { d.songs[it.song.uid] }
    else -> null
}?.takeIf { it.coverUri != null }

/** A cover over the whole screen, cropped to fill it, faded into the theme's surface towards the words at the bottom. */
@Composable
private fun CoverBackdrop(song: SongUi) {
    val base = MaterialTheme.colorScheme.surface
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val side = maxOf(maxWidth, maxHeight)
        CoverImage(song.coverUri, song.id, Modifier.graphicsLayer { alpha = 0.42f }, size = side, radius = 0.dp)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to base.copy(alpha = 0.55f), 0.45f to base.copy(alpha = 0.35f), 1f to base.copy(alpha = 0.97f))))
    }
}

/** One bar per slide; the open one fills as its time runs. [progress] is read while drawing only. */
@Composable
private fun StoryBars(count: Int, index: Int, progress: () -> Float) {
    val on = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(count) { i ->
            Box(
                Modifier.weight(1f).height(3.dp).drawBehind {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(on.copy(alpha = 0.25f), cornerRadius = r)
                    val f = when { i < index -> 1f; i > index -> 0f; else -> progress() }
                    if (f > 0f) drawRoundRect(on, size = Size(size.width * f, size.height), cornerRadius = r)
                },
            )
        }
    }
}

/**
 * The story's insets: the sides and the bottom, not the top. The bars are hidden, and the camera cutout at the top would otherwise push the
 * slide bars a long way down.
 */
private val storyInsets: WindowInsets
    @Composable get() = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)

/** Back, Share (the slide as a picture) and Next, for those who do not know the taps, and for the PC. */
@Composable
private fun StoryFooter(index: Int, last: Int, accent: Color, onBack: () -> Unit, onNext: () -> Unit, onShare: (() -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(76.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack, enabled = index > 0) { AppIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (onShare != null) OutlinedButton(onShare) {
                AppIcon(Icons.Rounded.Share, null)
                Text("Share", Modifier.padding(start = 8.dp))
            }
        }
        // On the last slide the same button closes the story, so it never seems to stop with no way on.
        FilledIconButton(
            onNext, Modifier.size(52.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent, contentColor = scheme.surface),
        ) { if (index < last) AppIcon(Icons.AutoMirrored.Rounded.ArrowForward, "Next") else AppIcon(Icons.Rounded.Check, "Done") }
    }
}

/**
 * Brings its content in after [delayMs] on a soft spring that runs a little past its place and settles back (Material 3 Expressive
 * motion): from the right by default. [From.Pop] grows it from smaller instead, for words and shapes only: covers move with translation
 * and fade alone. With Reduce motion on everything is simply there.
 */
@Composable
private fun Reveal(delayMs: Int, from: From = From.Right, content: @Composable () -> Unit) {
    val reduced = io.max.paperplay.ui.theme.LocalReduceMotion.current
    val a = remember { Animatable(if (reduced) 1f else 0f) }
    val spring = io.max.paperplay.ui.theme.motionSpatialSpring<Float>(stiffness = 180f, dampingRatio = 0.68f)
    LaunchedEffect(Unit) {
        if (reduced) return@LaunchedEffect
        kotlinx.coroutines.delay(delayMs.toLong())
        a.animateTo(1f, spring)
    }
    val near = with(LocalDensity.current) { 24.dp.toPx() }
    val far = with(LocalDensity.current) { 72.dp.toPx() }
    Box(
        Modifier.graphicsLayer {
            val left = 1f - a.value
            alpha = (a.value * 1.4f).coerceIn(0f, 1f)
            when (from) {
                From.Below -> translationY = left * near
                From.Above -> translationY = -left * far
                From.Left -> translationX = -left * far
                From.Right -> translationX = left * far
                From.Pop -> { scaleX = 0.6f + 0.4f * a.value; scaleY = scaleX }
            }
        },
        contentAlignment = Alignment.Center,
    ) { content() }
}

private enum class From { Below, Above, Left, Right, Pop }

/** Uncovers its content from the left edge to the right over [ms], like a word being written; clipping only. */
@Composable
private fun Modifier.wipeIn(delayMs: Int, ms: Int = 900): Modifier {
    val a = remember { Animatable(0f) }
    val spec = io.max.paperplay.ui.theme.motionEffectTween<Float>(ms, delayMs, FastOutSlowInEasing)
    LaunchedEffect(Unit) { a.animateTo(1f, spec) }
    return drawWithContent { clipRect(right = size.width * a.value) { this@drawWithContent.drawContent() } }
}

/** Uncovers its content from the top down over [ms], like paper coming out of a printer; clipping only. */
@Composable
private fun Modifier.printIn(delayMs: Int, ms: Int): Modifier {
    val a = remember { Animatable(0f) }
    val spec = io.max.paperplay.ui.theme.motionEffectTween<Float>(ms, delayMs, LinearEasing)
    LaunchedEffect(Unit) { a.animateTo(1f, spec) }
    return drawWithContent { clipRect(bottom = size.height * a.value) { this@drawWithContent.drawContent() } }
}

/** Fades its content up from nothing over [ms], like a photo developing; alpha only. */
@Composable
private fun Modifier.develop(delayMs: Int, ms: Int): Modifier {
    val a = remember { Animatable(0f) }
    val spec = io.max.paperplay.ui.theme.motionEffectTween<Float>(ms, delayMs, LinearEasing)
    LaunchedEffect(Unit) { a.animateTo(1f, spec) }
    return graphicsLayer { alpha = a.value }
}

/** A number that counts up from zero when the slide opens. */
@Composable
private fun CountUp(value: Long, delayMs: Int = 200): String {
    val a = remember { Animatable(0f) }
    val spec = io.max.paperplay.ui.theme.motionEffectTween<Float>(1600, delayMs, FastOutSlowInEasing)
    LaunchedEffect(value) { a.animateTo(1f, spec) }
    return grouped((value * a.value).toLong())
}

/** Very large centred text that still fits the width: the size drops for long words. */
@Composable
private fun Huge(text: String, color: Color, maxSp: Float = 104f, lines: Int = 1, wipeDelay: Int = 150) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fontScale = LocalDensity.current.fontScale
        val per = if (lines == 1) text.length else text.split(' ').maxOf { it.length }
        val sp = (maxWidth.value / (per.coerceAtLeast(1) * 0.74f) / fontScale).coerceIn(28f, maxSp)
        Text(
            text, Modifier.fillMaxWidth().wipeIn(wipeDelay), color = color, maxLines = lines + 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.displayLarge.copy(fontSize = sp.sp, lineHeight = (sp * 1.0f).sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp),
        )
    }
}

/** The line over a slide's big word, in its colour. */
@Composable
private fun Kicker(text: String, accent: Color) =
    Text(text, style = MaterialTheme.typography.headlineSmall, color = accent, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)

@Composable
private fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)

@Composable
private fun ColumnScope.IntroSlide(d: StoryData, accent: Color) {
    Reveal(0) { Kicker(if (d.isThisYear) "Your year in music, so far" else "Your year in music", accent) }
    Reveal(250, From.Pop) { Huge(d.r.year.toString(), accent, maxSp = 150f) }
    Reveal(700) { Note("Every song, on every device. Here is how it sounded.") }
}

@Composable
private fun ColumnScope.MinutesSlide(d: StoryData, accent: Color) {
    val r = d.r
    Reveal(0) { Kicker("You pressed play for", accent) }
    Reveal(150, From.Pop) { Huge(CountUp(r.totalMs / 60_000), accent) }
    Reveal(300) { Text("minutes", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black, color = accent) }
    Reveal(1700) { Note("That is ${fmtSpokenTime(r.totalMs)}" + (if (r.devices > 1) ", on ${r.devices} devices" else "") + ", across ${r.distinctSongs} songs by ${r.distinctArtists} artists.") }
}

@Composable
private fun ColumnScope.DaysSlide(d: StoryData, accent: Color) {
    val r = d.r
    Reveal(0) { Kicker("Music found you on", accent) }
    Reveal(150, From.Pop) { Huge("${r.activeDays} days", accent) }
    Reveal(500) { YearCalendar(r.year, r.dayMs, accent) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (r.longestStreak > 1) Box(Modifier.weight(1f)) { Reveal(1100) { StatTile("${r.longestStreak} days", "in a row, your longest run", accent) } }
        r.busiestDay?.let { b -> Box(Modifier.weight(1f)) { Reveal(1300) { StatTile(rewindDayLabel(b.day), "busiest day, ${fmtSpokenTime(b.ms)}", accent) } } }
    }
}

/** The whole year as a sheet of squares, a row per month and a column per day; the more music, the stronger the colour. */
@Composable
private fun YearCalendar(year: Int, dayMs: Map<String, Long>, accent: Color) {
    val scheme = MaterialTheme.colorScheme
    val empty = scheme.onSurface.copy(alpha = 0.08f)
    val max = (dayMs.values.maxOrNull() ?: 1L).coerceAtLeast(1L).toFloat()
    val fill = remember { Animatable(0f) }
    val spec = io.max.paperplay.ui.theme.motionLinearTween<Float>(1400)
    LaunchedEffect(Unit) { fill.animateTo(1f, spec) }
    val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    val lengths = listOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val label = 16.dp
        val cell = (maxWidth - label) / 31
        Row {
            Column(Modifier.width(label)) {
                REWIND_MONTHS.forEach {
                    Text(it.take(1), Modifier.height(cell), style = MaterialTheme.typography.labelSmall.copy(fontSize = (cell.value * 0.7f).sp, lineHeight = (cell.value * 0.8f).sp), color = scheme.onSurfaceVariant)
                }
            }
            Box(
                Modifier.width(cell * 31).height(cell * 12).drawBehind {
                    val c = size.width / 31
                    val gap = c * 0.18f
                    for (m in 0..11) for (day in 1..lengths[m]) {
                        // Squares fill in day by day as the slide opens.
                        val order = (m * 31 + day) / (12f * 31f)
                        if (order > fill.value) continue
                        val key = "${year.toString().padStart(4, '0')}-${(m + 1).toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
                        val ms = dayMs[key]
                        val color = if (ms == null || ms <= 0L) empty else lerp(accent.copy(alpha = 0.35f), accent, (ms / max).coerceIn(0f, 1f))
                        drawRoundRect(color, Offset((day - 1) * c + gap / 2, m * c + gap / 2), Size(c - gap, c - gap), CornerRadius(c * 0.22f))
                    }
                },
            )
        }
    }
}

@Composable
private fun StatTile(big: String, small: String, accent: Color) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(big, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = accent, textAlign = TextAlign.Center, maxLines = 1, softWrap = false)
        Text(small, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/**
 * The year as twelve rounded bars, one per month, as tall as its music. They spring up one after another from January; the loudest month
 * is in the slide's colour, with a burst that pops in over it.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ColumnScope.MonthsSlide(d: StoryData, accent: Color) {
    val r = d.r
    val best = r.monthMs.indexOf(r.monthMs.max())
    Reveal(0) { Kicker("Your loudest month", accent) }
    Reveal(150, From.Pop) { Huge(REWIND_MONTHS_LONG[best], accent) }
    Reveal(300) {
        val scheme = MaterialTheme.colorScheme
        val reduced = io.max.paperplay.ui.theme.LocalReduceMotion.current
        val bars = remember { List(12) { Animatable(if (reduced) 1f else 0f) } }
        val badge = remember { Animatable(if (reduced) 1f else 0f) }
        val rise = io.max.paperplay.ui.theme.motionSpatialSpring<Float>(stiffness = 160f, dampingRatio = 0.55f)
        val pop = io.max.paperplay.ui.theme.motionSpatialSpring<Float>(stiffness = 300f, dampingRatio = 0.45f)
        if (!reduced) {
            bars.forEachIndexed { i, bar -> LaunchedEffect(Unit) { kotlinx.coroutines.delay(250L + i * 70L); bar.animateTo(1f, rise) } }
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(250L + 12 * 70L + 200L); badge.animateTo(1f, pop) }
        }
        val burst = remember { shapePath(androidx.graphics.shapes.Morph(MaterialShapes.SoftBurst, MaterialShapes.SoftBurst), 0f) }
        val tm = rememberTextMeasurer()
        val labelStyle = MaterialTheme.typography.labelMedium.copy(color = scheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
        val bestLabel = MaterialTheme.typography.labelMedium.copy(color = scheme.surface, fontWeight = FontWeight.Black)
        val muted = lerp(scheme.onSurface.copy(alpha = 0.22f), accent, 0.3f)
        val track = scheme.onSurface.copy(alpha = 0.06f)
        val max = r.monthMs.max().coerceAtLeast(1L).toFloat()
        Canvas(Modifier.widthIn(max = 420.dp).fillMaxWidth().height(260.dp)) {
            val labelH = 22.dp.toPx()
            val top = 44.dp.toPx()
            val gap = 6.dp.toPx()
            val bw = (size.width - gap * 11) / 12
            val full = size.height - labelH - top
            for (i in 0..11) {
                val x = i * (bw + gap)
                val corner = CornerRadius(bw / 2)
                drawRoundRect(track, Offset(x, top), Size(bw, full), corner)
                val share = r.monthMs[i] / max
                // The spring runs past 1 and back, so a bar overshoots a little and settles; never below one bar width.
                val h = (full * share * bars[i].value).coerceAtLeast(if (r.monthMs[i] > 0L) bw * bars[i].value.coerceIn(0f, 1f) else 0f)
                if (h > 0f) drawRoundRect(if (i == best) accent else muted, Offset(x, top + full - h), Size(bw, h), corner)
                val m = tm.measure(REWIND_MONTHS[i].take(1), labelStyle)
                drawText(m, topLeft = Offset(x + bw / 2 - m.size.width / 2f, size.height - labelH + 4.dp.toPx()))
                if (i == best && badge.value > 0f) {
                    val side = 40.dp.toPx() * badge.value
                    val c = Offset(x + bw / 2, top + full - h - 22.dp.toPx())
                    drawShape(burst, c, side, accent, badge.value * 90f)
                    val n = tm.measure("1", bestLabel)
                    if (badge.value > 0.6f) drawText(n, topLeft = Offset(c.x - n.size.width / 2f, c.y - n.size.height / 2f))
                }
            }
        }
    }
    Reveal(1400) { Note("${fmtSpokenTime(r.monthMs[best])} of music in ${REWIND_MONTHS_LONG[best]}.") }
}

/** Genres as a ring cut into their shares, the top one named in the middle, with a key below. */
@Composable
private fun ColumnScope.GenresSlide(d: StoryData, accent: Color) {
    val scheme = MaterialTheme.colorScheme
    val genres = d.r.topGenres.take(5)
    val colors = listOf(accent, lerp(accent, scheme.onSurface, 0.35f), scheme.primary, scheme.tertiary, scheme.secondary).let { c ->
        // The slide's own colour first, then the other theme colours it is not.
        listOf(c[0]) + (listOf(scheme.primary, scheme.tertiary, scheme.secondary).filter { it != accent }) + listOf(c[1], scheme.outline)
    }
    Reveal(0) { Kicker("Your sound", accent) }
    Reveal(250, From.Pop) {
        val sweep = remember { Animatable(0f) }
        val spec = io.max.paperplay.ui.theme.motionEffectTween<Float>(1400, 0, FastOutSlowInEasing)
        LaunchedEffect(Unit) { sweep.animateTo(1f, spec) }
        val track = scheme.onSurface.copy(alpha = 0.08f)
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth * 0.8f, 260.dp)
            Box(Modifier.size(side), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = size.minDimension * 0.13f
                    val inset = stroke / 2
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
                    var start = -90f
                    genres.forEachIndexed { i, g ->
                        val full = 360f * g.percent / 100f
                        val shown = (full * sweep.value - 2f).coerceAtLeast(0f)
                        if (shown > 0f) drawArc(colors[i], start + 1f, shown, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Butt))
                        start += full * sweep.value
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = side * 0.16f)) {
                    Text("${genres.first().percent} %", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black, color = accent)
                    Text(genres.first().name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
    genres.drop(1).forEachIndexed { i, g ->
        Reveal(900 + i * 140) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(colors[i + 1]))
                Text(g.name, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${g.percent} %", style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant)
            }
        }
    }
}

/** A ticket: a body and a stub, with half-circle bites out of both edges where the perforation runs. */
private class TicketShape(private val stubFrom: Float, private val bite: Float, private val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val body = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(corner))) }
        val x = size.width * stubFrom
        val bites = Path().apply {
            addOval(Rect(Offset(x, 0f), bite))
            addOval(Rect(Offset(x, size.height), bite))
        }
        return Outline.Generic(Path().apply { op(body, bites, PathOperation.Difference) })
    }
}

/** Your top artist as a concert ticket: cover, name and minutes on the body, the rank on the stub. */
@Composable
private fun ColumnScope.ArtistSlide(d: StoryData, accent: Color) {
    val r = d.r
    val top = r.topArtists.first()
    val scheme = MaterialTheme.colorScheme
    val share = if (r.totalMs > 0) (top.ms * 100 / r.totalMs).toInt() else 0
    val stubFrom = 0.74f
    Reveal(0) { Kicker("Front row for", accent) }
    Reveal(250, From.Right) {
        val bite = with(LocalDensity.current) { 14.dp.toPx() }
        val corner = with(LocalDensity.current) { 18.dp.toPx() }
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min)
                .clip(TicketShape(stubFrom, bite, corner)).background(scheme.surfaceContainerHighest.copy(alpha = 0.95f))
                .drawBehind {
                    // The perforation.
                    val x = size.width * stubFrom
                    drawLine(accent.copy(alpha = 0.6f), Offset(x, bite + 4f), Offset(x, size.height - bite - 4f), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
                },
        ) {
            Column(Modifier.weight(stubFrom).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ADMIT ONE  ·  ${r.year}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black, color = accent, letterSpacing = 2.sp)
                val song = d.coverOf(top.name)
                CoverImage(song?.coverUri, song?.id ?: top.name, size = 96.dp, radius = 14.dp)
                Text(top.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text("${grouped(top.ms / 60_000)} minutes, $share % of your year", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
            Column(
                Modifier.weight(1f - stubFrom).fillMaxHeight().padding(vertical = 18.dp, horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Text("NO.", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black, color = scheme.onSurfaceVariant)
                Text("1", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Black, color = accent)
                Text("ARTIST", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, color = scheme.onSurfaceVariant, letterSpacing = 1.sp)
            }
        }
    }
    Reveal(900) { Note("More time with them than with anyone else this year.") }
}

/** Your top artists as a festival line-up: the headliner largest, then smaller and smaller names. */
@Composable
private fun ColumnScope.ArtistsSlide(d: StoryData, accent: Color) {
    val top = d.r.topArtists.take(8)
    val scheme = MaterialTheme.colorScheme
    Reveal(0) { Text("THE ${d.r.year} LINE-UP", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, color = scheme.onSurfaceVariant, letterSpacing = 3.sp) }
    Reveal(150) { HorizontalDivider(Modifier.width(64.dp), 3.dp, accent) }
    top.forEachIndexed { i, a ->
        Reveal(300 + i * 140, if (i % 2 == 0) From.Left else From.Right) {
            when (i) {
                0 -> Huge(a.name, accent, maxSp = 64f, lines = 2)
                1, 2 -> Text(a.name, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black, color = scheme.onSurface, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                else -> Text(a.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = if (i % 2 == 0) accent else scheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The top song as a print on paper: the cover with a wide margin below for its caption. */
@Composable
private fun ColumnScope.SongSlide(d: StoryData, accent: Color, onPlay: (List<SongUi>, Int) -> Unit) {
    val top = d.r.topSongs.first()
    val ui = d.songs[top.song.uid]
    val scheme = MaterialTheme.colorScheme
    Reveal(0) { Kicker("On repeat all year", accent) }
    Reveal(200) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth * 0.74f, 280.dp)
            Column(
                Modifier.clip(RoundedCornerShape(6.dp)).background(scheme.inverseSurface).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // The print develops: the cover comes up out of the paper.
                CoverImage(ui?.coverUri, top.song.uid, Modifier.develop(400, 2400), size = side, radius = 2.dp)
                Text(
                    "No. 1  ·  ${fmtSpokenTime(top.ms)}", Modifier.width(side), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Black, color = scheme.inverseOnSurface, textAlign = TextAlign.Center,
                )
            }
        }
    }
    Reveal(500) { Huge(top.song.title, accent, maxSp = 44f, lines = 2) }
    Reveal(650) { Text(top.song.artist, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    if (top.plays > 1) Reveal(1000) { Note("Heard to the end ${top.plays} times.") }
    if (ui != null) Reveal(1200) {
        Button({ onPlay(listOf(ui), 0) }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = scheme.surface)) {
            AppIcon(Icons.Rounded.PlayArrow, null)
            Text("Play it", Modifier.padding(start = 6.dp))
        }
    }
}

/** The top songs as the track list of a tape: numbers, titles, dotted leaders and times. */
@Composable
private fun ColumnScope.SongsSlide(d: StoryData, accent: Color) {
    val scheme = MaterialTheme.colorScheme
    val mono = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
    Reveal(0) { Kicker("Your mixtape", accent) }
    Reveal(150) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(scheme.surfaceContainerHighest.copy(alpha = 0.92f)).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SIDE A", style = mono, color = accent)
                Spacer(Modifier.weight(1f))
                Text("${d.r.year}", style = mono, color = scheme.onSurfaceVariant)
            }
            HorizontalDivider(color = accent.copy(alpha = 0.5f))
            d.r.topSongs.take(8).forEachIndexed { i, t ->
                Reveal(250 + i * 130, From.Left) { TrackLine(i + 1, t, mono, accent) }
            }
        }
    }
}

@Composable
private fun TrackLine(rank: Int, t: RewindSongTotal, mono: androidx.compose.ui.text.TextStyle, accent: Color) {
    val scheme = MaterialTheme.colorScheme
    val dots = scheme.onSurfaceVariant.copy(alpha = 0.5f)
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(rank.toString().padStart(2, '0'), Modifier.width(34.dp), style = mono, color = accent)
            // Title, dots to the right edge, time: the title gives way first, the dots keep at least a little room.
            Layout(
                {
                    Text(t.song.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.drawBehind {
                        drawLine(dots, Offset(0f, size.height - 4f), Offset(size.width, size.height - 4f), 2.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(0.1f, 4.dp.toPx())))
                    })
                    Text(fmtCompactTime(t.ms), style = mono, color = scheme.onSurfaceVariant)
                },
                Modifier.weight(1f),
            ) { m, c ->
                val gap = 8.dp.roundToPx()
                val time = m[2].measure(Constraints())
                val title = m[0].measure(Constraints(maxWidth = (c.maxWidth - time.width - 4 * gap).coerceAtLeast(0)))
                val h = maxOf(title.height, time.height)
                val dotsW = (c.maxWidth - title.width - time.width - 2 * gap).coerceAtLeast(0)
                val leader = m[1].measure(Constraints.fixed(dotsW, h))
                layout(c.maxWidth, h) {
                    title.place(0, h - title.height)
                    leader.place(title.width + gap, 0)
                    time.place(c.maxWidth - time.width, h - time.height)
                }
            }
        }
        Text(t.song.artist, Modifier.padding(start = 34.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A row with a song's cover, for the best find. */
@Composable
private fun SongRank(t: RewindSongTotal, d: StoryData, accent: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        CoverImage(d.songs[t.song.uid]?.coverUri, t.song.uid, size = 64.dp, radius = 12.dp)
        Column(Modifier.weight(1f)) {
            Text(t.song.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.song.artist, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(fmtCompactTime(t.ms), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The top albums standing on a shelf, the first one tallest, then their names. */
@Composable
private fun ColumnScope.AlbumsSlide(d: StoryData, accent: Color) {
    val albums = d.r.topAlbums.take(3)
    val scheme = MaterialTheme.colorScheme
    Reveal(0) { Kicker("Albums you lived in", accent) }
    Reveal(250) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val big = minOf(maxWidth * 0.40f, 170.dp)
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                // Second, first, third, so the tallest stands in the middle.
                val order = listOf(1, 0, 2).filter { it < albums.size }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                    order.forEach { i ->
                        val a = albums[i]
                        val c = d.albumCover(a.album)
                        // Dropped onto the shelf one by one, the favourite last.
                        Reveal(350 + (2 - i) * 220, From.Above) {
                            CoverImage(c?.coverUri, c?.id ?: a.album, size = if (i == 0) big else big * 0.74f, radius = 6.dp)
                        }
                    }
                }
                Box(Modifier.fillMaxWidth(0.95f).height(10.dp).clip(RoundedCornerShape(3.dp)).background(accent))
                Box(Modifier.fillMaxWidth(0.9f).height(10.dp).background(Brush.verticalGradient(listOf(scheme.scrim.copy(alpha = 0.3f), scheme.scrim.copy(alpha = 0f)))))
            }
        }
    }
    albums.forEachIndexed { i, a ->
        Reveal(700 + i * 160) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", Modifier.width(30.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = accent)
                Column(Modifier.weight(1f)) {
                    Text(a.album, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(a.artist, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(fmtCompactTime(a.ms), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ColumnScope.FindsSlide(d: StoryData, accent: Color) {
    val r = d.r
    Reveal(0) { Kicker("New to you", accent) }
    Reveal(150, From.Pop) { Huge(CountUp(r.newSongs.toLong()), accent) }
    Reveal(300) { Text(if (r.newSongs == 1) "song heard for the first time" else "songs heard for the first time", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = accent, textAlign = TextAlign.Center) }
    r.topNewSong?.let { t ->
        Reveal(1300) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("BEST FIND", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                SongRank(t, d, accent)
            }
        }
    }
}

@Composable
private fun ColumnScope.FavouritesSlide(d: StoryData, accent: Color) {
    val r = d.r
    val n = r.newFavorites.size
    Reveal(0) { Kicker("You fell for", accent) }
    Reveal(150, From.Pop) { Huge(CountUp(n.toLong()), accent) }
    Reveal(300) { Text(if (n == 1) "new favourite" else "new favourites", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = accent) }
    Row(horizontalArrangement = Arrangement.spacedBy((-18).dp)) {
        r.newFavorites.take(5).forEachIndexed { i, t ->
            Reveal(1000 + i * 160, From.Left) { CoverImage(d.songs[t.song.uid]?.coverUri, t.song.uid, Modifier.border(2.dp, MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp)), size = 76.dp, radius = 14.dp) }
        }
    }
    r.newFavorites.firstOrNull()?.let { t -> Reveal(1300) { Note("The one you played most: ${t.song.title} by ${t.song.artist}") } }
}

/** Paper with a torn edge top and bottom: small even teeth. */
private class ReceiptShape(private val tooth: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val n = (size.width / tooth).toInt().coerceAtLeast(2)
        val step = size.width / n
        val p = Path().apply {
            moveTo(0f, tooth / 2)
            for (i in 0 until n) { lineTo(i * step + step / 2, 0f); lineTo((i + 1) * step, tooth / 2) }
            lineTo(size.width, size.height - tooth / 2)
            for (i in n downTo 1) { lineTo(i * step - step / 2, size.height); lineTo((i - 1) * step, size.height - tooth / 2) }
            close()
        }
        return Outline.Generic(p)
    }
}

/** The year as a till receipt on the theme's paper: totals, the tops, a barcode made from the year's numbers. */
@Composable
private fun ColumnScope.SummarySlide(d: StoryData, accent: Color, onPlay: () -> Unit, onAgain: () -> Unit) {
    val r = d.r
    val scheme = MaterialTheme.colorScheme
    val ink = scheme.inverseOnSurface
    val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, color = ink)
    val bold = mono.copy(fontWeight = FontWeight.Black)
    val tooth = with(LocalDensity.current) { 10.dp.toPx() }
    Reveal(0) {
        Column(
            Modifier.widthIn(max = 380.dp).fillMaxWidth().printIn(150, 1800).clip(ReceiptShape(tooth)).background(scheme.inverseSurface).padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("PAPERPLAY", style = bold.copy(fontSize = 22.sp, letterSpacing = 4.sp))
            Text("REWIND ${r.year}" + if (d.isThisYear) " SO FAR" else "", style = mono.copy(fontSize = 12.sp, letterSpacing = 2.sp))
            ReceiptRule(ink)
            ReceiptLine("MINUTES", grouped(r.totalMs / 60_000), bold)
            ReceiptLine("DAYS", r.activeDays.toString(), mono)
            ReceiptLine("SONGS", grouped(r.distinctSongs.toLong()), mono)
            ReceiptLine("ARTISTS", grouped(r.distinctArtists.toLong()), mono)
            if (r.devices > 1) ReceiptLine("DEVICES", r.devices.toString(), mono)
            ReceiptRule(ink)
            if (r.topArtists.isNotEmpty()) {
                Text("TOP ARTISTS", Modifier.fillMaxWidth(), style = bold)
                r.topArtists.take(3).forEachIndexed { i, a -> ReceiptLine("${i + 1} ${a.name}", fmtCompactTime(a.ms), mono) }
                ReceiptRule(ink)
            }
            if (r.topSongs.isNotEmpty()) {
                Text("TOP SONGS", Modifier.fillMaxWidth(), style = bold)
                r.topSongs.take(3).forEachIndexed { i, t -> ReceiptLine("${i + 1} ${t.song.title}", fmtCompactTime(t.ms), mono) }
                ReceiptRule(ink)
            }
            r.topGenres.firstOrNull()?.let { ReceiptLine("TOP GENRE", it.name, mono) }
            val best = r.monthMs.indexOf(r.monthMs.max())
            if (r.monthMs[best] > 0L) ReceiptLine("BEST MONTH", REWIND_MONTHS_LONG[best], mono)
            ReceiptRule(ink)
            Barcode("${r.year}${r.totalMs}${r.distinctSongs}", ink)
            Text("THANK YOU FOR LISTENING", style = mono.copy(fontSize = 11.sp, letterSpacing = 2.sp))
        }
    }
    Reveal(400) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (r.topSongs.isNotEmpty()) Button(onPlay, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = scheme.surface)) {
                AppIcon(Icons.Rounded.PlayArrow, null)
                Text("Play your top songs", Modifier.padding(start = 6.dp))
            }
            OutlinedButton(onAgain) {
                AppIcon(Icons.Rounded.Replay, null)
                Text("Again", Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
private fun ReceiptLine(label: String, value: String, style: androidx.compose.ui.text.TextStyle) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, Modifier.padding(start = 10.dp), style = style, maxLines = 1)
    }
}

@Composable
private fun ReceiptRule(ink: Color) {
    Box(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).height(2.dp).drawBehind {
            drawLine(ink.copy(alpha = 0.6f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.height, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        },
    )
}

/** Bars of set widths picked from the digits of [seed]; the same year draws the same code. Decoration, not a readable code. */
@Composable
private fun Barcode(seed: String, ink: Color) {
    val widths = remember(seed) { (seed.hashCode().toLong().let { kotlin.math.abs(it) }.toString() + seed).map { (it.code % 3) + 1 } }
    Box(
        Modifier.fillMaxWidth(0.8f).height(46.dp).padding(vertical = 4.dp).drawBehind {
            val unit = size.width / (widths.size * 3f)
            var x = 0f
            widths.forEachIndexed { i, w ->
                val bar = w * unit
                if (i % 2 == 0) drawRect(ink, Offset(x, 0f), Size(bar, size.height))
                x += bar + unit * (3 - w)
            }
        },
    )
}

internal val REWIND_MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val REWIND_MONTHS_LONG = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

internal fun grouped(n: Long): String = n.toString().reversed().chunked(3).joinToString(",").reversed()

internal fun rewindDayLabel(day: String): String {
    val m = day.substring(5, 7).toIntOrNull()?.let { REWIND_MONTHS.getOrNull(it - 1) } ?: return day
    return "${day.substring(8, 10).trimStart('0')} $m"
}
