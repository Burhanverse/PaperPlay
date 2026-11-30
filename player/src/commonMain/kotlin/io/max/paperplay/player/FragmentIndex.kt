package io.max.paperplay.player

/**
 * Where each fragment of a fragmented MP4 starts, by time. Some files (Dolby Atmos .m4a rips) are cut into fragments but carry no
 * index (`sidx` or `mfra`), so the player treats them as not seekable and a seek restarts the song. This reads only the box headers,
 * each `moof` and the first track's `mdhd`, and gives the start time and byte position of every fragment.
 */
class FragmentIndex(val timesUs: LongArray, val positions: LongArray) {
    /** The fragment that holds [timeUs]: the last one starting at or before it. */
    fun at(timeUs: Long): Int {
        var lo = 0
        var hi = timesUs.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (timesUs[mid] <= timeUs) lo = mid else hi = mid - 1
        }
        return lo
    }

    companion object {
        private const val MAX_BOXES = 200_000

        /**
         * Builds the index with [read] (offset, length) -> bytes, fewer at the end of the file. Null when the file is not a
         * fragmented MP4 whose fragments say their start time (`tfdt`), or when [read] fails.
         */
        fun build(read: (offset: Long, length: Int) -> ByteArray?): FragmentIndex? {
            var timescale = 0L
            val times = ArrayList<Long>()
            val positions = ArrayList<Long>()
            var offset = 0L
            var boxes = 0
            while (boxes++ < MAX_BOXES) {
                val (size, type, header) = boxAt(read, offset) ?: break
                when (type) {
                    "moov" -> timescale = timescaleIn(read, offset + header, offset + size) ?: return null
                    "moof" -> {
                        if (timescale <= 0 || size > 1_000_000) return null
                        val moof = read(offset, size.toInt()) ?: return null
                        if (moof.size < size) break
                        val decode = decodeTime(moof) ?: return null
                        times += decode * 1_000_000 / timescale
                        positions += offset
                    }
                }
                if (size <= 0) break
                offset += size
            }
            if (positions.size < 2) return null
            return FragmentIndex(times.toLongArray(), positions.toLongArray())
        }

        /** Size, type and header length of the box at [offset], or null at the end. */
        private fun boxAt(read: (Long, Int) -> ByteArray?, offset: Long): Triple<Long, String, Int>? {
            val h = read(offset, 16) ?: return null
            if (h.size < 8) return null
            var size = u32(h, 0)
            val type = h.decodeToString(4, 8)
            var header = 8
            if (size == 1L) {
                if (h.size < 16) return null
                size = u64(h, 8)
                header = 16
            }
            if (size != 0L && size < header) return null
            return Triple(size, type, header)
        }

        /** The time scale of the first track: moov > trak > mdia > mdhd. */
        private fun timescaleIn(read: (Long, Int) -> ByteArray?, start: Long, end: Long): Long? {
            var off = start
            while (off < end) {
                val (size, type, header) = boxAt(read, off) ?: return null
                if (size <= 0) return null
                when (type) {
                    "trak", "mdia" -> return timescaleIn(read, off + header, off + size)
                    "mdhd" -> {
                        val b = read(off + header, 32) ?: return null
                        // Version 1 has 64-bit creation and modification times before the time scale.
                        return if (b[0].toInt() == 1) u32(b, 20) else u32(b, 12)
                    }
                }
                off += size
            }
            return null
        }

        /** The base media decode time of the first `traf` in a `moof` (tfdt), or null when it has none. */
        internal fun decodeTime(moof: ByteArray): Long? {
            fun find(from: Int, to: Int, want: String): Int? {
                var o = from
                while (o + 8 <= to) {
                    val size = u32(moof, o).toInt()
                    if (size < 8) return null
                    if (moof.decodeToString(o + 4, o + 8) == want) return o
                    o += size
                }
                return null
            }
            val traf = find(8, moof.size, "traf") ?: return null
            val trafEnd = minOf(moof.size, traf + u32(moof, traf).toInt())
            val tfdt = find(traf + 8, trafEnd, "tfdt") ?: return null
            return if (moof[tfdt + 8].toInt() == 1) u64(moof, tfdt + 12) else u32(moof, tfdt + 12)
        }

        private fun u32(b: ByteArray, o: Int): Long =
            ((b[o].toLong() and 0xff) shl 24) or ((b[o + 1].toLong() and 0xff) shl 16) or ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)

        private fun u64(b: ByteArray, o: Int): Long = (u32(b, o) shl 32) or u32(b, o + 4)
    }
}
