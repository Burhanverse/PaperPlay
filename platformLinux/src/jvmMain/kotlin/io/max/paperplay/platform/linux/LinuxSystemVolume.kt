package io.max.paperplay.platform.linux

import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Linux default-sink volume control using `wpctl` (PipeWire/WirePlumber) with `pactl` fallback.
 * Gracefully returns null/false if neither tool is installed or no sink is available.
 */
object LinuxSystemVolume {
    private val wpctlVolRegex = Regex("""Volume:\s*([0-9]+(?:\.[0-9]+)?)""")
    private val pactlVolRegex = Regex("""(\d+)%""")

    fun parseWpctlVolume(output: String): Float? {
        val m = wpctlVolRegex.find(output) ?: return null
        return m.groupValues[1].toFloatOrNull()?.coerceIn(0f, 1.5f)?.coerceAtMost(1f)
    }

    fun parsePactlVolume(output: String): Float? {
        val pct = pactlVolRegex.find(output)?.groupValues?.get(1)?.toFloatOrNull() ?: return null
        return (pct / 100f).coerceIn(0f, 1f)
    }

    fun getVolume(runner: (List<String>) -> String? = ::exec): Float? {
        runner(listOf("wpctl", "get-volume", "@DEFAULT_AUDIO_SINK@"))?.let { out ->
            parseWpctlVolume(out)?.let { return it }
        }
        runner(listOf("pactl", "get-sink-volume", "@DEFAULT_SINK@"))?.let { out ->
            parsePactlVolume(out)?.let { return it }
        }
        return null
    }

    fun setVolume(volume: Float, runner: (List<String>) -> Boolean = ::execOk): Boolean {
        val clamped = volume.coerceIn(0f, 1f)
        val wpVal = String.format(Locale.ROOT, "%.2f", clamped)
        if (runner(listOf("wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", wpVal))) return true
        val pct = "${kotlin.math.round(clamped * 100f).toInt()}%"
        return runner(listOf("pactl", "set-sink-volume", "@DEFAULT_SINK@", pct))
    }

    fun setMute(muted: Boolean, runner: (List<String>) -> Boolean = ::execOk): Boolean {
        val flag = if (muted) "1" else "0"
        if (runner(listOf("wpctl", "set-mute", "@DEFAULT_AUDIO_SINK@", flag))) return true
        return runner(listOf("pactl", "set-sink-mute", "@DEFAULT_SINK@", flag))
    }

    private fun exec(cmd: List<String>): String? = runCatching {
        val p = ProcessBuilder(cmd).redirectErrorStream(false).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) {
            p.destroyForcibly()
            return null
        }
        if (p.exitValue() != 0) return null
        p.inputStream.bufferedReader().readText()
    }.getOrNull()

    private fun execOk(cmd: List<String>): Boolean = runCatching {
        val p = ProcessBuilder(cmd).redirectErrorStream(false).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) {
            p.destroyForcibly()
            return false
        }
        p.exitValue() == 0
    }.getOrDefault(false)
}
