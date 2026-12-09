package io.max.paperplay.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.max.paperplay.ui.isPhone
import kotlinx.coroutines.launch

/**
 * Mouse-only hover effects (a phone never reports a hover, so nothing happens there). All of them read the pointer in
 * the draw or layer phase, so the composable does not recompose while the mouse moves.
 */

/**
 * An expanding card: it grows a little under the mouse and, with [spotlight], a soft light follows the pointer across it.
 * Pass the card's [shape] so the light stays inside the corners.
 */
@Composable
fun Modifier.hoverCard(spotlight: Boolean = true, grow: Float = 1.03f, shape: Shape? = null): Modifier {
    if (isPhone) return this
    val pos = remember { mutableStateOf(Offset.Unspecified) }
    val scale = remember { Animatable(1f) }
    val glow = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val spring = motionSpatialSpring<Float>()
    val light = MaterialTheme.colorScheme.onSurface
    return this
        .pointerInput(Unit) {
            var inside = false
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    when (e.type) {
                        PointerEventType.Enter, PointerEventType.Move -> {
                            pos.value = e.changes.first().position
                            if (!inside) {
                                inside = true
                                scope.launch { scale.animateTo(grow, spring) }
                                scope.launch { glow.animateTo(1f, spring) }
                            }
                        }
                        PointerEventType.Exit -> {
                            inside = false
                            scope.launch { scale.animateTo(1f, spring) }
                            scope.launch { glow.animateTo(0f, spring) }
                        }
                        else -> {}
                    }
                }
            }
        }
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            if (shape != null && spotlight) { this.shape = shape; clip = true }
        }
        .drawWithContent {
            drawContent()
            val p = pos.value
            if (spotlight && glow.value > 0.01f && p != Offset.Unspecified) {
                val r = size.maxDimension * 0.7f
                drawRect(Brush.radialGradient(listOf(light.copy(alpha = 0.10f * glow.value), Color.Transparent), center = p, radius = r))
            }
        }
}

/** A magnetic button: it leans up to [pull] toward the mouse while the mouse is over it and settles back when it leaves. */
@Composable
fun Modifier.magnetic(pull: Float = 6f): Modifier {
    if (isPhone) return this
    val shift = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val scope = rememberCoroutineScope()
    val spring = motionSpatialSpring<Offset>()
    return this
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    when (e.type) {
                        PointerEventType.Enter, PointerEventType.Move -> {
                            val c = Offset(size.width / 2f, size.height / 2f)
                            val d = e.changes.first().position - c
                            val target = Offset(d.x / c.x.coerceAtLeast(1f), d.y / c.y.coerceAtLeast(1f)) * (pull * density)
                            scope.launch { shift.animateTo(target, spring) }
                        }
                        PointerEventType.Exit -> scope.launch { shift.animateTo(Offset.Zero, spring) }
                        else -> {}
                    }
                }
            }
        }
        .graphicsLayer {
            translationX = shift.value.x
            translationY = shift.value.y
        }
}

/** A round icon button that opens out into a pill with its [label] while the mouse is over it. On a phone it stays round. */
@Composable
fun ExpandingIconButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.primary,
    content: Color = MaterialTheme.colorScheme.onPrimary,
    icon: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val reduced = LocalReduceMotion.current
    val open = hovered && !reduced
    Surface(
        modifier.height(44.dp).widthIn(min = 44.dp).hoverable(source).clickable(onClick = onClick),
        shape = CircleShape, color = container, contentColor = content,
    ) {
        Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            icon()
            AnimatedVisibility(
                open,
                enter = expandHorizontally(motionSpatialSpring()) + fadeIn(motionEffectTween(Motion.Effects.FadeFastMs)),
                exit = shrinkHorizontally(motionSpatialSpring()) + fadeOut(motionEffectTween(Motion.Effects.FadeFastMs)),
            ) {
                Row { Spacer(Modifier.width(6.dp)); Text(label, Modifier.padding(end = 4.dp), maxLines = 1, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}
