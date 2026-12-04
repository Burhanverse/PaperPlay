package io.max.paperplay.ui.app

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem

internal actual fun playAmbient(pad: AmbientPad): () -> Unit {
    val format = AudioFormat(pad.rate.toFloat(), 16, 2, true, false)
    val line = runCatching { AudioSystem.getSourceDataLine(format).apply { open(format, pad.rate / 5 * 4) } }
        .onFailure { io.max.paperplay.player.PlayLog.log("rewind", "ambient: no output: ${it.message}") }.getOrNull() ?: return {}
    val chunk = ShortArray(pad.rate / 20 * 2)
    val bytes = ByteArray(chunk.size * 2)
    val thread = Thread({
        line.start()
        while (!pad.done) {
            pad.render(chunk, chunk.size / 2)
            for (i in chunk.indices) {
                bytes[2 * i] = chunk[i].toInt().toByte()
                bytes[2 * i + 1] = (chunk[i].toInt() shr 8).toByte()
            }
            line.write(bytes, 0, bytes.size)
        }
        line.drain()
        line.close()
    }, "rewind-ambient").apply { isDaemon = true; start() }
    io.max.paperplay.player.PlayLog.log("rewind", "ambient: started on ${thread.name}")
    return { pad.release() }
}
