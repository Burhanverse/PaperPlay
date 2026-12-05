package io.max.paperplay.player

import com.sun.jna.Pointer
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.callback.AudioCallbackAdapter
import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** One libvlc for every visualizer decoder: loading it takes seconds, which is what made the first song after a start show nothing. */
internal object SharedVlc {
    val factory: MediaPlayerFactory by lazy { VlcLoader.factory(arrayOf("--no-video", "--aout=amem", *VlcLoader.init().toTypedArray())) }
    /** Loads it ahead of time, off the caller's thread. */
    fun warm() { runCatching { factory } }
}

/**
 * Parallel silent decoder that feeds [AudioTap] on desktop (`MpvPlayerEngine` and `JvmPlayerEngine`)
 * synchronized to the main player's audible playback position.
 *
 * Only runs while playback is active and [AudioTap.wanted] is true, so CPU cost is zero when Standby is closed.
 * Does not touch speaker output or interfere with WASAPI exclusive bit-perfect playback.
 */
internal class DesktopAudioTapFeeder(
    private val sourceTag: String,
    /** The finished file behind a stream URL, so the decoder reads the disk and does not compete with the player for the download. */
    private val localFor: (String) -> String? = { null },
) {
    private val worker = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "desktop-tap-feeder").apply { isDaemon = true }
    }

    @Volatile private var released = false
    @Volatile private var trackMrl: String? = null
    @Volatile private var playing = false
    @Volatile private var mainPosMs = 0L
    @Volatile private var mainPosWallNs = 0L
    @Volatile private var speed = 1f
    @Volatile private var outputDelayMs = 0L

    init {
        // A while after the start, so it does not compete with the window opening.
        worker.schedule({ SharedVlc.warm() }, 12, TimeUnit.SECONDS)
    }

    private var tickTask: ScheduledFuture<*>? = null
    private var shadow: ShadowDecoder? = null
    private var shadowMrl: String? = null
    private var shadowPlaying = false
    private var lastSyncCheckNs = 0L
    private var lastShadowSeekNs = 0L
    /** How long the decoder takes to deliver after a jump (a streamed song takes seconds): jumps land this far ahead, so the sound arrives on time. */
    private var seekLeadMs = 0L
    private var lastStatsNs = 0L

    fun onTrack(mrl: String?) {
        if (released) return
        val normalized = mrl?.takeIf { it.isNotBlank() }
        if (normalized == trackMrl) return
        trackMrl = normalized
        seekLeadMs = 0L
        mainPosMs = 0L
        mainPosWallNs = System.nanoTime()
        AudioTap.reset()
        worker.execute {
            if (released) return@execute
            stopShadow()
            ensureTicking()
        }
    }

    fun onPlaying(isPlaying: Boolean, positionMs: Long, currentSpeed: Float, delayMs: Long = 0L) {
        if (released) return
        val now = System.nanoTime()
        playing = isPlaying
        mainPosMs = positionMs.coerceAtLeast(0L)
        mainPosWallNs = now
        speed = currentSpeed.coerceIn(0.25f, 4f)
        outputDelayMs = delayMs.coerceIn(-500L, 2000L)
        if (isPlaying) {
            AudioTap.setSpeed(speed)
            AudioTap.updatePlaybackClock(audiblePosUs(now), speed, now)
        } else {
            AudioTap.onPause()
        }
        worker.execute {
            if (released) return@execute
            evaluateState()
            ensureTicking()
        }
    }

    fun onPosition(positionMs: Long, currentSpeed: Float, delayMs: Long = 0L) {
        if (released) return
        val now = System.nanoTime()
        mainPosMs = positionMs.coerceAtLeast(0L)
        mainPosWallNs = now
        speed = currentSpeed.coerceIn(0.25f, 4f)
        outputDelayMs = delayMs.coerceIn(-500L, 2000L)
        if (playing) {
            AudioTap.updatePlaybackClock(audiblePosUs(now), speed, now)
        }
    }

    fun onSeek(positionMs: Long) {
        if (released) return
        val now = System.nanoTime()
        val safePos = positionMs.coerceAtLeast(0L)
        mainPosMs = safePos
        mainPosWallNs = now
        AudioTap.reset()
        if (playing) {
            AudioTap.updatePlaybackClock(audiblePosUs(now), speed, now)
        }
        worker.execute {
            if (released) return@execute
            shadow?.seek(safePos + seekLeadMs)
        }
    }

    fun onSpeed(newSpeed: Float) {
        if (released) return
        speed = newSpeed.coerceIn(0.25f, 4f)
        AudioTap.setSpeed(speed)
        worker.execute {
            if (released) return@execute
            shadow?.setRate(speed)
        }
    }

    fun onPause() {
        if (released) return
        playing = false
        AudioTap.onPause()
        worker.execute {
            if (released) return@execute
            shadow?.pause()
            shadowPlaying = false
        }
    }

    fun onStop() {
        if (released) return
        playing = false
        trackMrl = null
        AudioTap.reset()
        worker.execute {
            if (released) return@execute
            stopShadow()
            stopTicking()
        }
    }

    fun release() {
        if (released) return
        released = true
        playing = false
        trackMrl = null
        val done = java.util.concurrent.CountDownLatch(1)
        try {
            worker.execute {
                try {
                    stopTicking()
                    stopShadow()
                } finally {
                    done.countDown()
                }
            }
            done.await(2, TimeUnit.SECONDS)
        } catch (_: Throwable) {
        } finally {
            worker.shutdownNow()
        }
    }

    private fun audiblePosUs(nowNs: Long): Long {
        val elapsedMs = if (playing && mainPosWallNs > 0L) {
            ((nowNs - mainPosWallNs) / 1_000_000.0 * speed).toLong()
        } else 0L
        val posMs = (mainPosMs + elapsedMs - outputDelayMs).coerceAtLeast(0L)
        return posMs * 1_000L
    }

    private fun estimatedMainPosMs(nowNs: Long): Long {
        val elapsedMs = if (playing && mainPosWallNs > 0L) {
            ((nowNs - mainPosWallNs) / 1_000_000.0 * speed).toLong()
        } else 0L
        return (mainPosMs + elapsedMs).coerceAtLeast(0L)
    }

    private fun ensureTicking() {
        if (released) return
        if (trackMrl != null && playing) {
            if (tickTask == null || tickTask?.isDone == true) {
                tickTask = worker.scheduleAtFixedRate(
                    { runCatching { evaluateState() } },
                    100L,
                    150L,
                    TimeUnit.MILLISECONDS,
                )
            }
        } else {
            stopTicking()
        }
    }

    private fun stopTicking() {
        tickTask?.cancel(false)
        tickTask = null
    }

    private fun evaluateState() {
        if (released) return
        val mrl = trackMrl
        val want = playing && mrl != null && AudioTap.wanted
        if (!want) {
            if (shadowPlaying) {
                shadow?.pause()
                shadowPlaying = false
            }
            return
        }

        val now = System.nanoTime()
        AudioTap.updatePlaybackClock(audiblePosUs(now), speed, now)

        val targetMrl = mrl!!
        if (shadow == null || shadowMrl != targetMrl) {
            stopShadow()
            val readFrom = runCatching { localFor(targetMrl) }.getOrNull()?.takeIf { java.io.File(it).isFile } ?: targetMrl
            shadow = createShadowDecoder(readFrom)
            // The first decoder of a run takes seconds to load libvlc: the song has moved on by then, so it starts from where it is now.
            val ready = System.nanoTime()
            PlayLog.log("tap", "visualizer decoder ${shadow?.javaClass?.simpleName ?: "none"} ready after ${(ready - now) / 1_000_000} ms, ${if (readFrom == targetMrl) "from the stream" else "from the file"}")
            shadowMrl = targetMrl
            shadow?.start(estimatedMainPosMs(ready) + seekLeadMs, speed)
            shadowPlaying = true
            lastSyncCheckNs = ready
            lastShadowSeekNs = ready
            return
        }

        val s = shadow ?: return
        if (!shadowPlaying) {
            s.resume(estimatedMainPosMs(now) + seekLeadMs, speed)
            shadowPlaying = true
            lastSyncCheckNs = now
            return
        }

        s.poll()
        if (now - lastStatsNs > 5_000_000_000L) {
            lastStatsNs = now
            PlayLog.log("tap", "visualizer: pushes=${AudioTap.pushSampleCount} wanted=${AudioTap.wanted} flowing=${s.flowing()} decoderAt=${s.currentPositionMs()} mainAt=${estimatedMainPosMs(now)} lead=$seekLeadMs")
        }

        if (now - lastSyncCheckNs >= 350_000_000L) {
            lastSyncCheckNs = now
            val expectedMs = estimatedMainPosMs(now)
            val actualMs = s.currentPositionMs()
            // A jump empties the decoder until the sound arrives again, so nothing is judged before it flows (or for six seconds). A late
            // decoder is sent ahead by how late it was: a streamed song takes seconds to answer a jump, and without this it stayed behind.
            val err = actualMs - expectedMs
            // A decoder reading a file runs a little ahead of the song (it fills its own buffer); each sample carries its own time, so ahead is
            // harmless. Only a decoder that is behind, or far ahead, is sent to the right place, and not twice within a second and a half.
            val off = err < -250L || err > 2_000L
            if (actualMs >= 0L && off && now - lastShadowSeekNs > 1_500_000_000L && (s.flowing() || now - lastShadowSeekNs > 6_000_000_000L)) {
                seekLeadMs = (seekLeadMs - err).coerceIn(0L, 2_500L)
                PlayLog.log("tap", "visualizer decoder is $err ms off, jumping ahead by $seekLeadMs ms")
                lastShadowSeekNs = now
                s.seek(expectedMs + seekLeadMs)
            }
        }
    }

    private fun stopShadow() {
        shadow?.release()
        shadow = null
        shadowMrl = null
        shadowPlaying = false
    }

    private fun createShadowDecoder(mrl: String): ShadowDecoder? {
        return try {
            VlcAmemShadow(mrl, sourceTag)
        } catch (_: Throwable) {
            WavShadow.openOrNull(mrl, sourceTag)
        }
    }

    private interface ShadowDecoder {
        fun start(startPosMs: Long, speed: Float)
        fun pause()
        fun resume(posMs: Long, speed: Float)
        fun seek(posMs: Long)
        fun setRate(speed: Float)
        fun currentPositionMs(): Long
        fun poll() {}
        /** True once the decoder has delivered sound since it last started or jumped. */
        fun flowing(): Boolean = true
        fun release()
    }

    /** Silent libvlc `amem` shadow decoder (44.1 kHz mono S16N). */
    private class VlcAmemShadow(
        private val mrl: String,
        private val sourceTag: String,
    ) : ShadowDecoder {
        private val mp: MediaPlayer
        private var scratch = ShortArray(4096)
        @Volatile private var anchorPosMs = 0L
        @Volatile private var samplesSinceAnchor = 0L
        @Volatile private var paused = false

        init {
            mp = SharedVlc.factory.mediaPlayers().newMediaPlayer()
            mp.audio().callback(
                "S16N",
                SAMPLE_RATE,
                1,
                object : AudioCallbackAdapter() {
                    override fun play(mediaPlayer: MediaPlayer, samples: Pointer, sampleCount: Int, pts: Long) {
                        if (paused || sampleCount <= 0 || !AudioTap.wanted) return
                        if (sampleCount > scratch.size) {
                            scratch = ShortArray(sampleCount)
                        }
                        samples.read(0, scratch, 0, sampleCount)
                        val ptsUs = (anchorPosMs.coerceAtLeast(0L) * 1_000L) +
                            (samplesSinceAnchor * 1_000_000L) / SAMPLE_RATE
                        AudioTap.pushMonoInt16(SAMPLE_RATE, scratch, sampleCount, ptsUs, sourceTag)
                        samplesSinceAnchor += sampleCount
                    }

                    override fun flush(mediaPlayer: MediaPlayer, pts: Long) {
                        samplesSinceAnchor = 0L
                    }
                },
            )
        }

        override fun start(startPosMs: Long, speed: Float) {
            paused = false
            anchorPosMs = startPosMs.coerceAtLeast(0L)
            samplesSinceAnchor = 0L
            mp.media().play(mrl, ":network-caching=150", ":file-caching=150")
            if (speed != 1f) mp.controls().setRate(speed)
            if (startPosMs > 100L) mp.controls().setTime(startPosMs)
        }

        override fun pause() {
            paused = true
            runCatching { mp.controls().setPause(true) }
        }

        override fun resume(posMs: Long, speed: Float) {
            paused = false
            anchorPosMs = posMs.coerceAtLeast(0L)
            samplesSinceAnchor = 0L
            runCatching {
                mp.controls().setRate(speed)
                mp.controls().setPause(false)
                mp.controls().setTime(posMs)
            }
        }

        override fun seek(posMs: Long) {
            anchorPosMs = posMs.coerceAtLeast(0L)
            samplesSinceAnchor = 0L
            runCatching { mp.controls().setTime(posMs) }
        }

        override fun setRate(speed: Float) {
            runCatching { mp.controls().setRate(speed) }
        }

        override fun currentPositionMs(): Long =
            anchorPosMs + (samplesSinceAnchor * 1_000L) / SAMPLE_RATE

        override fun flowing() = samplesSinceAnchor > 0L

        override fun release() {
            paused = true
            runCatching { mp.controls().stop() }
            runCatching { mp.release() }
        }

        private companion object {
            const val SAMPLE_RATE = 44100
        }
    }

    /** Clean-room local PCM WAV shadow decoder fallback when libvlc is unavailable. */
    private class WavShadow private constructor(
        private val raf: RandomAccessFile,
        private val dataOffset: Long,
        private val dataBytes: Long,
        private val sampleRate: Int,
        private val channels: Int,
        private val bitsPerSample: Int,
        private val isFloat: Boolean,
        private val sourceTag: String,
    ) : ShadowDecoder {
        private val frameBytes = (bitsPerSample / 8) * channels
        private val totalFrames = dataBytes / frameBytes
        private val buf = ByteArray(4096 * frameBytes.coerceAtLeast(4))
        private val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        private var currentFrame = 0L
        private var lastPollNs = 0L
        private var speed = 1f
        private var paused = false

        override fun start(startPosMs: Long, speed: Float) {
            this.speed = speed
            paused = false
            lastPollNs = System.nanoTime()
            seek(startPosMs)
        }

        override fun pause() {
            paused = true
        }

        override fun resume(posMs: Long, speed: Float) {
            this.speed = speed
            paused = false
            lastPollNs = System.nanoTime()
            seek(posMs)
        }

        override fun seek(posMs: Long) {
            currentFrame = ((posMs.coerceAtLeast(0L) * sampleRate) / 1000L).coerceIn(0L, totalFrames)
            lastPollNs = System.nanoTime()
        }

        override fun setRate(speed: Float) {
            this.speed = speed
        }

        override fun currentPositionMs(): Long = (currentFrame * 1000L) / sampleRate

        override fun poll() {
            if (paused || !AudioTap.wanted || currentFrame >= totalFrames) return
            val now = System.nanoTime()
            val dtSec = ((now - lastPollNs) / 1e9).coerceIn(0.005, 0.25)
            lastPollNs = now
            val wantFrames = ((dtSec * sampleRate * speed).toLong()).coerceIn(1L, 4096L)
            val availFrames = (totalFrames - currentFrame).coerceAtMost(wantFrames).toInt()
            if (availFrames <= 0) return

            val bytePos = dataOffset + currentFrame * frameBytes
            val toRead = minOf(availFrames * frameBytes, buf.size)
            raf.seek(bytePos)
            val read = raf.read(buf, 0, toRead)
            if (read < frameBytes) return
            val readFrames = read / frameBytes
            bb.limit(readFrames * frameBytes).position(0)
            val pcmKind = when {
                isFloat -> PcmTapReader.PCM_FLOAT
                bitsPerSample == 16 -> PcmTapReader.PCM_16
                bitsPerSample == 24 -> PcmTapReader.PCM_24
                else -> PcmTapReader.PCM_32
            }
            val ptsUs = (currentFrame * 1_000_000L) / sampleRate
            PcmTapReader.feedPcmSlice(bb, 0, readFrames * frameBytes, sampleRate, channels, pcmKind, ptsUs, sourceTag)
            currentFrame += readFrames
        }

        override fun release() {
            runCatching { raf.close() }
        }

        companion object {
            fun openOrNull(mrl: String, sourceTag: String): WavShadow? {
                val file = runCatching {
                    if (mrl.startsWith("file:", ignoreCase = true)) File(URI(mrl)) else File(mrl)
                }.getOrNull() ?: return null
                if (!file.isFile) return null
                val raf = runCatching { RandomAccessFile(file, "r") }.getOrNull() ?: return null
                return try {
                    val hdr = ByteArray(12)
                    if (raf.read(hdr) != 12) { raf.close(); return null }
                    if (String(hdr, 0, 4) != "RIFF" || String(hdr, 8, 4) != "WAVE") { raf.close(); return null }
                    var fmtTag = 1
                    var ch = 2
                    var rate = 44100
                    var bits = 16
                    var dataOffset = -1L
                    var dataSize = 0L
                    val chunkHdr = ByteArray(8)
                    val chBb = ByteBuffer.wrap(chunkHdr).order(ByteOrder.LITTLE_ENDIAN)
                    while (raf.filePointer + 8 <= raf.length()) {
                        if (raf.read(chunkHdr) != 8) break
                        val id = String(chunkHdr, 0, 4)
                        val size = chBb.getInt(4).toLong() and 0xFFFFFFFFL
                        if (id == "fmt " && size >= 16) {
                            val fmt = ByteArray(16)
                            raf.readFully(fmt)
                            val fb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                            fmtTag = fb.getShort(0).toInt() and 0xFFFF
                            ch = fb.getShort(2).toInt() and 0xFFFF
                            rate = fb.getInt(4)
                            bits = fb.getShort(14).toInt() and 0xFFFF
                            if (size > 16) raf.seek(raf.filePointer + size - 16)
                        } else if (id == "data") {
                            dataOffset = raf.filePointer
                            dataSize = minOf(size, raf.length() - dataOffset)
                            break
                        } else {
                            raf.seek(raf.filePointer + size + (size and 1L))
                        }
                    }
                    if (dataOffset < 0 || rate <= 0 || ch <= 0 || (fmtTag != 1 && fmtTag != 3)) {
                        raf.close()
                        return null
                    }
                    WavShadow(raf, dataOffset, dataSize, rate, ch, bits, fmtTag == 3, sourceTag)
                } catch (_: Throwable) {
                    runCatching { raf.close() }
                    null
                }
            }
        }
    }
}
