package io.max.paperplay.ui.app

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Rewind's own background music when no song of yours plays: a slow, warm pad of five sine voices that glide from chord to chord
 * (A minor 9, F major 7, C major 7, G 6, eight seconds each), each breathing at its own slow rate, a little wider on the right.
 * Nothing is bundled; every sample is made here. It fades in over three seconds and out over one after [release].
 * Interleaved stereo 16-bit; one instance is fed by one thread, nothing is allocated while rendering.
 */
internal class AmbientPad(val rate: Int) {
    private val chords = arrayOf(
        intArrayOf(45, 52, 55, 59, 60), // A minor 9
        intArrayOf(41, 48, 52, 57, 64), // F major 7
        intArrayOf(48, 52, 55, 59, 64), // C major 7
        intArrayOf(43, 50, 55, 59, 64), // G 6
    )
    private val voices = chords[0].size
    private val freq = DoubleArray(voices) { hz(chords[0][it]) }
    private val phaseL = DoubleArray(voices)
    private val phaseR = DoubleArray(voices)
    private val lfoPhase = DoubleArray(voices) { it * 1.3 }
    private val lfoRate = DoubleArray(voices) { 0.06 + 0.023 * it }
    private val frameMs = 1000.0 / rate
    // About a second and a half to glide to the next chord's note.
    private val glide = 1.0 - exp(-1.0 / (rate * 0.5))
    private var frame = 0L
    private var level = 0.0
    private var releasing = false

    /** True once [release] was called and the fade out has ended: what is rendered after is silence. */
    var done = false
        private set

    /** Starts the fade out. */
    fun release() { releasing = true }

    /** Writes [frames] stereo frames into [out] (2 shorts per frame). */
    fun render(out: ShortArray, frames: Int) {
        val fadeIn = 1.0 / (rate * 3.0)
        val fadeOut = 1.0 / (rate * 1.0)
        for (f in 0 until frames) {
            val chord = chords[((frame * frameMs / CHORD_MS).toLong() % chords.size).toInt()]
            level = if (releasing) (level - fadeOut).coerceAtLeast(0.0) else (level + fadeIn).coerceAtMost(1.0)
            if (releasing && level == 0.0) done = true
            var l = 0.0
            var r = 0.0
            for (v in 0 until voices) {
                freq[v] += (hz(chord[v]) - freq[v]) * glide
                val breathe = 0.55 + 0.45 * sin(lfoPhase[v])
                lfoPhase[v] += 2 * PI * lfoRate[v] / rate
                // The bass voice sits a little lower so it does not boom on small speakers.
                val gain = if (v == 0) 0.7 else 1.0
                l += gain * breathe * (sin(phaseL[v]) + 0.25 * sin(2 * phaseL[v]))
                r += gain * breathe * (sin(phaseR[v]) + 0.25 * sin(2 * phaseR[v]))
                phaseL[v] = (phaseL[v] + 2 * PI * freq[v] / rate) % (2 * PI)
                phaseR[v] = (phaseR[v] + 2 * PI * freq[v] * 1.0015 / rate) % (2 * PI)
            }
            val g = VOICE_GAIN * level * level
            out[2 * f] = (l * g * Short.MAX_VALUE).toInt().toShort()
            out[2 * f + 1] = (r * g * Short.MAX_VALUE).toInt().toShort()
            frame++
        }
    }

    private fun hz(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    private companion object {
        const val CHORD_MS = 8_000.0
        // Five voices of at most 1.25 each stay under 0.9 of full scale.
        const val VOICE_GAIN = 0.14
    }
}

/** What plays behind the Rewind story: your top songs (the default), the app's own [AmbientPad], or nothing. Kept as pref `rewind_music`. */
internal enum class RewindMusic(val label: String) {
    Songs("Your top songs"), Ambient("Calm pad made by the app"), Off("No music");

    companion object {
        fun of(pref: String?) = entries.firstOrNull { it.name == pref } ?: Songs
    }
}

/** Plays [pad] until the returned function is called, which fades it out and frees the output. Starts nothing when the output cannot open. */
internal expect fun playAmbient(pad: AmbientPad): () -> Unit
