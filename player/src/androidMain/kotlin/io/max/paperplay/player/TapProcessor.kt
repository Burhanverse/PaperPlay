package io.max.paperplay.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.common.MimeTypes
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Whether a player's sound is the one the app shows (engine status, stats, the visualizer) or belongs to the other player of a
 * crossfade: the next song while it opens, or the old song while it fades out. One per player; the roles swap with the players.
 */
internal class SinkRole(tail: Boolean = false) {
    @Volatile var tail = tail
        private set
    // What this player's sink last set, so it becomes the shared status when this player becomes the one heard.
    @Volatile var engineActive = false
    @Volatile var engineIn: String? = null
    @Volatile var engineOut: String? = null
    @Volatile var handlesTap = false
    /** Makes this player's USB sink the one the USB code drives; set by [TapRenderersFactory] when it built one. */
    @Volatile var makeUsbCurrent: (() -> Unit)? = null

    fun becomeTail() { tail = true }

    /** This player is now the one heard and shown. */
    fun becomeMain() {
        tail = false
        PlaybackCore.engineActive = engineActive
        PlaybackCore.engineIn = engineIn
        PlaybackCore.engineOut = engineOut
        PlaybackCore.engineSinkHandlesTap = handlesTap
        makeUsbCurrent?.invoke()
        AudioTap.reset()
    }
}

/**
 * Wraps the real sink: converts PCM to float, runs the Rust equalizer ([PlaybackCore.eqGains]) and hands float on.
 * A sink wrapper rather than an AudioProcessor, because Media3 1.11 never configured a custom processor here.
 */
@OptIn(UnstableApi::class)
internal class EngineAudioSink(
    sink: AudioSink,
    private val forceInactive: Boolean = false,
    /** While [SinkRole.tail], the same sound, but the shared status, stats and the visualizer are left to the other player. */
    private val role: SinkRole = SinkRole(),
) : ForwardingAudioSink(sink) {
    private val tail: Boolean get() = role.tail
    private var handle = 0L
    private var active = false
    private var enc = C.ENCODING_INVALID
    private var channels = 2
    private var rate = 44100
    private var applied: List<Float>? = null
    private var appliedBass = 0f
    private var appliedExact = false
    private var appliedDry = false
    private var appliedWidth = 1f
    private var appliedCorrection: FloatArray? = null
    private var appliedOptions = 0
    private var appliedPeq: ParametricEqProfile? = null
    private var appliedPeqOn = false
    private var pending: ByteBuffer? = null
    private var out: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    private var calls = 0
    private var playbackSpeed = 1f
    private var lastPtsUs = C.TIME_UNSET
    private var lastPtsConsumedBytes = 0

    private fun pcmKindFor(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT -> PcmTapReader.PCM_16
        C.ENCODING_PCM_24BIT -> PcmTapReader.PCM_24
        C.ENCODING_PCM_32BIT -> PcmTapReader.PCM_32
        C.ENCODING_PCM_FLOAT -> PcmTapReader.PCM_FLOAT
        else -> -1
    }

    private fun slicePtsUs(presentationTimeUs: Long, stepBytes: Int, consumedNow: Int): Long {
        if (presentationTimeUs == C.TIME_UNSET || presentationTimeUs < 0L || rate <= 0 || channels <= 0) return -1L
        if (presentationTimeUs != lastPtsUs) {
            lastPtsUs = presentationTimeUs
            lastPtsConsumedBytes = 0
        }
        val frameBytes = stepBytes * channels
        val baseFrames = if (frameBytes > 0) lastPtsConsumedBytes / frameBytes else 0
        lastPtsConsumedBytes += consumedNow
        return presentationTimeUs + (baseFrames.toLong() * 1_000_000L) / rate
    }

    override fun configure(config: AudioSink.AudioSinkConfig) {
        freeEngine()
        role.handlesTap = true
        if (!tail) PlaybackCore.engineSinkHandlesTap = true
        lastPtsUs = C.TIME_UNSET
        lastPtsConsumedBytes = 0
        val f = config.format
        val e = f.pcmEncoding
        val disabledByDevOption = forceInactive || PlaybackCore.sinkChainMode.isNoDsp
        active = !disabledByDevOption && !PlaybackCore.usbActive && !PlaybackCore.usbExclusiveMode &&
            EngineNative.available && f.sampleMimeType == MimeTypes.AUDIO_RAW &&
            (e == C.ENCODING_PCM_16BIT || e == C.ENCODING_PCM_24BIT || e == C.ENCODING_PCM_32BIT || e == C.ENCODING_PCM_FLOAT)
        role.engineActive = active
        role.engineIn = if (active) "${when (f.pcmEncoding) { C.ENCODING_PCM_16BIT -> "16-bit"; C.ENCODING_PCM_24BIT -> "24-bit"; C.ENCODING_PCM_32BIT -> "32-bit"; else -> "32-bit float" }} PCM, ${f.sampleRate} Hz" else null
        role.engineOut = if (active) "32-bit float, ${f.sampleRate} Hz, ${f.channelCount} ch" else null
        if (!tail) {
            PlaybackCore.engineActive = active
            PlaybackCore.engineIn = role.engineIn
            PlaybackCore.engineOut = role.engineOut
        }
        // Set before the pass-through return too: the visualizer reads the audio on that path as well.
        enc = e
        channels = f.channelCount
        rate = f.sampleRate
        if (!active) { super.configure(config); return }
        handle = EngineNative.create(f.sampleRate, f.channelCount)
        applied = null
        appliedBass = 0f
        appliedExact = false
        appliedDry = false
        appliedWidth = 1f
        appliedCorrection = null
        appliedOptions = 0
        appliedPeq = null
        appliedPeqOn = false
        val floatFormat = f.buildUpon().setPcmEncoding(C.ENCODING_PCM_FLOAT).build()
        super.configure(
            AudioSink.AudioSinkConfig.Builder(floatFormat)
                .setMediaPeriodId(config.mediaPeriodId)
                .setOutputChannelMapping(config.outputChannelMapping)
                .setPreferredBufferSizeOverride(config.preferredBufferSizeOverride)
                .setTimeline(config.timeline)
                .build(),
        )
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (!active || PlaybackCore.usbActive) {
            val posBefore = buffer.position()
            val before = buffer.remaining()
            val ok = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            val accepted = (buffer.position() - posBefore).coerceAtLeast(0)
            // With the engine off (no DSP, bit-perfect) tap only the bytes actually accepted by the sink.
            if (!tail && accepted > 0 && !PlaybackCore.usbActive && AudioTap.wanted) {
                val kind = pcmKindFor(enc)
                if (kind >= 0) {
                    val step = when (kind) { PcmTapReader.PCM_16 -> 2; PcmTapReader.PCM_24 -> 3; else -> 4 }
                    val pts = slicePtsUs(presentationTimeUs, step, accepted)
                    PcmTapReader.feedPcmSlice(buffer, posBefore, accepted, rate, channels.coerceAtLeast(1), kind, pts, "android-passthrough")
                }
            }
            if (!PlaybackCore.usbActive && DelegateSinkDiag.isEnabled) {
                DelegateSinkDiag.recordAudioTrackWrite(before, (before - buffer.remaining()).coerceAtLeast(0), ok)
            }
            return ok
        }
        var p = pending
        if (p == null) {
            if (DelegateSinkDiag.isEnabled) {
                val t0 = System.nanoTime()
                p = convert(buffer, presentationTimeUs)
                DelegateSinkDiag.recordDspTime(System.nanoTime() - t0)
            } else {
                p = convert(buffer, presentationTimeUs)
            }
            if (p == null) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            pending = p
        }
        val done = if (DelegateSinkDiag.isEnabled) {
            val pBefore = p.remaining()
            val ok = super.handleBuffer(p, presentationTimeUs, encodedAccessUnitCount)
            DelegateSinkDiag.recordAudioTrackWrite(pBefore, (pBefore - p.remaining()).coerceAtLeast(0), ok)
            ok
        } else {
            super.handleBuffer(p, presentationTimeUs, encodedAccessUnitCount)
        }
        if (done) pending = null
        return done
    }

    /** Takes all of [src] (moves it to its limit) and returns it as float, equalized. */
    private fun convert(src: ByteBuffer, presentationTimeUs: Long): ByteBuffer? {
        val step = when (enc) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; else -> 4 }
        val samples = src.remaining() / step
        if (samples == 0) return null
        val bytes = samples * 4
        if (out.capacity() < bytes) out = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        out.clear()
        val gains = PlaybackCore.eqGains
        if (gains !== applied) { EngineNative.setEq(handle, gains?.toFloatArray() ?: FloatArray(0)); applied = gains }
        val bass = PlaybackCore.bassDb
        if (bass != appliedBass) { EngineNative.setBass(handle, bass); appliedBass = bass }
        val exact = PlaybackCore.exactLevel
        if (exact != appliedExact) { EngineNative.setExact(handle, exact); appliedExact = exact; PlayLog.log("engine", "exact level $exact") }
        val dry = PlaybackCore.dryCompare
        if (dry != appliedDry) { EngineNative.setDry(handle, dry); appliedDry = dry; PlayLog.log("engine", "compare with original $dry") }
        val width = PlaybackCore.width
        if (width != appliedWidth) { EngineNative.setWidth(handle, width); appliedWidth = width; PlayLog.log("engine", "width $width") }
        val corr = PlaybackCore.correction
        if (corr !== appliedCorrection) { EngineNative.setCorrection(handle, corr ?: FloatArray(0)); appliedCorrection = corr; PlayLog.log("engine", "correction ${(corr?.size ?: 0) / 4} filters") }
        // "Even out loudness" levels in the engine on this path; the system limiter is only used where the engine is not.
        val opts = PlaybackCore.options or (if (PlaybackCore.normalize) EngineNative.OPT_LEVEL else 0)
        if (opts != appliedOptions) { EngineNative.setOptions(handle, opts); appliedOptions = opts; PlayLog.log("engine", "options $opts") }
        val peq = PlaybackCore.parametricEq
        val peqOn = PlaybackCore.parametricEnabled && peq != null
        if (peq !== appliedPeq || peqOn != appliedPeqOn) {
            if (peqOn && peq != null) {
                EngineNative.setParametricEq(
                    handle = handle,
                    enabled = true,
                    preampDb = peq.preampDb,
                    autoPreamp = peq.autoPreamp,
                    limiterEnabled = peq.limiterEnabled,
                    bands = peq.toNativeFlatFloatArray(),
                )
            } else {
                EngineNative.setParametricEq(handle, false, 0f, false, true, FloatArray(0))
            }
            appliedPeq = peq
            appliedPeqOn = peqOn
        }
        val kind = when (enc) { C.ENCODING_PCM_16BIT -> 0; C.ENCODING_PCM_24BIT -> 1; C.ENCODING_PCM_FLOAT -> 3; else -> 2 }
        // Decoder buffers are direct, so Rust reads them in place; anything else is converted here first.
        if (!src.isDirect || EngineNative.processPcm(handle, src, src.position(), kind, samples, out) != samples) {
            val s = src.duplicate().order(ByteOrder.nativeOrder())
            repeat(samples) {
                out.putFloat(when (enc) {
                    C.ENCODING_PCM_FLOAT -> s.getFloat()
                    C.ENCODING_PCM_16BIT -> s.getShort() / 32768f
                    C.ENCODING_PCM_24BIT -> (((s.get().toInt() and 0xff) or ((s.get().toInt() and 0xff) shl 8) or (s.get().toInt() shl 16)) / 8388608f)
                    else -> s.getInt() / 2147483648f
                })
            }
            EngineNative.process(handle, out, samples)
        }
        src.position(src.position() + samples * step)
        if (!tail && calls++ % 20 == 0) {
            val st = PlaybackCore.engineStats?.takeIf { it.size == 7 } ?: FloatArray(7)
            EngineNative.stats(handle, st)
            PlaybackCore.engineStats = st.copyOf()
        }
        out.limit(bytes).position(0)
        if (!tail && !PlaybackCore.usbActive && AudioTap.wanted) {
            val pts = if (presentationTimeUs != C.TIME_UNSET && presentationTimeUs >= 0L) presentationTimeUs else -1L
            PcmTapReader.feedPcmSlice(out, 0, bytes, rate, channels.coerceAtLeast(1), PcmTapReader.PCM_FLOAT, pts, "android-engine")
        }
        return out
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val pos = super.getCurrentPositionUs(sourceEnded)
        if (!tail && pos != AudioSink.CURRENT_POSITION_NOT_SET && !PlaybackCore.usbActive) {
            AudioTap.updatePlaybackClock(pos, playbackSpeed)
        }
        return pos
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        playbackSpeed = playbackParameters.speed
        if (!tail) AudioTap.setSpeed(playbackSpeed)
        super.setPlaybackParameters(playbackParameters)
    }

    override fun pause() {
        if (!tail) AudioTap.onPause()
        super.pause()
    }

    override fun flush() {
        pending = null
        lastPtsUs = C.TIME_UNSET
        lastPtsConsumedBytes = 0
        if (handle != 0L) EngineNative.reset(handle)
        if (!tail) AudioTap.reset()
        super.flush()
    }

    override fun reset() {
        freeEngine()
        lastPtsUs = C.TIME_UNSET
        lastPtsConsumedBytes = 0
        if (!tail) AudioTap.reset()
        super.reset()
    }

    override fun release() {
        freeEngine()
        lastPtsUs = C.TIME_UNSET
        lastPtsConsumedBytes = 0
        role.handlesTap = false
        if (!tail) { PlaybackCore.engineSinkHandlesTap = false; AudioTap.reset() }
        super.release()
    }
    private fun freeEngine() {
        pending = null; if (handle != 0L) EngineNative.destroy(handle); handle = 0; active = false
        role.engineActive = false
        if (!tail) PlaybackCore.engineActive = false
    }
}

/**
 * Passive diagnostic wrapper used ONLY when the developer "Sink chain" option is set to Plain.
 * Bypasses EngineAudioSink, UsbAudioSink, and TapProcessor while recording per-second counters.
 */
@OptIn(UnstableApi::class)
internal class PlainDiagAudioSink(
    sink: AudioSink,
    private val chainId: String = SinkChainMode.PLAIN_FLOAT_OFF.id,
) : ForwardingAudioSink(sink) {
    override fun configure(config: AudioSink.AudioSinkConfig) {
        if (DelegateSinkDiag.isEnabled) DelegateSinkDiag.onConfigure(config.format)
        super.configure(config)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val before = buffer.remaining()
        val ok = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        val accepted = (before - buffer.remaining()).coerceAtLeast(0)
        DelegateSinkDiag.recordHandleBuffer(before, accepted, ok)
        DelegateSinkDiag.recordAudioTrackWrite(before, accepted, ok)
        return ok
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val pos = super.getCurrentPositionUs(sourceEnded)
        DelegateSinkDiag.maybeSampleAndEmit(
            chainId = chainId,
            posUs = pos,
            pending = super.hasPendingData(),
            ended = super.isEnded(),
            sourceEnded = sourceEnded,
        )
        return pos
    }

    override fun flush() {
        DelegateSinkDiag.onResetOrFlush()
        super.flush()
    }

    override fun reset() {
        DelegateSinkDiag.onResetOrFlush()
        super.reset()
    }
}

internal interface PcmEqNativeApi {
    val available: Boolean
    fun create(rate: Int, channels: Int): Long
    fun destroy(handle: Long)
    fun reconfigure(handle: Long, rate: Int, channels: Int)
    fun setParametricEq(
        handle: Long,
        enabled: Boolean,
        preampDb: Float,
        autoPreamp: Boolean,
        limiterEnabled: Boolean,
        bands: FloatArray,
    )
    fun setDry(handle: Long, on: Boolean)
    fun processPcmInPlace(handle: Long, buf: ByteBuffer, offset: Int, length: Int, kind: Int): Int
    fun reset(handle: Long)
}

internal object DefaultPcmEqNativeApi : PcmEqNativeApi {
    override val available: Boolean get() = EngineNative.available
    override fun create(rate: Int, channels: Int): Long = EngineNative.create(rate, channels)
    override fun destroy(handle: Long) = EngineNative.destroy(handle)
    override fun reconfigure(handle: Long, rate: Int, channels: Int) = EngineNative.reconfigure(handle, rate, channels)
    override fun setParametricEq(
        handle: Long,
        enabled: Boolean,
        preampDb: Float,
        autoPreamp: Boolean,
        limiterEnabled: Boolean,
        bands: FloatArray,
    ) = EngineNative.setParametricEq(handle, enabled, preampDb, autoPreamp, limiterEnabled, bands)
    override fun setDry(handle: Long, on: Boolean) = EngineNative.setDry(handle, on)
    override fun processPcmInPlace(handle: Long, buf: ByteBuffer, offset: Int, length: Int, kind: Int): Int =
        EngineNative.processPcmInPlace(handle, buf, offset, length, kind)
    override fun reset(handle: Long) = EngineNative.reset(handle)
}

/**
 * Zero-allocation format-preserving native Rust EQ stage for USB Exclusive & Android 14+ Direct Mixer paths.
 * Operates in full `f64` precision + TPDF dither across `PCM_16BIT`, `PCM_24BIT` (3-byte packed),
 * `PCM_32BIT`, and `PCM_FLOAT` at any native sample rate (`44.1 .. 384 kHz`).
 * True byte-exact bypass (zero JNI calls, zero copies, zero dithering) whenever EQ is off/flat or `allowEqInUsbExclusive` is false.
 */
@OptIn(UnstableApi::class)
internal class NativePcmEqStage(
    private val nativeApi: PcmEqNativeApi = DefaultPcmEqNativeApi,
) {
    private var handle: Long = 0L
    private var rate: Int = 0
    private var channels: Int = 0
    private var encoding: Int = C.ENCODING_INVALID
    private var appliedPeq: ParametricEqProfile? = null
    private var appliedPeqOn: Boolean = false
    private var appliedDry: Boolean = false
    private var scratch: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())

    private fun pcmKind(enc: Int): Int = when (enc) {
        C.ENCODING_PCM_16BIT -> 0
        C.ENCODING_PCM_24BIT -> 1
        C.ENCODING_PCM_32BIT -> 2
        C.ENCODING_PCM_FLOAT -> 3
        else -> -1
    }

    fun configure(sampleRate: Int, channelCount: Int, pcmEncoding: Int) {
        val changed = sampleRate != rate || channelCount != channels || pcmEncoding != encoding
        if (!changed) return
        rate = sampleRate
        channels = channelCount
        encoding = pcmEncoding
        if (handle != 0L && sampleRate > 0 && channelCount > 0) {
            nativeApi.reconfigure(handle, sampleRate, channelCount)
        }
        appliedPeq = null
        appliedPeqOn = false
        appliedDry = false
    }

    private fun prepareNativeForProcessing(isDoP: Boolean): Int {
        val kind = pcmKind(encoding)
        val peq = PlaybackCore.parametricEq
        val shouldProcess = !isDoP &&
            PlaybackCore.allowEqInUsbExclusive &&
            PlaybackCore.parametricEnabled &&
            peq != null &&
            peq.hasActiveShaping() &&
            kind >= 0 &&
            rate > 0 &&
            channels > 0 &&
            nativeApi.available

        if (!shouldProcess) {
            if (appliedPeqOn && handle != 0L) {
                nativeApi.setParametricEq(handle, false, 0f, false, true, FloatArray(0))
                appliedPeqOn = false
                appliedPeq = null
            }
            PlaybackCore.usbEqActive = false
            return -1
        }

        if (handle == 0L) {
            handle = nativeApi.create(rate, channels)
            appliedPeq = null
            appliedPeqOn = false
            appliedDry = false
        }
        if (handle == 0L) {
            PlaybackCore.usbEqActive = false
            return -1
        }

        val profile = peq!!
        if (profile !== appliedPeq || !appliedPeqOn) {
            nativeApi.setParametricEq(
                handle = handle,
                enabled = true,
                preampDb = profile.preampDb,
                autoPreamp = profile.autoPreamp,
                limiterEnabled = profile.limiterEnabled,
                bands = profile.toNativeFlatFloatArray(),
            )
            appliedPeq = profile
            appliedPeqOn = true
        }
        val dry = PlaybackCore.dryCompare
        if (dry != appliedDry) {
            nativeApi.setDry(handle, dry)
            appliedDry = dry
        }
        return kind
    }

    /**
     * When EQ is active & allowed, copies `[src.position(), src.limit())` into an internal direct native-order
     * scratch buffer, processes it with Rust 64-bit EQ (+ TPDF dither for 16/24-bit int), and returns that
     * processed direct buffer ready to read (`position=0, limit=src.remaining()`), leaving [src] unconsumed.
     * Supports read-only [MediaCodec] output buffers without discarding EQ output.
     * Returns `null` when bypassed (true zero-copy, byte-exact pass-through).
     */
    fun processToDirectBufferIfActive(src: ByteBuffer, isDoP: Boolean = false): ByteBuffer? {
        val kind = prepareNativeForProcessing(isDoP)
        if (kind < 0) return null

        val remaining = src.remaining()
        if (remaining <= 0) {
            PlaybackCore.usbEqActive = true
            return null
        }

        if (scratch.capacity() < remaining) {
            scratch = ByteBuffer.allocateDirect(remaining.coerceAtLeast(65536)).order(ByteOrder.nativeOrder())
        }
        scratch.clear()
        scratch.put(src.duplicate())
        scratch.flip()
        nativeApi.processPcmInPlace(handle, scratch, 0, remaining, kind)
        PlaybackCore.usbEqActive = true
        return scratch
    }

    /**
     * Processes `[buf.position(), buf.limit())` in-place when EQ is enabled & allowed on the direct route
     * and [buf] is writable (e.g., [TapProcessor]'s direct output buffer). Leaves `buf.position()` and
     * `buf.limit()` unchanged. Returns `true` iff audio in [buf] was modified by EQ.
     */
    fun processInPlaceIfActive(buf: ByteBuffer, isDoP: Boolean = false): Boolean {
        if (buf.isReadOnly) {
            return false
        }
        val kind = prepareNativeForProcessing(isDoP)
        if (kind < 0) return false

        val remaining = buf.remaining()
        if (remaining <= 0) {
            PlaybackCore.usbEqActive = true
            return false
        }

        if (buf.isDirect) {
            nativeApi.processPcmInPlace(handle, buf, buf.position(), remaining, kind)
            PlaybackCore.usbEqActive = true
            return true
        }

        val processed = processToDirectBufferIfActive(buf, isDoP = isDoP) ?: return false
        val pos = buf.position()
        val lim = buf.limit()
        buf.put(processed)
        buf.position(pos)
        buf.limit(lim)
        PlaybackCore.usbEqActive = true
        return true
    }

    fun reset() {
        if (handle != 0L) nativeApi.reset(handle)
    }

    fun release() {
        if (handle != 0L) {
            nativeApi.destroy(handle)
            handle = 0L
        }
        appliedPeq = null
        appliedPeqOn = false
        PlaybackCore.usbEqActive = false
    }
}

/**
 * Passes audio through at the exact input PCM format (16/24/32-bit int or float, any sample rate)
 * and feeds a mono mix to [AudioTap]. When [enableDirectPcmEq] is true (API 34+ direct mixer path),
 * applies in-place Rust 31-band parametric EQ via [NativePcmEqStage] without altering `outputAudioFormat`.
 */
@OptIn(UnstableApi::class)
internal class TapProcessor(
    private val enableDirectPcmEq: Boolean = false,
) : BaseAudioProcessor() {
    private val directEq: NativePcmEqStage? = if (enableDirectPcmEq) NativePcmEqStage() else null
    @Volatile var pendingPtsUs: Long = C.TIME_UNSET

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val supported = inputAudioFormat.encoding in setOf(
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_FLOAT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT,
        )
        if (!supported) return AudioFormat.NOT_SET
        directEq?.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, inputAudioFormat.encoding)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        out.put(inputBuffer)
        out.flip()
        directEq?.processInPlaceIfActive(out, isDoP = false)
        if (!enableDirectPcmEq && PlaybackCore.engineSinkHandlesTap) return
        if (!AudioTap.wanted) return
        val ch = inputAudioFormat.channelCount.coerceAtLeast(1)
        val rate = inputAudioFormat.sampleRate
        val pcmKind = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> PcmTapReader.PCM_16
            C.ENCODING_PCM_24BIT -> PcmTapReader.PCM_24
            C.ENCODING_PCM_32BIT -> PcmTapReader.PCM_32
            C.ENCODING_PCM_FLOAT -> PcmTapReader.PCM_FLOAT
            else -> return
        }
        val pts = pendingPtsUs.takeIf { it != C.TIME_UNSET && it >= 0L } ?: -1L
        PcmTapReader.feedPcmSlice(out, 0, out.remaining(), rate, ch, pcmKind, pts, "android-api34")
    }

    override fun onFlush() {
        directEq?.reset()
        AudioTap.reset()
    }

    override fun onReset() {
        directEq?.release()
        AudioTap.reset()
    }
}

/**
 * Upstream 1:1 normal Android sink chain (`origin/main`): [EngineAudioSink] wrapping [DefaultAudioSink]
 * with float output enabled and [TapProcessor] for visualizer capture. Zero USB wrappers or diagnostic hooks.
 */
@OptIn(UnstableApi::class)
internal fun buildUpstreamNormalAudioSink(
    context: Context,
    enableAudioOutputPlaybackParams: Boolean,
    role: SinkRole = SinkRole(),
): AudioSink {
    val defaultSink = DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(true)
        // Media3 1.11 skips SonicAudioProcessor when enableFloatOutput=true on 24-bit/float PCM,
        // so AudioTrack PlaybackParams is required for non-1.0x playback speed and speed-bypass return.
        .setEnableAudioTrackPlaybackParams(true)
        .setAudioProcessors(arrayOf(TapProcessor()))
        .build()
    return EngineAudioSink(defaultSink, role = role)
}

/** [role] says whether the player is the one heard and shown, or the other player of a crossfade (see [SinkRole]). */
@OptIn(UnstableApi::class)
internal class TapRenderersFactory(context: Context, private val role: SinkRole = SinkRole()) : DefaultRenderersFactory(context) {
    init {
        // FFmpeg decodes only what the phone's own decoders cannot (Dolby Digital Plus); it plays through the same sink chain.
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        if (PlaybackCore.useUnifiedBitPerfect) {
            setEnableAudioFloatOutput(!PlaybackCore.usbExclusiveMode)
        } else {
            // Prefer integer PCM (PCM_24BIT / PCM_32BIT) from MediaCodec decoder for legacy USB streaming
            setEnableAudioFloatOutput(false)
        }
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink {
        val chainMode = PlaybackCore.sinkChainMode
        if (PlaybackCore.useUnifiedBitPerfect) {
            if (!PlaybackCore.usbExclusiveMode && chainMode == SinkChainMode.FULL) {
                PlaybackCore.usbActive = false
                io.max.paperplay.player.usb.Api34BitPerfectMixer.clear(context)
                return buildUpstreamNormalAudioSink(context, enableAudioOutputPlaybackParams, role)
            }
            if (PlaybackCore.devApi34MixerEnabled && PlaybackCore.usbExclusiveMode && android.os.Build.VERSION.SDK_INT >= 34) {
                io.max.paperplay.player.usb.Api34BitPerfectMixer.buildVerifiedSinkOrNull(
                    context = context,
                    enableAudioOutputPlaybackParams = enableAudioOutputPlaybackParams,
                )?.let { verifiedSink ->
                    PlaybackCore.usbActive = false
                    PlaybackCore.engineActive = false
                    return verifiedSink
                }
            }
            val normalSink = buildUpstreamNormalAudioSink(context, enableAudioOutputPlaybackParams, role)
            return io.max.paperplay.player.usb.UnifiedUsbAudioSink(context, normalSink).also { s -> role.makeUsbCurrent = { s.makeCurrent() } }
        }
        val sinkFloat = chainMode.sinkFloatOutput
        DelegateSinkDiag.onSinkChainBuilt(chainMode.id, factoryFloatOut = enableFloatOutput, sinkFloatOut = sinkFloat)
        if (chainMode.isPlain) {
            PlaybackCore.engineActive = false
            PlaybackCore.usbActive = false
            val plainDefault = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(sinkFloat)
                .setEnableAudioTrackPlaybackParams(enableAudioOutputPlaybackParams)
                .setAudioTrackProvider(DelegateSinkDiag.audioTrackProvider)
                .build()
            return PlainDiagAudioSink(plainDefault, chainMode.id)
        }
        val defaultSink = DefaultAudioSink.Builder(context)
            // 24-bit FLAC decodes to 24-bit PCM; without float output the sink cuts it to 16 bits with no dither, which sounds grainy.
            .setEnableFloatOutput(sinkFloat)
            .setEnableAudioTrackPlaybackParams(enableAudioOutputPlaybackParams)
            .setAudioProcessors(arrayOf(TapProcessor()))
            .setAudioTrackProvider(DelegateSinkDiag.audioTrackProvider)
            .build()
        val normalSink = EngineAudioSink(defaultSink, forceInactive = chainMode.isNoDsp, role = role)
        return io.max.paperplay.player.usb.UsbAudioSink(context, normalSink).also { s -> role.makeUsbCurrent = { s.makeCurrent() } }
    }
}
