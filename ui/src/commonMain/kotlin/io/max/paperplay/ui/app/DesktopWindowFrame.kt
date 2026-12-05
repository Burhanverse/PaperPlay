package io.max.paperplay.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The desktop window without the native caption: the app's own background runs to the top edge. The desktop entry turns [on] once
 * Windows hands the caption area to the app; the strip above [dragBottomPx] then moves the window (double click maximises, Windows
 * snaps it), except where a button sits ([titleBarButton]). Read from the window's native thread, so every field is thread safe.
 */
object DesktopWindowFrame {
    val on = MutableStateFlow(false)
    val maximized = MutableStateFlow(false)
    /** The pointer is over the maximise button, which Windows owns for its snap layouts, so Compose does not see the hover. */
    val maxHover = MutableStateFlow(false)
    /** Follows the page background (see [WindowTint]) so the buttons stay readable on light, dark and true black. */
    val dark = MutableStateFlow(true)
    var minimize: () -> Unit = {}
    var toggleMaximize: () -> Unit = {}
    var close: () -> Unit = {}

    private val buttons = MutableStateFlow<Map<Any, Rect>>(emptyMap())
    private val maxButton = MutableStateFlow<Rect?>(null)
    private val dragBottoms = MutableStateFlow<Map<Any, Float>>(emptyMap())
    private val defaultDrag = MutableStateFlow(0f)

    const val CLIENT = 0
    const val CAPTION = 1
    const val MAX_BUTTON = 2

    /** What sits at window pixel [x], [y]: a button, the maximise button or the drag strip. */
    fun hit(x: Float, y: Float): Int {
        if (!on.value) return CLIENT
        if (maxButton.value?.contains(androidx.compose.ui.geometry.Offset(x, y)) == true) return MAX_BUTTON
        val bottom = dragBottoms.value.values.maxOrNull() ?: defaultDrag.value
        if (y >= bottom) return CLIENT
        val p = androidx.compose.ui.geometry.Offset(x, y)
        return if (buttons.value.values.any { it.contains(p) }) CLIENT else CAPTION
    }

    internal fun setButton(key: Any, r: Rect?) = buttons.update { if (r == null) it - key else it + (key to r) }
    internal fun setDragBottom(key: Any, b: Float?) = dragBottoms.update { if (b == null) it - key else it + (key to b) }
    internal fun setMaxButton(r: Rect?) { maxButton.value = r }
    internal fun setDefaultDrag(px: Float) { defaultDrag.value = px }
}

/** Something clickable inside the title strip: clicks reach it instead of moving the window. */
fun Modifier.titleBarButton(): Modifier = composed {
    val key = remember { Any() }
    DisposableEffect(key) { onDispose { DesktopWindowFrame.setButton(key, null) } }
    onGloballyPositioned { DesktopWindowFrame.setButton(key, it.boundsInWindow()) }
}

/** The strip down to this element's bottom edge moves the window (the desktop top bar). */
fun Modifier.titleBarDragArea(): Modifier = composed {
    val key = remember { Any() }
    DisposableEffect(key) { onDispose { DesktopWindowFrame.setDragBottom(key, null) } }
    onGloballyPositioned { DesktopWindowFrame.setDragBottom(key, it.boundsInWindow().bottom) }
}

/** Room the top bar leaves on its right for [DesktopWindowControls]. */
internal val WindowControlsWidth = 132.dp

/** Minimise, maximise and close, drawn by the app over the top right corner of every screen. Shown only while [DesktopWindowFrame.on]. */
@Composable
fun DesktopWindowControls(modifier: Modifier = Modifier) {
    val on by DesktopWindowFrame.on.collectAsState()
    val full by WindowFullscreen.on.collectAsState()
    if (!on || full) return
    val dark by DesktopWindowFrame.dark.collectAsState()
    val maximized by DesktopWindowFrame.maximized.collectAsState()
    val nativeMaxHover by DesktopWindowFrame.maxHover.collectAsState()
    // Screens without the top bar (setup, restore) still move the window from a strip this tall.
    val density = LocalDensity.current
    SideEffect { DesktopWindowFrame.setDefaultDrag(with(density) { 40.dp.toPx() }) }
    DisposableEffect(Unit) { onDispose { DesktopWindowFrame.setMaxButton(null) } }
    val ink = if (dark) Color(0xFFE6E1E5) else Color(0xFF1C1B1F)
    val hover = ink.copy(alpha = 0.10f)
    Row(modifier.testTag("desktop_window_controls").padding(top = 10.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        CaptionButton(Icons.Rounded.Remove, "Minimize", ink, hover, Color.Unspecified, Modifier.titleBarButton()) { DesktopWindowFrame.minimize() }
        CaptionButton(
            if (maximized) Icons.Rounded.FilterNone else Icons.Rounded.CropSquare, if (maximized) "Restore" else "Maximize", ink, hover, Color.Unspecified,
            Modifier.onGloballyPositioned { DesktopWindowFrame.setMaxButton(it.boundsInWindow()) }, forcedHover = nativeMaxHover,
        ) { DesktopWindowFrame.toggleMaximize() }
        CaptionButton(Icons.Rounded.Close, "Close", ink, Color(0xFFC42B1C), Color.White, Modifier.titleBarButton()) { DesktopWindowFrame.close() }
    }
}

@Composable
private fun CaptionButton(
    icon: ImageVector, label: String, ink: Color, hoverFill: Color, hoverInk: Color, modifier: Modifier, forcedHover: Boolean = false, onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val lit = hovered || pressed || forcedHover
    Box(
        modifier.size(width = 44.dp, height = 40.dp).clip(RoundedCornerShape(12.dp))
            .background(if (lit) (if (pressed) hoverFill.copy(alpha = minOf(1f, hoverFill.alpha * 1.6f)) else hoverFill) else Color.Transparent)
            .hoverable(source).clickable(source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(18.dp), tint = if (lit && hoverInk != Color.Unspecified) hoverInk else ink)
    }
}
