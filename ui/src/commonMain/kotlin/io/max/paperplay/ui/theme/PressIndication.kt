package io.max.paperplay.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import kotlinx.coroutines.launch

/**
 * Wraps the theme's ripple so every clickable shrinks a little while pressed and springs back (draw phase only, no
 * recomposition). Reduced motion keeps the plain ripple.
 */
internal class PressIndication(private val inner: IndicationNodeFactory, private val reduced: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        if (reduced) inner.create(interactionSource) else PressNode(inner.create(interactionSource), interactionSource)

    override fun equals(other: Any?) = other is PressIndication && other.inner == inner && other.reduced == reduced
    override fun hashCode() = inner.hashCode() * 31 + reduced.hashCode()
}

private class PressNode(rippleNode: DelegatableNode, private val source: InteractionSource) : DelegatingNode(), DrawModifierNode {
    private val scale = Animatable(1f)

    init { delegate(rippleNode) }

    override fun onAttach() {
        coroutineScope.launch {
            var down = 0
            source.interactions.collect {
                when (it) {
                    is PressInteraction.Press -> down++
                    is PressInteraction.Release, is PressInteraction.Cancel -> down = (down - 1).coerceAtLeast(0)
                    else -> return@collect
                }
                launch { scale.animateTo(if (down > 0) PressedScale else 1f, motionSpringSpec) }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val s = scale.value
        if (s == 1f) drawContent() else scale(s, s) { this@draw.drawContent() }
    }

    private companion object {
        const val PressedScale = 0.97f
        // @MotionRawAllowed
        val motionSpringSpec = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.7f, stiffness = 700f)
    }
}

internal fun Indication.withPressScale(reduced: Boolean): Indication =
    if (this is IndicationNodeFactory) PressIndication(this, reduced) else this
