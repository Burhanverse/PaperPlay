package io.max.paperplay.core.recs

import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.player.BitPerfectStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioFeatureBackfillGateTest {
    @Test
    fun shouldRunAudioFeatureBackfillRespectsChargingAndBitPerfectUsbExclusiveStates() {
        assertTrue(shouldRunAudioFeatureBackfill(canRunHeavy = true, bitPerfectStatus = BitPerfectStatus.Off, usbExclusivePlaying = false))
        assertTrue(shouldRunAudioFeatureBackfill(canRunHeavy = true, bitPerfectStatus = BitPerfectStatus.Standby(), usbExclusivePlaying = false))
        assertTrue(shouldRunAudioFeatureBackfill(canRunHeavy = true, bitPerfectStatus = BitPerfectStatus.Bypassed("speed"), usbExclusivePlaying = false))
        assertTrue(shouldRunAudioFeatureBackfill(canRunHeavy = true, bitPerfectStatus = BitPerfectStatus.Fallback("route"), usbExclusivePlaying = false))

        assertFalse(shouldRunAudioFeatureBackfill(canRunHeavy = false, bitPerfectStatus = BitPerfectStatus.Off, usbExclusivePlaying = false))
        assertFalse(
            shouldRunAudioFeatureBackfill(
                canRunHeavy = true,
                bitPerfectStatus = BitPerfectStatus.Active("USB Bit-Perfect", 96_000, 24, "DAC"),
                usbExclusivePlaying = false,
            ),
        )
        assertFalse(
            shouldRunAudioFeatureBackfill(
                canRunHeavy = true,
                bitPerfectStatus = BitPerfectStatus.DirectWithEq("USB Direct + EQ", 96_000, 32, "DAC"),
                usbExclusivePlaying = false,
            ),
        )
        assertFalse(
            shouldRunAudioFeatureBackfill(
                canRunHeavy = true,
                bitPerfectStatus = BitPerfectStatus.Off,
                usbExclusivePlaying = true,
            ),
        )
    }

    @Test
    fun backfillLoopPausesWhileUsbExclusiveIsActiveAndResumesWhenReleased() = runBlocking {
        val driver = libraryDriver()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var bpStatus: BitPerfectStatus = BitPerfectStatus.Active("USB Bit-Perfect", 96_000, 24, "DAC")
        var usbPlaying = true
        val pathLookups = mutableListOf<String>()
        try {
            val store = AudioFeatureStore(
                driver = driver,
                scope = scope,
                clock = { 1_000L },
                canRun = { shouldRunAudioFeatureBackfill(canRunHeavy = true, bitPerfectStatus = bpStatus, usbExclusivePlaying = usbPlaying) },
                pathOf = { uid -> pathLookups += uid; null },
                pauseCheckMs = 20L,
            )
            store.startBackfill { listOf("s1", "s2") }
            if (store.supported) {
                delay(100)
                assertTrue(pathLookups.isEmpty(), "backfill must stay paused while USB bit-perfect is active")
                bpStatus = BitPerfectStatus.Off
                usbPlaying = false
                var tries = 0
                while (pathLookups.size < 2 && tries++ < 50) delay(20)
                assertTrue(pathLookups.containsAll(listOf("s1", "s2")))
            }
        } finally {
            scope.cancel()
            driver.close()
        }
    }
}
