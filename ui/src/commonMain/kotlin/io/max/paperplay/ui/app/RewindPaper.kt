package io.max.paperplay.ui.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.graphics.shapes.Cubic
import androidx.graphics.shapes.Morph
import androidx.compose.material3.MaterialShapes
import kotlin.math.cos
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import io.max.paperplay.ui.theme.AmbientClock
import kotlin.math.sin

/** The paper backgrounds of Rewind, one look per slide. All are drawn shapes in the theme's colours; nothing holds a picture. */
internal enum class Paper { Waves, Halftone, Confetti, Grid, Folds, Grooves, Strips, Torn, Blooms, Scatter, Orbit, Pulse }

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
            Paper.Blooms -> blooms(p, clock.seconds)
            Paper.Scatter -> scatter(p, clock.seconds)
            Paper.Orbit -> orbit(p, clock.seconds)
            Paper.Pulse -> pulse(p, clock.seconds)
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

/** The Material 3 Expressive shapes the backgrounds are cut from, made once. Fixed shapes are kept as paths; blends are drawn per frame. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
private object PaperShapes {
    val bloomA by lazy { Morph(MaterialShapes.Cookie12Sided, MaterialShapes.Flower) }
    val bloomB by lazy { Morph(MaterialShapes.SoftBurst, MaterialShapes.Cookie9Sided) }
    val bloomC by lazy { Morph(MaterialShapes.Sunny, MaterialShapes.Clover8Leaf) }
    val pulse by lazy { Morph(MaterialShapes.Cookie9Sided, MaterialShapes.SoftBoom) }
    val pulseInner by lazy { Morph(MaterialShapes.Clover4Leaf, MaterialShapes.Cookie6Sided) }
    val small by lazy {
        listOf(
            MaterialShapes.Clover4Leaf, MaterialShapes.Sunny, MaterialShapes.Pill, MaterialShapes.Gem, MaterialShapes.Heart,
            MaterialShapes.Cookie6Sided, MaterialShapes.Arch, MaterialShapes.SoftBurst, MaterialShapes.Bun, MaterialShapes.Flower,
        ).map { shapePath(Morph(it, it), 0f) }
    }
}

/** 0 to 1 and back, smoothly, once every [periodS] seconds, shifted by [phase] (0 to 1). */
private fun wave(seconds: Float, periodS: Float, phase: Float = 0f) = (1f - cos(2f * kotlin.math.PI.toFloat() * (seconds / periodS + phase))) / 2f

/** Big soft shapes in two corners and two small ones, each turning slowly and blending into a sister shape and back. */
private fun DrawScope.blooms(p: PaperInk, seconds: Float) {
    val w = size.width
    val h = size.height
    drawShape(shapePath(PaperShapes.bloomA, wave(seconds, 14f)), Offset(w * 0.9f, h * 0.1f), w * 1.15f, p.tone(0.2f), seconds * 4f)
    drawShape(shapePath(PaperShapes.bloomB, wave(seconds, 17f, 0.3f)), Offset(w * 0.05f, h * 0.93f), w * 1.0f, p.tone(0.16f), -seconds * 3f)
    drawShape(shapePath(PaperShapes.bloomC, wave(seconds, 9f, 0.6f)), Offset(w * 0.16f, h * 0.24f), w * 0.26f, p.tone(0.42f), seconds * 12f)
    drawShape(shapePath(PaperShapes.bloomB, wave(seconds, 11f)), Offset(w * 0.88f, h * 0.8f), w * 0.3f, p.tone(0.36f), -seconds * 9f)
}

/** Small shapes of every kind rising slowly up the screen, each turning at its own pace, starting again at the bottom. */
private fun DrawScope.scatter(p: PaperInk, seconds: Float) {
    val w = size.width
    val h = size.height
    val shapes = PaperShapes.small
    for (i in 0 until 14) {
        val r1 = (mix(i) and 0xff) / 255f
        val r2 = ((mix(i) ushr 8) and 0xff) / 255f
        val r3 = ((mix(i) ushr 16) and 0xff) / 255f
        val side = (34f + 52f * r3).dp.toPx()
        val travel = h + side * 2
        val y = h + side - ((r2 * travel + seconds * (10f + 14f * r1).dp.toPx()) % travel)
        val x = w * (0.04f + 0.92f * frac(i * 0.6180339f)) + sin(seconds * 0.5f + i) * 8.dp.toPx()
        drawShape(shapes[i % shapes.size], Offset(x, y), side, p.tone(0.18f + 0.28f * r2), seconds * (8f + 14f * r1) * (if (i % 2 == 0) 1f else -1f) + i * 40f)
    }
}

/** Shapes riding round a large ring through the middle of the screen, each also turning on its own. */
private fun DrawScope.orbit(p: PaperInk, seconds: Float) {
    val c = Offset(size.width / 2, size.height / 2)
    val ring = size.minDimension * 0.62f
    drawCircle(p.tone(0.12f), ring, c, style = Stroke(2.dp.toPx()))
    drawCircle(p.tone(0.08f), ring * 0.62f, c, style = Stroke(2.dp.toPx()))
    val shapes = PaperShapes.small
    val n = 8
    for (i in 0 until n) {
        val outer = i % 2 == 0
        val r = if (outer) ring else ring * 0.62f
        val turn = seconds * (if (outer) 5f else -8f) + i * 360f / n
        val a = turn * kotlin.math.PI.toFloat() / 180f
        val at = c + Offset(cos(a) * r, sin(a) * r)
        val side = (if (outer) 64f else 40f).dp.toPx()
        drawShape(shapes[(i * 3) % shapes.size], at, side, p.tone(if (outer) 0.36f else 0.26f), seconds * 15f + i * 30f)
    }
}

/** One very large shape behind the words, breathing between a cookie and a soft burst, with a smaller one turning the other way inside. */
private fun DrawScope.pulse(p: PaperInk, seconds: Float) {
    val c = Offset(size.width / 2, size.height * 0.48f)
    val big = size.maxDimension * (0.92f + 0.04f * wave(seconds, 6f))
    drawShape(shapePath(PaperShapes.pulse, wave(seconds, 12f)), c, big, p.tone(0.13f), seconds * 3f)
    drawShape(shapePath(PaperShapes.pulseInner, wave(seconds, 9f, 0.5f)), c, big * 0.5f, p.tone(0.2f), -seconds * 5f)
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
 * Paper grain: fine specks, light and dark, laid over a paper and under the words. The specks are drawn once into a small tile, which is
 * laid over the screen as a repeating texture in a layer of its own: one textured rectangle that is not drawn again while the paper moves.
 * Drawing each speck as a point every frame (about 27,000 of them) more than doubled the frame time on the test renderer.
 */
@Composable
internal fun PaperGrain(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val light = scheme.onSurface.copy(alpha = 0.10f)
    val dark = scheme.scrim.copy(alpha = 0.16f)
    val density = LocalDensity.current.density
    val brush = remember(light, dark, density) { ShaderBrush(ImageShader(grainTile(light, dark, density), TileMode.Repeated, TileMode.Repeated)) }
    androidx.compose.foundation.layout.Spacer(modifier.fillMaxSize().graphicsLayer().drawBehind { drawRect(brush) })
}

/** A square of 40 by 40 cells of 3 dp, one speck of 1 dp in each, moved about inside it by a fixed hash; a third are left empty. */
private fun grainTile(light: Color, dark: Color, density: Float): ImageBitmap {
    val cell = 3f * density
    val cells = 40
    val side = kotlin.math.ceil(cell * cells).toInt()
    val lights = ArrayList<Offset>()
    val darks = ArrayList<Offset>()
    for (y in 0 until cells) for (x in 0 until cells) {
        val h = mix(y * cells + x)
        val r1 = (h and 0xff) / 255f
        val r2 = ((h ushr 8) and 0xff) / 255f
        val r3 = ((h ushr 16) and 0xff) / 255f
        if (r3 < 0.35f) continue
        val o = Offset((x + r1) * cell, (y + r2) * cell)
        if (r3 < 0.68f) lights.add(o) else darks.add(o)
    }
    val img = ImageBitmap(side, side)
    val canvas = androidx.compose.ui.graphics.Canvas(img)
    val paint = Paint().apply { strokeWidth = density; strokeCap = StrokeCap.Round }
    canvas.drawPoints(PointMode.Points, lights, paint.apply { color = light })
    canvas.drawPoints(PointMode.Points, darks, paint.apply { color = dark })
    return img
}

/** The outline of a Material shape ([RoundedPolygon], drawn from 0 to 1) or a blend between two at [progress], as a path. */
internal fun shapePath(morph: Morph, progress: Float): Path {
    val path = Path()
    morph.forEachCubic(progress) { c: Cubic ->
        if (path.isEmpty) path.moveTo(c.anchor0X, c.anchor0Y)
        path.cubicTo(c.control0X, c.control0Y, c.control1X, c.control1Y, c.anchor1X, c.anchor1Y)
    }
    path.close()
    return path
}

/** Draws [path] (a shape from 0 to 1) centred on [center], [side] wide, turned [degrees]. */
internal fun DrawScope.drawShape(path: Path, center: Offset, side: Float, color: Color, degrees: Float = 0f) {
    withTransform({
        translate(center.x - side / 2, center.y - side / 2)
        rotate(degrees, Offset(side / 2, side / 2))
        scale(side, side, Offset.Zero)
    }) { drawPath(path, color) }
}
