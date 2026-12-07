package io.max.paperplay.ui.app

import io.max.paperplay.ui.components.AppIcon

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.clickable
import io.max.paperplay.ui.theme.pressScale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.ManageSearch
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.IconButton
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import org.jetbrains.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import io.max.paperplay.ui.GlassSurface
import io.max.paperplay.ui.components.CoverImage
import io.max.paperplay.ui.components.LocalInsideModernSurface
import io.max.paperplay.ui.components.ModernCircularPlayProgress
import io.max.paperplay.ui.components.ModernSurfaceTier
import io.max.paperplay.ui.components.modernDockBrush
import io.max.paperplay.ui.components.modernSurface
import io.max.paperplay.ui.state.PlaybackUiState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private class NavEntry(val icon: ImageVector, val selected: ImageVector, val label: String)

private val entries = listOf(
    NavEntry(Icons.Outlined.Home, Icons.Rounded.Home, "Home"),
    NavEntry(Icons.Outlined.Search, Icons.Rounded.Search, "Search"),
    NavEntry(Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic, "Library"),
    NavEntry(Icons.Outlined.Person, Icons.Rounded.Person, "Profile"),
)

/** The bottom bar: floating glass or docked, laid out by the nav style prefs. */
@Composable
fun NavBar(
    selected: Int,
    backdrop: Backdrop,
    prefs: UiPrefs,
    inset: Dp,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    taskRunning: Boolean = false,
    coverUri: String? = null,
) {
    val tokens = io.max.paperplay.ui.theme.LocalModernTokens.current
    val layout = prefs.navLayout
    val labels = layout == NavLayout.Labels || layout == NavLayout.Dock
    val glass = prefs.look(LookGroup.Nav) == Look.Glass
    val height = if (labels) 76.dp else 64.dp
    val corner = (height / 2) * (prefs.barRadius / 100f)
    val docked = !prefs.floatingNav
    val items: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().heightIn(min = height).padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            entries.forEachIndexed { i, e ->
                val w by animateFloatAsState(if (layout == NavLayout.Pill && i == selected) 1.9f else 1f, io.max.paperplay.ui.theme.motionPillSpring(), label = "pill")
                NavItem(e, i == selected, prefs, if (layout == NavLayout.Dock || layout == NavLayout.Pill) Modifier.weight(w) else Modifier, taskRunning = taskRunning && i == 3) { onSelect(i) }
            }
        }
    }
    if (tokens.enabled) {
        val cover = if (prefs.coloursFromSong) coverSchemeHeld(coverUri, dark = tokens.dark) else null
        // Glass follows the tint set on the Glass page, so the page shows through; Material keeps the Modern bar colour.
        // Glass: the Glass page tint and blur. Material: solid (the Modern colours were 76-88 % opaque, so Material still looked see-through).
        val navGlassOn = prefs.look(LookGroup.Nav) == Look.Glass
        val dockBrush = modernDockBrush(tokens, cover, if (navGlassOn) surfaceAlpha(prefs.glassTint) else 1f)
        val barShape = if (docked) RectangleShape else appShape(tokens.dock.cornerRadius, CornerArea.Bars)
        val barMod = if (docked) {
            modifier.fillMaxWidth().heightIn(min = height + inset)
        } else {
            modifier.fillMaxWidth().heightIn(min = height)
        }
        // The bar blurs the page content behind it (the layer Shell records when the bar is Glass), not only the page background.
        androidx.compose.runtime.CompositionLocalProvider(io.max.paperplay.ui.LocalGlassBackdrop provides backdrop) {
        Box(barMod.modernSurface(ModernSurfaceTier.Chrome, barShape, LookGroup.Nav, gradientBrush = dockBrush, blurOverride = prefs.glassBlur.dp)) {
            androidx.compose.runtime.CompositionLocalProvider(LocalInsideModernSurface provides true) {
                Box(Modifier.fillMaxWidth().then(if (docked) Modifier.padding(bottom = inset) else Modifier)) { items() }
            }
        }
        }
        return
    }
    val bar = modifier.fillMaxWidth().height(height)
    when {
        docked && glass -> GlassSurface(backdrop, modifier.fillMaxWidth().height(height + inset), cornerRadius = 0.dp, blur = prefs.glassBlur.dp, tintAlpha = prefs.glassTint) {
            Box(Modifier.fillMaxSize().padding(bottom = inset)) { items() }
        }
        docked -> {
            Box(modifier.fillMaxWidth().height(height + inset).background(MaterialTheme.colorScheme.surface)) { Box(Modifier.fillMaxSize().padding(bottom = inset)) { items() } }
        }
        glass -> GlassSurface(backdrop, bar, cornerRadius = corner, blur = prefs.glassBlur.dp, tintAlpha = prefs.glassTint) { items() }
        else -> {
            val shape = RoundedCornerShape(corner)
            Box(bar.shadow(8.dp, shape).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)), shape)) { items() }
        }
    }
}

@Composable
private fun NavItem(e: NavEntry, on: Boolean, prefs: UiPrefs, modifier: Modifier, taskRunning: Boolean, layoutOverride: NavLayout? = null, onClick: () -> Unit) {
    val tokens = io.max.paperplay.ui.theme.LocalModernTokens.current
    val layout = layoutOverride ?: prefs.navLayout
    val look = prefs.selectionLook
    val scheme = MaterialTheme.colorScheme
    val ink = when {
        tokens.enabled && on -> tokens.dock.selectedContentColor
        tokens.enabled -> tokens.dock.contentColor
        on -> if (look == SelectionLook.Fill) scheme.onPrimaryContainer else scheme.primary
        else -> scheme.onSurface
    }
    val shape = RoundedCornerShape(28.dp * (prefs.selectionRadius / 100f))
    val bg = when {
        tokens.enabled && on -> tokens.dock.selectedPillBg
        tokens.enabled -> Color.Transparent
        on && look == SelectionLook.Fill -> scheme.primaryContainer.copy(alpha = 0.9f)
        on && look == SelectionLook.Soft -> scheme.onSurface.copy(alpha = 0.16f)
        else -> Color.Transparent
    }
    val ring = if (!tokens.enabled && on && look == SelectionLook.Ring) Modifier.border(BorderStroke(1.5.dp, scheme.primary), shape) else Modifier
    val icon: @Composable () -> Unit = {
        if (taskRunning) {
            BadgedBox(badge = { Badge() }) {
                AppIcon(if (on) e.selected else e.icon, e.label, Modifier.size(27.dp), tint = ink)
            }
        } else {
            AppIcon(if (on) e.selected else e.icon, e.label, Modifier.size(27.dp), tint = ink)
        }
    }
    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val inner = Modifier.pressScale(press, 0.92f).clip(shape).background(bg).then(ring)
        .clickable(interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick)
        .animateContentSize(io.max.paperplay.ui.theme.motionSpatialSpring())
    when (layout) {
        NavLayout.Pill -> Row(modifier.padding(horizontal = 2.dp).then(inner).padding(vertical = 14.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            icon()
            if (on) { Spacer(Modifier.width(8.dp)); Text(e.label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1) }
        }
        NavLayout.Icons -> Column(modifier.then(inner).padding(horizontal = 18.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            if (on && look == SelectionLook.Dot) Box(Modifier.padding(top = 2.dp).size(4.dp).clip(CircleShape).background(scheme.primary))
        }
        else -> Column(modifier.then(inner).padding(horizontal = 14.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            Text(e.label, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1, fontWeight = if (on) FontWeight.Bold else null)
            if (on && look == SelectionLook.Dot) Box(Modifier.padding(top = 2.dp).size(4.dp).clip(CircleShape).background(scheme.primary))
        }
    }
}

/** Landscape: the four tabs in a column at the left edge, so the bar does not eat the short screen height. */
@Composable
fun NavRail(
    selected: Int,
    backdrop: Backdrop,
    prefs: UiPrefs,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    taskRunning: Boolean = false,
) {
    val glass = prefs.look(LookGroup.Nav) == Look.Glass
    val items: @Composable () -> Unit = {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            entries.forEachIndexed { i, e -> NavItem(e, i == selected, prefs, Modifier, taskRunning && i == 3, NavLayout.Labels) { onSelect(i) } }
        }
    }
    val corner = 28.dp * (prefs.barRadius / 100f)
    Box(modifier.width(RAIL_WIDTH)) {
        if (glass) GlassSurface(backdrop, Modifier.matchParentSize(), cornerRadius = corner, blur = prefs.glassBlur.dp, tintAlpha = prefs.glassTint) {}
        else Box(Modifier.matchParentSize().clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceContainerHigh))
        items()
    }
}

/** Width the landscape rail takes from the page. */
val RAIL_WIDTH = 84.dp

/** Resolves a compact output icon from live [OutputInfo] and [OutputDevice] without adding new state. */
internal fun resolveOutputIcon(
    outputInfo: io.max.paperplay.player.OutputInfo?,
    device: io.max.paperplay.ui.OutputDevice?,
): ImageVector {
    val dev = outputInfo?.device.orEmpty().lowercase()
    val name = device?.name.orEmpty().lowercase()
    return when {
        "usb" in dev || "dac" in dev || "usbfs" in dev || "usb" in name || "dac" in name ->
            Icons.Rounded.Usb
        "bluetooth" in dev || "a2dp" in dev || "ble" in dev || "bt" in dev ||
            "bluetooth" in name || "buds" in name || "pods" in name ->
            Icons.Rounded.BluetoothAudio
        device?.external == true || "head" in dev || "wired" in dev ->
            Icons.Rounded.Headphones
        else -> Icons.Rounded.Speaker
    }
}

/** Solid card in the cover's tone in Default; floating pill glass bar in Modern. */
@Composable
fun MiniPlayer(
    state: PlaybackUiState, onOpen: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit, onPrevious: () -> Unit,
    progress: () -> Float = { 0f },
    modifier: Modifier = Modifier,
    /** Opens the app's devices (this phone, Network play, Connect devices); null hides the button. Gets the settings page to open. */
    onDevices: ((String) -> Unit)? = null,
    coverBounds: CoverBoundsRegistry? = null,
    coverHidden: () -> Boolean = { false },
    covered: Boolean = false,
    outputInfoFlow: StateFlow<io.max.paperplay.player.OutputInfo?>? = null,
    hideState: MiniPlayerHideState? = null,
    hideConfig: MiniPlayerHideConfig? = null,
    playerController: PlayerTransitionController? = null,
    sheetHeightPx: () -> Float = { 0f },
    onDismissAccessibility: (() -> Unit)? = null,
) {
    val song = state.current ?: return
    val tokens = io.max.paperplay.ui.theme.LocalModernTokens.current
    if (tokens.enabled && io.max.paperplay.ui.isPhone) {
        ModernMiniPlayer(
            state = state,
            song = song,
            onOpen = onOpen,
            onToggle = onToggle,
            onNext = onNext,
            onPrevious = onPrevious,
            progress = progress,
            modifier = modifier,
            coverBounds = coverBounds,
            coverHidden = coverHidden,
            covered = covered,
            outputInfoFlow = outputInfoFlow,
            hideState = hideState,
            hideConfig = hideConfig,
            playerController = playerController,
            sheetHeightPx = sheetHeightPx,
            onDismissAccessibility = onDismissAccessibility,
        )
        return
    }
    val cover = coverSchemeHeld(song.coverUri)
    val bg by androidx.compose.animation.animateColorAsState(
        if (cover == null) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.lerp(cover.primaryContainer, Color.Black, 0.35f),
        io.max.paperplay.ui.theme.motionColorSpec(),
    )
    val ink = cover?.onSurface ?: MaterialTheme.colorScheme.onSecondaryContainer
    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    androidx.compose.runtime.DisposableEffect(coverBounds) {
        onDispose { coverBounds?.clearMini() }
    }
    Box(
        modifier.fillMaxWidth()
            .pressScale(press, io.max.paperplay.ui.theme.Motion.Micro.CardPressScale)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .semantics {
                if (!state.playing && onDismissAccessibility != null) {
                    customActions = listOf(
                        CustomAccessibilityAction("Dismiss mini player") { onDismissAccessibility(); true },
                    )
                }
            }
            .clickable(interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current, onClickLabel = "Open player", onClick = onOpen),
    ) {
        Column {
            Row(Modifier.padding(start = 8.dp, top = 8.dp, end = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                CoverImage(
                    song.coverUri, song.id,
                    modifier = Modifier.registerMiniCoverBounds(coverBounds).graphicsLayer { alpha = if (coverHidden()) 0f else 1f },
                    // Concentric with the bar's 12 dp corners, 8 dp in.
                    size = 44.dp, radius = 8.dp, shape = androidx.compose.foundation.shape.RoundedCornerShape(concentric(12.dp, 8.dp)),
                )
                // The title and artist fade into the next song's instead of jumping.
                androidx.compose.animation.Crossfade(
                    Pair(song.title, song.artist), Modifier.weight(1f).padding(horizontal = 12.dp),
                    animationSpec = io.max.paperplay.ui.theme.motionCrossfadeSpec(), label = "mini title",
                ) { (title, artist) ->
                    Column {
                        Text(title, modifier = Modifier.basicMarquee(), maxLines = 1, style = MaterialTheme.typography.titleSmall, color = ink)
                        Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.75f))
                    }
                }
                if (onDevices != null) {
                    var devicesOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                    IconButton({ devicesOpen = true }, Modifier.size(40.dp)) { AppIcon(Icons.Rounded.Devices, "Devices", Modifier.size(22.dp), tint = ink) }
                    if (devicesOpen) PhoneDevicesDialog(onDevices, io.max.paperplay.ui.rememberOutputSwitcher(), song) { devicesOpen = false }
                }
                IconButton(onPrevious) { AppIcon(Icons.Rounded.SkipPrevious, "Previous", tint = ink) }
                IconButton(onToggle) { AppIcon(if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.playing) "Pause" else "Play", Modifier.size(32.dp), tint = ink) }
                IconButton(onNext) { AppIcon(Icons.Rounded.SkipNext, "Next", tint = ink) }
            }
            Box(Modifier.padding(horizontal = 8.dp).fillMaxWidth().height(2.dp).clip(RoundedCornerShape(1.dp)).background(ink.copy(alpha = 0.2f))) {
                Box(Modifier.fillMaxWidth().height(2.dp).drawBehind { drawRect(ink, size = androidx.compose.ui.geometry.Size(size.width * progress().coerceIn(0f, 1f), size.height)) })
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

/**
 * Floating pill mini-player for Modern UI:
 * `[left circular cover] [UPPERCASE ExtraBold title + output icon / artist] [scalloped play/pause inside circular progress ring]`
 * Horizontal swipe triggers next/previous; tap opens the full player from the left circular cover.
 */
@Composable
private fun ModernMiniPlayer(
    state: PlaybackUiState,
    song: io.max.paperplay.ui.state.SongUi,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    progress: () -> Float,
    modifier: Modifier,
    coverBounds: CoverBoundsRegistry?,
    coverHidden: () -> Boolean,
    covered: Boolean,
    outputInfoFlow: StateFlow<io.max.paperplay.player.OutputInfo?>?,
    hideState: MiniPlayerHideState? = null,
    hideConfig: MiniPlayerHideConfig? = null,
    playerController: PlayerTransitionController? = null,
    sheetHeightPx: () -> Float = { 0f },
    onDismissAccessibility: (() -> Unit)? = null,
) {
    val tokens = io.max.paperplay.ui.theme.LocalModernTokens.current
    val cover = coverSchemeHeld(song.coverUri, dark = tokens.dark)
    val outputInfo = outputInfoFlow?.collectAsState()?.value
    val outDevice = LocalOutputDevice.current ?: io.max.paperplay.ui.rememberOutputDevice()
    val outputIcon = androidx.compose.runtime.remember(outputInfo, outDevice) { resolveOutputIcon(outputInfo, outDevice) }

    val pillHeight = 68.dp
    val pillShape = appShape(tokens.dock.cornerRadius, CornerArea.Bars)
    // Tinted by the cover only when the app's colours come from the song, so the bar matches the cards.
    val navPrefs = LocalUiPrefs.current
    val pillGlass = navPrefs?.look(LookGroup.MiniPlayer) == Look.Glass
    val pillGradient = modernDockBrush(tokens, cover.takeIf { navPrefs?.coloursFromSong != false }, if (pillGlass) surfaceAlpha(navPrefs!!.glassTint) else 1f)

    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val swipeOffset = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val snapBackSpec = io.max.paperplay.ui.theme.motionSpatialSpring<Float>()
    val dismissSpec = io.max.paperplay.ui.theme.motionEffectTween<Float>(io.max.paperplay.ui.theme.Motion.Effects.FadeFastMs)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val swipeThresholdPx = with(density) { 52.dp.toPx() }
    val maxShiftPx = with(density) { 56.dp.toPx() }

    val curPlaying by rememberUpdatedState(state.playing)
    val curOnNext by rememberUpdatedState(onNext)
    val curOnPrevious by rememberUpdatedState(onPrevious)
    val curHideState by rememberUpdatedState(hideState)
    val curHideConfig by rememberUpdatedState(hideConfig)
    val curController by rememberUpdatedState(playerController)
    val curSheetHeightPx by rememberUpdatedState(sheetHeightPx)

    androidx.compose.runtime.DisposableEffect(coverBounds) {
        onDispose { coverBounds?.clearMini() }
    }

    val stateDesc = if (state.playing) "Playing" else "Paused"
    val dismissHint = if (!state.playing) ", swipe down to dismiss" else ""
    Box(
        modifier
            .fillMaxWidth()
            .height(pillHeight)
            .graphicsLayer { translationX = swipeOffset.value }
            .pressScale(press, io.max.paperplay.ui.theme.Motion.Micro.CardPressScale)
            .modernSurface(ModernSurfaceTier.Chrome, pillShape, LookGroup.MiniPlayer, gradientBrush = pillGradient, blurOverride = (navPrefs?.glassBlur ?: tokens.dock.blurDp.value).dp)
            .semantics {
                contentDescription = "${song.title} by ${song.artist}, $stateDesc. Tap to open player, swipe left or right to change track, swipe up to expand$dismissHint."
                val actionsList = buildList {
                    add(CustomAccessibilityAction("Next track") { curOnNext(); true })
                    add(CustomAccessibilityAction("Previous track") { curOnPrevious(); true })
                    if (!state.playing && onDismissAccessibility != null) {
                        add(CustomAccessibilityAction("Dismiss mini player") { onDismissAccessibility(); true })
                    }
                }
                customActions = actionsList
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var totalDx = 0f
                    var totalDy = 0f
                    var lock = ModernMiniDragLock.None
                    var releasedCleanly = false
                    val tracker = VelocityTracker()
                    val touchSlop = viewConfiguration.touchSlop

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            releasedCleanly = true
                            break
                        }
                        if (change.isConsumed) break
                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y

                        if (lock == ModernMiniDragLock.None) {
                            lock = resolveModernMiniDragLock(totalDx, totalDy, touchSlop)
                            if (lock != ModernMiniDragLock.None) {
                                change.consume()
                                tracker.addPosition(change.uptimeMillis, change.position)
                                when (lock) {
                                    ModernMiniDragLock.HorizontalSkip ->
                                        scope.launch { swipeOffset.snapTo(totalDx.coerceIn(-maxShiftPx, maxShiftPx)) }
                                    ModernMiniDragLock.VerticalExpand -> {
                                        val h = curSheetHeightPx()
                                        if (h > 1f) curController?.dragBy(totalDy, h)
                                    }
                                    ModernMiniDragLock.VerticalHide -> {
                                        val hs = curHideState
                                        val hc = curHideConfig
                                        if (hs != null && hc != null) hs.onDragDelta(totalDy, hc, curPlaying)
                                    }
                                    ModernMiniDragLock.None -> Unit
                                }
                            }
                        } else {
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            when (lock) {
                                ModernMiniDragLock.HorizontalSkip ->
                                    scope.launch { swipeOffset.snapTo(totalDx.coerceIn(-maxShiftPx, maxShiftPx)) }
                                ModernMiniDragLock.VerticalExpand -> {
                                    val h = curSheetHeightPx()
                                    if (h > 1f) curController?.dragBy(delta.y, h)
                                }
                                ModernMiniDragLock.VerticalHide -> {
                                    val hs = curHideState
                                    val hc = curHideConfig
                                    if (hs != null && hc != null) hs.onDragDelta(delta.y, hc, curPlaying)
                                }
                                ModernMiniDragLock.None -> Unit
                            }
                        }
                    }

                    val vel = tracker.calculateVelocity()
                    when (lock) {
                        ModernMiniDragLock.HorizontalSkip -> {
                            if (releasedCleanly) {
                                when (resolveModernMiniSkip(totalDx, vel.x, swipeThresholdPx)) {
                                    ModernMiniSkipAction.Next -> curOnNext()
                                    ModernMiniSkipAction.Previous -> curOnPrevious()
                                    ModernMiniSkipAction.None -> Unit
                                }
                            }
                            scope.launch { swipeOffset.animateTo(0f, snapBackSpec) }
                        }
                        ModernMiniDragLock.VerticalExpand -> {
                            val h = curSheetHeightPx().coerceAtLeast(1f)
                            if (releasedCleanly) curController?.releaseExpand(vel.y, h)
                            else curController?.close()
                        }
                        ModernMiniDragLock.VerticalHide -> {
                            val hs = curHideState
                            val hc = curHideConfig
                            if (hs != null && hc != null) {
                                if (releasedCleanly) {
                                    scope.launch { hs.onDragEnd(vel.y, hc, curPlaying, dismissSpec, snapBackSpec) }
                                } else {
                                    scope.launch { hs.onDragCancel(snapBackSpec) }
                                }
                            }
                        }
                        ModernMiniDragLock.None -> Unit
                    }
                }
            }
            .clickable(
                interactionSource = press,
                indication = androidx.compose.foundation.LocalIndication.current,
                onClickLabel = "Open player",
                onClick = onOpen,
            ),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalInsideModernSurface provides true) {
        Row(
            Modifier.fillMaxSize().padding(start = 7.dp, end = 9.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverImage(
                song.coverUri,
                song.id,
                modifier = Modifier
                    .registerMiniCoverBounds(coverBounds)
                    .graphicsLayer { alpha = if (coverHidden()) 0f else 1f },
                size = 54.dp,
                radius = 27.dp,
            )
            androidx.compose.animation.Crossfade(
                Pair(song.title, song.artist),
                Modifier.weight(1f).padding(horizontal = 12.dp),
                animationSpec = io.max.paperplay.ui.theme.motionCrossfadeSpec(),
                label = "modernMiniTitle",
            ) { (title, artist) ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title.uppercase(),
                        modifier = Modifier.basicMarquee(),
                        maxLines = 1,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.7.sp,
                        ),
                        color = tokens.dock.contentColor,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        AppIcon(
                            imageVector = outputIcon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = tokens.dock.contentMutedColor,
                        )
                        Text(
                            text = artist,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Normal),
                            color = tokens.dock.contentMutedColor,
                        )
                    }
                }
            }
            ModernCircularPlayProgress(
                playing = state.playing,
                progress = progress,
                active = state.playing,
                covered = covered,
                onClick = onToggle,
                size = 50.dp,
                ringColor = tokens.dock.contentColor,
                trackColor = tokens.dock.contentColor.copy(alpha = 0.22f),
                buttonContainerColor = tokens.dock.selectedPillBg,
                buttonContentColor = tokens.dock.selectedContentColor,
            )
        }
        }
    }
}

@Preview
@Composable
private fun NavBarPreview() {
    val backdrop = com.kyant.backdrop.backdrops.rememberLayerBackdrop()
    val prefs = UiPrefs({ null }, { _, _ -> })
    NavBar(selected = 0, backdrop = backdrop, prefs = prefs, inset = 0.dp, onSelect = {})
}

@Preview
@Composable
private fun MiniPlayerPreview() {
    val sampleSong = io.max.paperplay.ui.state.SongUi(id = "1", title = "Starlight", artist = "Muse", durationSec = 240)
    val state = PlaybackUiState(current = sampleSong, playing = true, durationMs = 240000)
    MiniPlayer(state = state, onOpen = {}, onToggle = {}, onNext = {}, onPrevious = {}, progress = { 0.25f })
}


@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Nav item", showBackground = true)
@Composable
private fun NavItemPreview() = io.max.paperplay.ui.PreviewFrame {
    NavItem(entries[0], on = true, prefs = io.max.paperplay.ui.previewPrefs(), modifier = Modifier, taskRunning = true, onClick = {})
}
