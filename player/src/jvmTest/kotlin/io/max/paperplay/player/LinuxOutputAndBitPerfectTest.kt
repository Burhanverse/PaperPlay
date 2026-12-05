package io.max.paperplay.player

import io.max.paperplay.platform.linux.AudioDeviceReservation
import io.max.paperplay.platform.linux.LinuxAlsaProbe
import io.max.paperplay.player.linux.LinuxOutputBackend
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinuxOutputAndBitPerfectTest {
    private val capturedMpvJson = """
        [
          {"name":"auto","description":"Autoselect device"},
          {"name":"pipewire","description":"Default (pipewire)"},
          {"name":"pipewire/alsa_output.pci-0000_00_1f.3-platform-skl_hda_dsp_generic.HiFi__Speaker__sink","description":"Speaker"},
          {"name":"pulse/alsa_output.pci-0000_00_1f.3-platform-skl_hda_dsp_generic.HiFi__Speaker__sink","description":"Speaker"},
          {"name":"pipewire/bluez_output.AA_BB_CC_DD_EE_FF.1","description":"WH-1000XM5"},
          {"name":"alsa/lavrate","description":"Rate Converter"},
          {"name":"alsa/hw:CARD=DX3Pro,DEV=0","description":"Topping DX3 Pro+ Direct"}
        ]
    """.trimIndent()

    @Test
    fun deduplicatesPipewirePulseAlsaAndProducesStableKeys() {
        val root = Files.createTempDirectory("paperplay-linux-out").toFile()
        try {
            File(root, "cards").writeText(
                " 0 [sofhdadsp]: sof-hda-dsp - sof-hda-dsp\n              MSI\n" +
                    " 2 [DX3Pro]: USB-Audio - Topping DX3 Pro+\n              Topping\n",
            )
            File(root, "card2/id").apply { parentFile.mkdirs(); writeText("DX3Pro\n") }
            File(root, "card2/usbid").apply { writeText("152a:8750\n") }
            File(root, "card2/pcm0p/sub0").mkdirs()

            val backend = LinuxOutputBackend(asoundRoot = root)
            backend.refreshFromMpvJson(capturedMpvJson)
            val all = backend.all()

            assertEquals(3, all.size, "Expected Speaker (pipewire), Bluetooth (pipewire), and direct ALSA: $all")
            assertTrue(all.none { it.id.startsWith("pulse/") }, "Pulse duplicate should be deduplicated against PipeWire")
            assertTrue(all.none { it.id == "alsa/lavrate" }, "Virtual ALSA plugins must be filtered")

            val speaker = all.first { it.name == "Speaker" }
            val bt = all.first { it.name == "WH-1000XM5" }
            val dac = all.first { it.id == "alsa/hw:CARD=DX3Pro,DEV=0" }

            assertFalse(speaker.bluetooth)
            assertTrue(bt.bluetooth)
            assertEquals("alsa/hw:CARD=DX3Pro,DEV=0", backend.mpvDeviceSpec(dac))
            assertTrue(backend.stableDeviceKey(dac).contains("152a:8750"))
            assertEquals("System default", backend.defaultDeviceLabel)
            assertNull(backend.bitPerfectUnavailableReason)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun bitPerfectUnavailableWhenNoDirectAlsaHardwareExists() {
        val emptyAsound = Files.createTempDirectory("paperplay-empty-asound").toFile()
        try {
            val backend = LinuxOutputBackend(asoundRoot = emptyAsound)
            assertNotNull(backend.bitPerfectUnavailableReason)
        } finally {
            emptyAsound.deleteRecursively()
        }
    }

    @Test
    fun linuxDirectAlsaEvaluatorMatrixCoversPassAndEveryFailure() {
        val hw96 = LinuxAlsaProbe.AlsaHwParams(
            closed = false,
            formatRaw = "S24_3LE",
            rateHz = 96000,
            channels = 2,
            bitDepth = 24,
            containerBits = 24,
        )
        // Passing 96/24
        val ok = MpvBitPerfectBridge.evaluate(
            codec = "FLAC", bitrateKbps = 3000,
            srcFmt = "s24", srcRate = 96000, srcCh = 2,
            outFmt = "s24", outRate = 96000, outCh = 2,
            ao = "alsa", exclusiveNow = true, exclusiveRequested = true,
            deviceName = "Topping DX3 Pro+", effects = emptyList(),
            isLinux = true, linuxAlsaDirectVerified = true, linuxHwParams = hw96,
        )
        assertTrue(ok.outputInfo.bitPerfect)
        assertTrue(ok.status is BitPerfectStatus.Active)
        assertTrue(ok.outputInfo.details.any { it.first == "ALSA hw_params" && "96000 Hz" in it.second })

        // PipeWire mixing
        val pw = MpvBitPerfectBridge.evaluate(
            codec = "FLAC", bitrateKbps = 3000,
            srcFmt = "s16", srcRate = 96000, srcCh = 2,
            outFmt = "floatp", outRate = 96000, outCh = 2,
            ao = "pipewire", exclusiveNow = false, exclusiveRequested = true,
            deviceName = "Speaker", effects = emptyList(),
            isLinux = true, linuxAlsaDirectVerified = false, linuxHwParams = null,
            linuxUnverifiedReason = "PipeWire is mixing",
        )
        assertFalse(pw.outputInfo.bitPerfect)
        assertTrue("PipeWire is mixing" in pw.outputInfo.note.orEmpty())

        // Device busy / reservation refused
        val busy = MpvBitPerfectBridge.evaluate(
            codec = "FLAC", bitrateKbps = 1000,
            srcFmt = "s16", srcRate = 44100, srcCh = 2,
            outFmt = "floatp", outRate = 48000, outCh = 2,
            ao = "pipewire", exclusiveNow = false, exclusiveRequested = true,
            deviceName = "Speaker", effects = emptyList(),
            isLinux = true, linuxAlsaDirectVerified = false, linuxHwParams = null,
            linuxUnverifiedReason = "Sound server refused to release Audio0 (device busy)",
        )
        assertFalse(busy.outputInfo.bitPerfect)
        assertTrue("device busy" in busy.outputInfo.note.orEmpty())

        // Rate converted 96 -> 48 kHz in hw_params
        val resampled = MpvBitPerfectBridge.evaluate(
            codec = "FLAC", bitrateKbps = 3000,
            srcFmt = "s32", srcRate = 96000, srcCh = 2,
            outFmt = "s32", outRate = 96000, outCh = 2,
            ao = "alsa", exclusiveNow = true, exclusiveRequested = true,
            deviceName = "DAC", effects = emptyList(),
            isLinux = true, linuxAlsaDirectVerified = true,
            linuxHwParams = hw96.copy(rateHz = 48000),
        )
        assertFalse(resampled.outputInfo.bitPerfect)
        assertTrue("96000 Hz -> 48000 Hz" in resampled.outputInfo.note.orEmpty())

        // Volume below 100%
        val lowVol = MpvBitPerfectBridge.evaluate(
            codec = "FLAC", bitrateKbps = 3000,
            srcFmt = "s32", srcRate = 96000, srcCh = 2,
            outFmt = "s32", outRate = 96000, outCh = 2,
            ao = "alsa", exclusiveNow = true, exclusiveRequested = true,
            deviceName = "DAC", effects = listOf("Volume 70%"),
            isLinux = true, linuxAlsaDirectVerified = true, linuxHwParams = hw96,
        )
        assertFalse(lowVol.outputInfo.bitPerfect)
        assertTrue("Volume 70%" in lowVol.outputInfo.note.orEmpty())

        // EQ on
        val eqOn = MpvBitPerfectBridge.evaluate(
            codec = "FLAC", bitrateKbps = 3000,
            srcFmt = "s32", srcRate = 96000, srcCh = 2,
            outFmt = "s32", outRate = 96000, outCh = 2,
            ao = "alsa", exclusiveNow = true, exclusiveRequested = true,
            deviceName = "DAC", effects = listOf("Equalizer"),
            isLinux = true, linuxAlsaDirectVerified = true, linuxHwParams = hw96,
        )
        assertFalse(eqOn.outputInfo.bitPerfect)
        assertTrue("Equalizer" in eqOn.outputInfo.note.orEmpty())
    }

    @Test
    fun reservationContractTracksAcquireAndRelease() {
        val fakeRes = object : AudioDeviceReservation {
            var acquired = mutableSetOf<Int>()
            var deny = false
            override fun acquire(cardIndex: Int, priority: Int): AudioDeviceReservation.ReservationResult {
                if (deny) return AudioDeviceReservation.ReservationResult(false, "device busy")
                acquired += cardIndex
                return AudioDeviceReservation.ReservationResult(true)
            }
            override fun release(cardIndex: Int) { acquired -= cardIndex }
            override fun releaseAll() { acquired.clear() }
        }
        assertTrue(fakeRes.acquire(1).granted)
        assertEquals(setOf(1), fakeRes.acquired)
        fakeRes.releaseAll()
        assertTrue(fakeRes.acquired.isEmpty())
        fakeRes.deny = true
        assertFalse(fakeRes.acquire(1).granted)
    }

    @Test
    fun realMpvAlsaDirectTestSkipsVisiblyWhenNoFreeDirectDevice() {
        org.junit.Assume.assumeTrue("Linux only", io.max.paperplay.platform.linux.LinuxPaths.isLinux())
        val lib = MpvLoader.lib
        org.junit.Assume.assumeNotNull("libmpv not available", lib)
        val freeCard = LinuxAlsaProbe.findDirectHwDevices().firstOrNull { dev ->
            val st = File("/proc/asound/card${dev.cardIndex}/pcm${dev.pcmIndex}p/sub0/status")
            st.isFile && st.readText().trim().equals("closed", ignoreCase = true)
        }
        org.junit.Assume.assumeNotNull("No free unheld direct ALSA hardware device on this machine", freeCard)
        val engine = MpvPlayerEngine(lib!!)
        try {
            engine.setOutputDevice(freeCard!!.mpvDeviceSpec)
            engine.setExclusiveOutput(true)
            assertTrue(engine.supportsBitPerfect)
        } finally {
            engine.release()
        }
    }
}
