package io.max.paperplay.platform.linux

import org.freedesktop.dbus.types.Variant
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakeMprisBus(var allowStart: Boolean = true) : MprisBus {
    var startedName: String? = null
    var releasedName: String? = null
    val propChanges = mutableListOf<Map<String, Any>>()
    val seekedPositions = mutableListOf<Long>()

    override fun start(busName: String, objectPath: String, root: Any): Boolean {
        if (!allowStart) return false
        startedName = busName
        return true
    }

    override fun emitPropertiesChanged(objectPath: String, iface: String, changed: Map<String, Any>) {
        propChanges += changed
    }

    override fun emitSeeked(objectPath: String, positionUs: Long) {
        seekedPositions += positionUs
    }

    override fun release(busName: String, objectPath: String) {
        releasedName = busName
    }
}

class LinuxMprisTest {
    @Test
    fun mapsMetadataNonAsciiEmptyArtistArtUrlAndChangeOnlySignals() {
        val cacheDir = Files.createTempDirectory("paperplay-mpris-art").toFile()
        val cover = Files.createTempFile("paperplay-cover", ".jpg").toFile().apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val bus = FakeMprisBus()
        var nowMs = 1_000L
        try {
            val svc = LinuxMprisService(
                callbacks = MprisCallbacks(),
                bus = bus,
                artCacheDir = cacheDir,
                clockMs = { nowMs },
            )
            assertTrue(svc.start())
            assertEquals(LinuxMprisService.BUS_NAME, bus.startedName)

            val snap1 = MprisSnapshot(
                trackKey = "song-1-日本語",
                title = "夜に駆ける",
                artists = emptyList(),
                album = "THE BOOK",
                coverPathOrUrl = cover.absolutePath,
                durationUs = 240_000_000L,
                positionUs = 10_000_000L,
                playbackStatus = MprisPlaybackStatus.Playing,
                loopStatus = MprisLoopStatus.Playlist,
                shuffle = true,
                volume = 0.8,
                canGoNext = true,
                canGoPrevious = false,
                canSeek = true,
            )
            svc.update(snap1)
            assertEquals(1, bus.propChanges.size)
            val props = svc.getPlayerProperties()
            @Suppress("UNCHECKED_CAST")
            val meta = props["Metadata"] as Map<String, Variant<*>>
            assertEquals("夜に駆ける", meta["xesam:title"]?.value)
            assertEquals(listOf("Unknown artist"), meta["xesam:artist"]?.value)
            val artUrl = meta["mpris:artUrl"]?.value as String
            assertTrue(artUrl.startsWith("file:"))
            assertEquals(true, props["Shuffle"])
            assertEquals("Playlist", props["LoopStatus"])

            // Identical update must emit ZERO PropertiesChanged signals
            svc.update(snap1)
            assertEquals(1, bus.propChanges.size)

            // Position advances on demand without timers while Playing
            nowMs += 2_500L
            assertEquals(12_500_000L, svc.currentPositionUs())

            // Paused -> position stays frozen
            svc.update(snap1.copy(playbackStatus = MprisPlaybackStatus.Paused, positionUs = 12_500_000L))
            nowMs += 5_000L
            assertEquals(12_500_000L, svc.currentPositionUs())

            svc.close()
            assertEquals(LinuxMprisService.BUS_NAME, bus.releasedName)
            assertTrue(cacheDir.listFiles().orEmpty().isEmpty(), "art cache must be cleaned on close")
        } finally {
            cover.delete()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun validatesTrackIdOnSetPositionAndHandlesNoBusQuietly() {
        var seekedTo = -1L
        val bus = FakeMprisBus()
        val svc = LinuxMprisService(
            callbacks = MprisCallbacks(onSetPositionUs = { seekedTo = it }),
            bus = bus,
        )
        assertTrue(svc.start())
        svc.update(MprisSnapshot(trackKey = "u-42", durationUs = 60_000_000L, canSeek = true))

        // Mismatched trackId ignored
        svc.handleSetPosition("/io/max/paperplay/track/wrong", 5_000_000L)
        assertEquals(-1L, seekedTo)

        // Matching trackId triggers callback & Seeked signal
        svc.handleSetPosition(svc.currentTrackObjectPath(), 15_000_000L)
        assertEquals(15_000_000L, seekedTo)
        svc.notifySeeked(15_000_000L)
        assertEquals(listOf(15_000_000L), bus.seekedPositions)

        // No bus -> disabled quietly with a log line
        val logs = mutableListOf<String>()
        val noBusSvc = LinuxMprisService(MprisCallbacks(), bus = FakeMprisBus(allowStart = false), log = { logs += it })
        assertFalse(noBusSvc.start())
        assertTrue(logs.any { "MPRIS disabled" in it })
    }
}
