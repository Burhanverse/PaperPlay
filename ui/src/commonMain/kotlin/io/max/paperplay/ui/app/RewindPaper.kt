package io.max.paperplay.ui.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import io.max.paperplay.ui.theme.AmbientClock
import kotlin.math.sin

/** The paper backgrounds of Rewind, one look per slide. All are drawn shapes in the theme's colours; nothing holds a picture. */
internal enum class Paper { Waves, Halftone, Confetti, Grid, Folds, Grooves, Strips, Torn }

/**
 * Draws [paper] over the theme's surface in the slide's [accent]. Movement comes from the app's ambient [clock], read only while
 * drawing, so it stops off screen, in the background and with Reduce motion on.
 */
@Composable
internal fun PaperBackdrop(paper: Paper, accent: Color, clock: AmbientClock) {
    val scheme = MaterialTheme.colorScheme
    val base = scheme.surface
    val shade = scheme.scrim
    val ink by animateColorAsState(accent, io.max.paperplay.ui.theme.motionEffectTween(900))
    Canvas(Modifier.fillMaxSize()) {
        drawRect(base)
        val p = PaperInk(base, ink, shade)
        when (paper) {
            Paper.Waves -> waves(p, clock.pingPong(18_000))
            Paper.Halftone -> halftone(p, clock.pingPong(16_000))
            Paper.Confetti -> confetti(p, clock.seconds)
            Paper.Grid -> grid(p, clock.pingPong(14_000))
            Paper.Folds -> folds(p, clock.pingPong(12_000))
            Paper.Grooves -> grooves(p, clock.phase(8_000))
            Paper.Strips -> strips(p, clock.pingPong(16_000))
            Paper.Torn -> torn(p, clock.pingPong(10_000))
        }
    }
}

/** The colours a paper is cut from: the surface, the slide's ink, and the shadow under a sheet. */
private class PaperInk(val base: Color, val ink: Color, val shade: Color) {
    fun tone(f: Float) = lerp(base, ink, f)
}

/** A sheet with a soft shadow along its edge, lifted by [lift] pixels (negative: the shadow falls upwards). */
private fun DrawScope.sheet(path: Path, color: Color, p: PaperInk, lift: Float) {
    translate(top = lift) { drawPath(path, p.shade.copy(alpha = 0.18f)) }
    drawPath(path, color)
}

/** Three wavy sheets from the bottom and one folding in from the top corner. */
private fun DrawScope.waves(p: PaperInk, drift: Float) {
    val w = size.width
    val h = size.height
    val lift = 5.dp.toPx()
    val corner = Path().apply {
        moveTo(w * (0.45f + 0.05f * drift), 0f)
        cubicTo(w * 0.62f, h * 0.07f, w * 0.82f, h * 0.02f, w, h * (0.16f + 0.02f * drift))
        lineTo(w, 0f)
        close()
    }
    sheet(corner, p.tone(0.45f), p, lift)
    for (k in 0..2) {
        val top = h * (0.78f + k * 0.06f)
        val amp = h * 0.025f
        val step = w * (0.42f - k * 0.06f)
        val shift = (drift * 2f - 1f) * w * 0.08f * (if (k % 2 == 0) 1f else -1f)
        val path = Path().apply {
            var x = -w * 0.3f + shift
            moveTo(x, top)
            var up = k % 2 == 0
            while (x < w * 1.3f) {
                val y = top + if (up) -amp else amp
                cubicTo(x + step * 0.3f, y, x + step * 0.7f, y, x + step, top)
                x += step
                up = !up
            }
            lineTo(w * 1.3f, h)
            lineTo(-w * 0.3f, h)
            close()
        }
        sheet(path, p.tone(0.22f + k * 0.16f), p, -lift)
    }
}

/**
 * A halftone print: a grid of ink dots that are large in two opposite corners and shrink to nothing towards the middle, where the words
 * are. The corners drift slowly, so the dots swell and fade like ink spreading.
 */
private fun DrawScope.halftone(p: PaperInk, drift: Float) {
    val w = size.width
    val h = size.height
    val cell = 16.dp.toPx()
    val a = Offset(w * (0.95f - 0.15f * drift), h * (0.02f + 0.06f * drift))
    val b = Offset(w * (0.05f + 0.15f * drift), h * (0.98f - 0.06f * drift))
    val reach = size.maxDimension * 0.55f
    val color = p.tone(0.38f)
    var y = cell / 2
    while (y < h) {
        var x = cell / 2
        while (x < w) {
            val o = Offset(x, y)
            val near = maxOf(1f - (o - a).getDistance() / reach, 1f - (o - b).getDistance() / reach)
            if (near > 0.05f) drawCircle(color, cell * 0.46f * near * near, o)
            x += cell
        }
        y += cell
    }
}

/** Paper bits drifting down slowly and swaying: squares and dots at set places, each at its own speed, starting again at the top. */
private fun DrawScope.confetti(p: PaperInk, seconds: Float) {
    val w = size.width
    val h = size.height
    for (i in 0 until 34) {
        // Fixed per piece: where across, how fast, how big, which tone. A cheap hash keeps it the same every frame.
        val r1 = frac(i * 0.6180339f)
        val r2 = frac(i * 0.7548776f + 0.3f)
        val r3 = frac(i * 0.5698403f + 0.7f)
        val speed = 8f + 16f * r2
        val y = ((r3 * h + seconds * speed.dp.toPx()) % (h + 40f)) - 20f
        val x = r1 * w + sin(seconds * 0.6f + i) * 10.dp.toPx()
        val s = (6f + 10f * r3).dp.toPx()
        val color = p.tone(0.25f + 0.45f * r2)
        if (i % 3 == 0) drawCircle(color, s / 2, Offset(x, y))
        // Paper sways as it falls; it does not spin.
        else rotate(sin(seconds * 0.7f + i) * 28f + i * 37f, Offset(x, y)) {
            drawRect(color, Offset(x - s / 2, y - s / 3), Size(s, s * 0.66f))
        }
    }
}

/** Squared paper with a sheet torn across the bottom that rises and falls a little. */
private fun DrawScope.grid(p: PaperInk, drift: Float) {
    val step = 24.dp.toPx()
    val line = p.tone(0.18f)
    var x = (drift * step) % step
    while (x < size.width) { drawLine(line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx()); x += step }
    var y = 0f
    while (y < size.height) { drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()); y += step }
    val top = size.height * (0.86f - 0.02f * drift)
    sheet(tornEdge(top, up = true), p.tone(0.4f), p, -5.dp.toPx())
}

/** Big folded facets in three tones, like a sheet folded into points; the folds breathe in and out. */
private fun DrawScope.folds(p: PaperInk, drift: Float) {
    val w = size.width
    val h = size.height
    val m = Offset(w * (0.55f + 0.05f * drift), h * (0.42f - 0.04f * drift))
    fun tri(a: Offset, b: Offset, color: Color) {
        drawPath(Path().apply { moveTo(m.x, m.y); lineTo(a.x, a.y); lineTo(b.x, b.y); close() }, color)
    }
    tri(Offset(0f, 0f), Offset(w, 0f), p.tone(0.10f))
    tri(Offset(w, 0f), Offset(w, h), p.tone(0.22f))
    tri(Offset(w, h), Offset(0f, h), p.tone(0.32f))
    tri(Offset(0f, h), Offset(0f, 0f), p.tone(0.16f))
    for (corner in listOf(Offset(0f, 0f), Offset(w, 0f), Offset(w, h), Offset(0f, h))) drawLine(p.shade.copy(alpha = 0.15f), m, corner, 2.dp.toPx())
}

/** A record seen from above in a corner: grooves in rings and a shine that turns with it. */
private fun DrawScope.grooves(p: PaperInk, turn: Float) {
    val c = Offset(size.width * 0.95f, size.height * 0.92f)
    val outer = size.maxDimension * 0.75f
    drawCircle(p.tone(0.22f), outer, c)
    var r = outer
    var k = 0
    while (r > outer * 0.25f) {
        drawCircle(p.tone(if (k % 2 == 0) 0.30f else 0.18f), r, c, style = Stroke(2.dp.toPx()))
        r -= 9.dp.toPx()
        k++
    }
    drawArc(p.ink.copy(alpha = 0.22f), turn * 360f, 24f, true, c - Offset(outer, outer), Size(outer * 2, outer * 2))
    drawArc(p.ink.copy(alpha = 0.22f), turn * 360f + 180f, 24f, true, c - Offset(outer, outer), Size(outer * 2, outer * 2))
    drawCircle(p.tone(0.55f), outer * 0.22f, c)
    drawCircle(p.base, 6.dp.toPx(), c)
}

/** Strips of paper laid across the screen on a slant, sliding a little along their length. */
private fun DrawScope.strips(p: PaperInk, drift: Float) {
    val w = size.width
    val h = size.height
    val band = h * 0.09f
    rotate(-18f, Offset(w / 2, h / 2)) {
        for (k in 0..3) {
            val y = h * (0.1f + k * 0.27f)
            val shift = (drift * 2f - 1f) * w * 0.1f * (if (k % 2 == 0) 1f else -1f)
            val path = Path().apply { addRect(androidx.compose.ui.geometry.Rect(-w + shift, y, w * 2 + shift, y + band * (1f + 0.3f * (k % 2)))) }
            sheet(path, p.tone(0.18f + 0.1f * k), p, 5.dp.toPx())
        }
    }
}

/** Two torn sheets, one hanging from the top and one rising from the bottom, drifting towards each other and back. */
private fun DrawScope.torn(p: PaperInk, drift: Float) {
    sheet(tornEdge(size.height * (0.12f + 0.03f * drift), up = false), p.tone(0.34f), p, 5.dp.toPx())
    sheet(tornEdge(size.height * (0.88f - 0.03f * drift), up = true), p.tone(0.26f), p, -5.dp.toPx())
}

/** A sheet with a ragged edge at [edge]: covering below it when [up], above it otherwise. The rag is the same every frame. */
private fun DrawScope.tornEdge(edge: Float, up: Boolean): Path = Path().apply {
    val w = size.width
    val step = 14.dp.toPx()
    val far = if (up) size.height else 0f
    moveTo(0f, far)
    lineTo(0f, edge)
    var x = 0f
    var i = 0
    while (x < w) {
        x += step
        lineTo(x, edge + (frac(i * 0.7548776f) - 0.5f) * 12.dp.toPx())
        i++
    }
    lineTo(w, far)
    close()
}

/** An integer hash that scatters neighbouring numbers, so the grain shows no rows or stripes. */
private fun mix(i: Int): Int {
    var x = i * -0x61c88647
    x = x xor (x ushr 15)
    x *= 0x2c1b3c6d
    x = x xor (x ushr 12)
    return x
}

private fun frac(x: Float) = x - kotlin.math.floor(x)

/**
 * Paper grain: fine specks, light and dark, laid over a paper and under the words. It is still (paper does not flicker), so it costs
 * two draw calls and nothing in between; the specks are worked out once per size.
 */
@Composable
internal fun PaperGrain(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val light = scheme.onSurface.copy(alpha = 0.10f)
    val dark = scheme.scrim.copy(alpha = 0.16f)
    androidx.compose.foundation.layout.Spacer(
        modifier.fillMaxSize().drawWithCache {
            val (lights, darks) = grainFor(size, 3.dp.toPx())
            val dot = 1.dp.toPx()
            onDrawBehind {
                drawPoints(lights, PointMode.Points, light, dot, StrokeCap.Round)
                drawPoints(darks, PointMode.Points, dark, dot, StrokeCap.Round)
            }
        },
    )
}

/** One speck in each [cell], moved about inside it by a fixed hash, half light and half dark; the same size gives the same grain. */
private fun grainFor(size: Size, cell: Float): Pair<List<Offset>, List<Offset>> {
    val light = ArrayList<Offset>()
    val dark = ArrayList<Offset>()
    val cols = (size.width / cell).toInt() + 1
    val rows = (size.height / cell).toInt() + 1
    for (y in 0 until rows) for (x in 0 until cols) {
        val i = y * cols + x
        val h = mix(i)
        val r1 = (h and 0xff) / 255f
        val r2 = ((h ushr 8) and 0xff) / 255f
        val r3 = ((h ushr 16) and 0xff) / 255f
        if (r3 < 0.35f) continue
        val o = Offset((x + r1) * cell, (y + r2) * cell)
        if (r3 < 0.68f) light.add(o) else dark.add(o)
    }
    return light to dark
}
