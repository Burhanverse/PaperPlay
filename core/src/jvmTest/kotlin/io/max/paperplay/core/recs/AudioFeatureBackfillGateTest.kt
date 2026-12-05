package io.max.paperplay.core.recs

import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.player.BitPerfectStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun backfillPausesMidRunWhenChargingStopsOrUsbExclusiveStartsAndResumes() = runBlocking {
        val driver = libraryDriver()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var fakeClockMs = 1_000L
        var charging = true
        var bpStatus: BitPerfectStatus = BitPerfectStatus.Off
        var usbPlaying = false
        val analyzed = java.util.concurrent.CopyOnWriteArrayList<String>()
        var pausePollsForS2 = 0
        var pausePollsForS3 = 0
        val allDone = CompletableDeferred<Unit>()

        try {
            val store = AudioFeatureStore(
                driver = driver,
                scope = scope,
                clock = { fakeClockMs },
                canRun = {
                    shouldRunAudioFeatureBackfill(
                        canRunHeavy = charging,
                        bitPerfectStatus = bpStatus,
                        usbExclusivePlaying = usbPlaying,
                    )
                },
                pathOf = { uid -> "/fake/$uid.flac" },
                pauseCheckMs = 60_000L,
                betweenSongsMs = 500L,
                featureVersionOverride = 1,
                analyzer = { path ->
                    val uid = path.substringAfterLast('/').substringBefore('.')
                    analyzed += uid
                    when (uid) {
                        // Flip charging off right after s1 finishes -> s2 must pause mid-run.
                        "s1" -> charging = false
                        // Flip USB Direct + EQ on right after s2 finishes -> s3 must pause mid-run.
                        "s2" -> {
                            bpStatus = BitPerfectStatus.DirectWithEq("USB Direct + EQ", 96_000, 32, "DAC")
                            usbPlaying = true
                        }
                        "s3" -> allDone.complete(Unit)
                    }
                    FloatArray(45) { 1f }
                },
                sleeper = { ms ->
                    fakeClockMs += ms
                    if (ms == 60_000L) {
                        if (analyzed.size == 1) {
                            pausePollsForS2++
                            if (pausePollsForS2 >= 3) charging = true
                        } else if (analyzed.size == 2) {
                            pausePollsForS3++
                            if (pausePollsForS3 >= 3) {
                                bpStatus = BitPerfectStatus.Off
                                usbPlaying = false
                            }
                        }
                    }
                },
            )

            assertTrue(store.supported)
            store.startBackfill { listOf("s1", "s2", "s3") }
            withTimeout(5_000) { allDone.await() }
            // The analyzer said s3 is done; its row is written just after it returns.
            withTimeout(5_000) { while (store.count() < 3L) kotlinx.coroutines.delay(10) }
            assertEquals(listOf("s1", "s2", "s3"), analyzed.toList())
            assertEquals(3, pausePollsForS2)
            assertEquals(3, pausePollsForS3)
            assertEquals(3L, store.count())
        } finally {
            scope.cancel()
            driver.close()
        }
    }

    @Test
    fun backfillReChecksGateBeforeMeasureIfBitPerfectStartsDuringPathLookup() = runBlocking {
        val driver = libraryDriver()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var fakeClockMs = 1_000L
        var bpStatus: BitPerfectStatus = BitPerfectStatus.Off
        val analyzed = java.util.concurrent.CopyOnWriteArrayList<String>()
        var pausePolls = 0
        val done = CompletableDeferred<Unit>()

        try {
            val store = AudioFeatureStore(
                driver = driver,
                scope = scope,
                clock = { fakeClockMs },
                canRun = { shouldRunAudioFeatureBackfill(canRunHeavy = true, bitPerfectStatus = bpStatus, usbExclusivePlaying = false) },
                pathOf = { uid ->
                    // Simulate USB Bit-Perfect starting while pathOf() is suspending.
                    if (pausePolls == 0) bpStatus = BitPerfectStatus.Active("USB Bit-Perfect", 96_000, 24, "DAC")
                    "/fake/$uid.flac"
                },
                pauseCheckMs = 60_000L,
                betweenSongsMs = 500L,
                featureVersionOverride = 1,
                analyzer = { path ->
                    analyzed += path.substringAfterLast('/').substringBefore('.')
                    done.complete(Unit)
                    FloatArray(45) { 1f }
                },
                sleeper = { ms ->
                    fakeClockMs += ms
                    if (ms == 60_000L && ++pausePolls >= 2) {
                        bpStatus = BitPerfectStatus.Off
                    }
                },
            )

            store.startBackfill { listOf("s1") }
            withTimeout(5_000) { done.await() }
            assertEquals(2, pausePolls)
            assertEquals(listOf("s1"), analyzed.toList())
        } finally {
            scope.cancel()
            driver.close()
        }
    }
}
