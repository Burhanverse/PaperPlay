package io.max.paperplay.player

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FragmentIndexTest {
    private fun box(type: String, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        val size = 8 + body.size
        write(byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte()))
        write(type.encodeToByteArray()); write(body)
    }.toByteArray()

    private fun u32(v: Long) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    /** Like the Dolby Atmos rip of 30 Nov: ftyp, moov with a 48 kHz track, then moof + mdat pairs and no sidx. */
    private fun file(fragments: Int, version1Tfdt: Boolean = false): ByteArray {
        val mdhd = box("mdhd", ByteArray(4) + u32(0) + u32(0) + u32(48_000) + u32(0) + ByteArray(4))
        val moov = box("moov", box("mvhd", ByteArray(100)) + box("trak", box("tkhd", ByteArray(84)) + box("mdia", mdhd)) + box("udta", ByteArray(5000)))
        val out = ByteArrayOutputStream()
        out.write(box("ftyp", ByteArray(20)))
        out.write(moov)
        for (i in 0 until fragments) {
            val time = i * 192_000L // 4 s each at 48 kHz
            val tfdt = if (version1Tfdt) box("tfdt", byteArrayOf(1, 0, 0, 0) + u32(0) + u32(time)) else box("tfdt", ByteArray(4) + u32(time))
            out.write(box("moof", box("mfhd", ByteArray(8)) + box("traf", box("tfhd", ByteArray(20)) + tfdt + box("trun", ByteArray(40)))))
            out.write(box("mdat", ByteArray(3000)))
        }
        return out.toByteArray()
    }

    private fun reader(bytes: ByteArray) = { offset: Long, length: Int ->
        if (offset >= bytes.size) ByteArray(0) else bytes.copyOfRange(offset.toInt(), minOf(bytes.size, offset.toInt() + length))
    }

    @Test
    fun everyFragmentGetsItsTimeAndPlace() {
        val bytes = file(5)
        val ix = FragmentIndex.build(reader(bytes))!!
        assertContentEquals(longArrayOf(0, 4_000_000, 8_000_000, 12_000_000, 16_000_000), ix.timesUs)
        ix.positions.forEach { assertEquals("moof", bytes.decodeToString(it.toInt() + 4, it.toInt() + 8)) }
        assertEquals(2, ix.at(9_500_000))
        assertEquals(0, ix.at(0))
        assertEquals(4, ix.at(99_000_000))
    }

    @Test
    fun sixtyFourBitDecodeTimesWork() {
        val ix = FragmentIndex.build(reader(file(3, version1Tfdt = true)))!!
        assertContentEquals(longArrayOf(0, 4_000_000, 8_000_000), ix.timesUs)
    }

    @Test
    fun aPlainMp4GetsNoIndex() {
        assertNull(FragmentIndex.build(reader(box("ftyp", ByteArray(20)) + box("moov", ByteArray(50)) + box("mdat", ByteArray(500)))))
    }
}
