package io.max.paperplay.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The default extractors, except that a fragmented MP4 without an index gets one built by [FragmentIndex], so it can be seeked.
 * Media3 calls such a file unseekable and every seek played it from the start (Dolby Atmos .m4a, 30 Nov).
 */
@OptIn(UnstableApi::class)
internal class FragmentSeekingExtractorsFactory(private val data: DataSource.Factory) : ExtractorsFactory {
    private val inner = DefaultExtractorsFactory()

    override fun createExtractors(): Array<Extractor> = inner.createExtractors()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        inner.createExtractors(uri, responseHeaders).map { e ->
            if (e.underlyingImplementation is FragmentedMp4Extractor) IndexingExtractor(e, uri, data) else e
        }.toTypedArray()
}

@OptIn(UnstableApi::class)
private class IndexingExtractor(private val inner: Extractor, private val uri: Uri, private val data: DataSource.Factory) : Extractor by inner {
    override fun getUnderlyingImplementation(): Extractor = inner.underlyingImplementation

    override fun init(output: ExtractorOutput) = inner.init(object : ExtractorOutput by output {
        override fun seekMap(seekMap: SeekMap) = output.seekMap(if (seekMap.isSeekable) seekMap else BuiltSeekMap(seekMap.durationUs, uri, data))
    })
}

/** Seekable once the index is built in the background; a seek before then (or with no index) starts from the beginning as before. */
@OptIn(UnstableApi::class)
private class BuiltSeekMap(private val durationUs: Long, uri: Uri, data: DataSource.Factory) : SeekMap {
    @Volatile private var index: FragmentIndex? = null
    private val done = CountDownLatch(1)

    init {
        thread(name = "fragment-index", isDaemon = true) {
            try {
                index = FragmentIndex.build { offset, length -> readRange(data, uri, offset, length) }
                PlayLog.log("stream", "fragmented mp4 without an index: " + (index?.let { "built one, ${it.positions.size} fragments" } ?: "could not build one"))
            } catch (t: Throwable) {
                PlayLog.log("stream", "fragment index failed: ${t.message}")
            } finally {
                done.countDown()
            }
        }
    }

    override fun isSeekable() = true

    override fun getDurationUs() = durationUs

    override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
        // A local file is indexed in milliseconds; a seek right after opening waits a moment for it rather than restarting.
        done.await(1500, TimeUnit.MILLISECONDS)
        val ix = index ?: return SeekMap.SeekPoints(SeekPoint.START)
        val i = ix.at(timeUs)
        val here = SeekPoint(ix.timesUs[i], ix.positions[i])
        return if (i + 1 < ix.positions.size && ix.timesUs[i] < timeUs) SeekMap.SeekPoints(here, SeekPoint(ix.timesUs[i + 1], ix.positions[i + 1]))
        else SeekMap.SeekPoints(here)
    }
}

/** [length] bytes at [offset] (fewer at the end), read through the player's own data source; null when it cannot be read. */
@OptIn(UnstableApi::class)
private fun readRange(data: DataSource.Factory, uri: Uri, offset: Long, length: Int): ByteArray? {
    val source = data.createDataSource()
    return try {
        source.open(DataSpec.Builder().setUri(uri).setPosition(offset).setLength(length.toLong()).build())
        val out = ByteArray(length)
        var filled = 0
        while (filled < length) {
            val n = source.read(out, filled, length - filled)
            if (n < 0) break
            filled += n
        }
        if (filled == length) out else out.copyOf(filled)
    } catch (_: Exception) {
        null
    } finally {
        runCatching { source.close() }
    }
}
