package io.max.paperplay.ui.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

internal actual fun playAmbient(pad: AmbientPad): () -> Unit {
    val track = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(pad.rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(pad.rate / 5 * 4)
            .build()
    }.onFailure { io.max.paperplay.player.PlayLog.log("rewind", "ambient: no output: ${it.message}") }.getOrNull() ?: return {}
    val chunk = ShortArray(pad.rate / 20 * 2)
    val thread = Thread({
        track.play()
        while (!pad.done) {
            pad.render(chunk, chunk.size / 2)
            if (track.write(chunk, 0, chunk.size) < 0) break
        }
        track.stop()
        track.release()
    }, "rewind-ambient").apply { isDaemon = true; start() }
    io.max.paperplay.player.PlayLog.log("rewind", "ambient: started on ${thread.name}")
    return { pad.release() }
}
