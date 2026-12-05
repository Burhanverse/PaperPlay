package io.max.paperplay.platform.linux

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LinuxAlsaProbeTest {
    @Test
    fun parsesCardsAndPreservesStableKeyAcrossCardIndexShifts() {
        val cardsV1 = """
             0 [sofhdadsp      ]: sof-hda-dsp - sof-hda-dsp
                                  Micro_StarInternationalCo.Ltd.-Modern14C11M-REV1.0-MS_14J3
             1 [DX3Pro         ]: USB-Audio - Topping DX3 Pro+
                                  Topping DX3 Pro+ at usb-0000:00:14.0-1, high speed
        """.trimIndent()
        val cardsV2 = """
             0 [sofhdadsp      ]: sof-hda-dsp - sof-hda-dsp
                                  Micro_StarInternationalCo.Ltd.-Modern14C11M-REV1.0-MS_14J3
             3 [DX3Pro         ]: USB-Audio - Topping DX3 Pro+
                                  Topping DX3 Pro+ at usb-0000:00:14.0-1, high speed
        """.trimIndent()

        val parsed1 = LinuxAlsaProbe.parseCards(cardsV1) { idx, child ->
            when {
                idx == 1 && child == "id" -> "DX3Pro\n"
                idx == 1 && child == "usbid" -> "152a:8750\n"
                idx == 0 && child == "id" -> "sofhdadsp\n"
                else -> null
            }
        }
        val parsed2 = LinuxAlsaProbe.parseCards(cardsV2) { idx, child ->
            when {
                idx == 3 && child == "id" -> "DX3Pro\n"
                idx == 3 && child == "usbid" -> "152a:8750\n"
                idx == 0 && child == "id" -> "sofhdadsp\n"
                else -> null
            }
        }

        assertEquals(2, parsed1.size)
        assertEquals("usb:152a:8750:DX3Pro", parsed1[1].stableKey)
        assertEquals(parsed1[1].stableKey, parsed2[1].stableKey)
        assertEquals("alsa:sofhdadsp", parsed1[0].stableKey)
    }

    @Test
    fun parsesStatusAndHwParamsAndVerifiesPidOwnership() {
        val root = Files.createTempDirectory("paperplay-asound").toFile()
        try {
            File(root, "cards").writeText(
                " 2 [USB_DAC]: USB-Audio - Test DAC\n" +
                    "              Test DAC at usb-0000:00:14.0-2, high speed\n",
            )
            val card2 = File(root, "card2").apply { mkdirs() }
            File(card2, "id").writeText("USB_DAC\n")
            File(card2, "usbid").writeText("20b1:3066\n")
            val sub0 = File(card2, "pcm0p/sub0").apply { mkdirs() }
            File(card2, "pcm0p/info").writeText("name: USB Audio\n")

            val myPid = 98765L
            File(sub0, "status").writeText(
                """
                state: RUNNING
                owner_pid   : $myPid
                trigger_time: 12345.678
                """.trimIndent(),
            )
            File(sub0, "hw_params").writeText(
                """
                access: MMAP_INTERLEAVED
                format: S24_3LE
                subformat: STD
                channels: 2
                rate: 96000 (96000/1)
                """.trimIndent(),
            )

            val ok = LinuxAlsaProbe.verifyActiveOwnership(ourPid = myPid, targetCardIndex = 2, targetPcmIndex = 0, asoundRoot = root)
            assertTrue(ok.verified)
            assertEquals(96000, ok.hwParams?.rateHz)
            assertEquals(24, ok.hwParams?.bitDepth)
            assertEquals(24, ok.hwParams?.containerBits)
            assertEquals(2, ok.hwParams?.channels)
            assertFalse(ok.hwParams?.isFloat == true)

            // Wrong PID (e.g. PipeWire owns the PCM) must fail verification.
            val wrongPid = LinuxAlsaProbe.verifyActiveOwnership(ourPid = 11111L, targetCardIndex = 2, targetPcmIndex = 0, asoundRoot = root)
            assertFalse(wrongPid.verified)
            assertNotEquals(null, wrongPid.reason)

            // Closed hw_params must fail verification.
            File(sub0, "status").writeText("closed\n")
            File(sub0, "hw_params").writeText("closed\n")
            val closed = LinuxAlsaProbe.verifyActiveOwnership(ourPid = myPid, targetCardIndex = 2, targetPcmIndex = 0, asoundRoot = root)
            assertFalse(closed.verified)
        } finally {
            root.deleteRecursively()
        }
    }
}
