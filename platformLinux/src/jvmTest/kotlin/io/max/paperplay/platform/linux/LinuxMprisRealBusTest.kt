package io.max.paperplay.platform.linux

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import org.junit.Assume.assumeTrue
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LinuxMprisRealBusTest {

    private class PrivateSessionBus : AutoCloseable {
        val process: Process
        val address: String

        init {
            val pb = ProcessBuilder("dbus-daemon", "--session", "--nofork", "--nopidfile", "--print-address")
            pb.redirectErrorStream(true)
            process = pb.start()
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            address = reader.readLine()?.trim().orEmpty()
            require(address.isNotBlank()) { "dbus-daemon did not print an address" }
        }

        override fun close() {
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
            }
        }
    }

    private fun dbusDaemonAvailable(): Boolean = runCatching {
        val p = ProcessBuilder("dbus-daemon", "--version").start()
        p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    @Test
    fun realBusMprisPropertiesMethodsSettersAndSignals() {
        assumeTrue("dbus-daemon is not available on PATH", dbusDaemonAvailable())

        PrivateSessionBus().use { busDaemon ->
            val artDir = Files.createTempDirectory("mpris-realbus-art").toFile()
            try {
                val calls = CopyOnWriteArrayList<String>()
                var setVolumeValue = -1.0
                var setShuffleValue: Boolean? = null
                var setLoopValue: MprisLoopStatus? = null
                var setPositionUsValue = -1L

                LinuxDbus(busAddressOverride = busDaemon.address, callTimeoutMs = 3_000L).use { svcDbus ->
                    val svc = LinuxMprisService(
                        callbacks = MprisCallbacks(
                            onRaise = { calls += "Raise" },
                            onQuit = { calls += "Quit" },
                            onPlay = { calls += "Play" },
                            onPause = { calls += "Pause" },
                            onPlayPause = { calls += "PlayPause" },
                            onStop = { calls += "Stop" },
                            onNext = { calls += "Next" },
                            onPrevious = { calls += "Previous" },
                            onSeekDeltaUs = { d -> calls += "Seek:$d" },
                            onSetPositionUs = { p -> setPositionUsValue = p; calls += "SetPosition:$p" },
                            onSetLoopStatus = { l -> setLoopValue = l; calls += "SetLoop:${l.wire}" },
                            onSetShuffle = { s -> setShuffleValue = s; calls += "SetShuffle:$s" },
                            onSetVolume = { v -> setVolumeValue = v; calls += "SetVolume:$v" },
                        ),
                        bus = DbusMprisBus(svcDbus),
                        artCacheDir = artDir,
                    )
                    svc.use { mpris ->
                        assertTrue(mpris.start(), "LinuxMprisService.start() must succeed on private bus")

                        val clientConn = DBusConnectionBuilder.forAddress(busDaemon.address).withShared(false).build()
                        try {
                            val propChangedLatch = CountDownLatch(1)
                            val seekedLatch = CountDownLatch(1)
                            val observedPropChanges = CopyOnWriteArrayList<String>()
                            var observedSeekedPos = -1L

                            val propSig = clientConn.addSigHandler(Properties.PropertiesChanged::class.java) { sig ->
                                if (sig.path == LinuxMprisService.OBJECT_PATH) {
                                    observedPropChanges.addAll(sig.propertiesChanged.keys)
                                    propChangedLatch.countDown()
                                }
                            }
                            val seekSig = clientConn.addSigHandler(MprisPlayer.Seeked::class.java) { sig ->
                                if (sig.path == LinuxMprisService.OBJECT_PATH) {
                                    observedSeekedPos = sig.Position
                                    seekedLatch.countDown()
                                }
                            }

                            try {
                                mpris.update(
                                    MprisSnapshot(
                                        trackKey = "track-real-1",
                                        title = "Real Bus Track",
                                        artists = listOf("Artist Alpha", "Artist Beta"),
                                        album = "Real Bus Album",
                                        coverPathOrUrl = null,
                                        durationUs = 240_000_000L,
                                        positionUs = 15_000_000L,
                                        playbackStatus = MprisPlaybackStatus.Playing,
                                        loopStatus = MprisLoopStatus.None,
                                        shuffle = false,
                                        volume = 0.8,
                                        canGoNext = true,
                                        canGoPrevious = true,
                                        canSeek = true,
                                    ),
                                )

                                assertTrue(propChangedLatch.await(3, TimeUnit.SECONDS), "Expected PropertiesChanged signal")
                                assertTrue("PlaybackStatus" in observedPropChanges)
                                assertTrue("Metadata" in observedPropChanges)

                                val propsRemote = clientConn.getRemoteObject(
                                    LinuxMprisService.BUS_NAME,
                                    LinuxMprisService.OBJECT_PATH,
                                    Properties::class.java,
                                )
                                val rootRemote = clientConn.getRemoteObject(
                                    LinuxMprisService.BUS_NAME,
                                    LinuxMprisService.OBJECT_PATH,
                                    MprisRoot::class.java,
                                )
                                val playerRemote = clientConn.getRemoteObject(
                                    LinuxMprisService.BUS_NAME,
                                    LinuxMprisService.OBJECT_PATH,
                                    MprisPlayer::class.java,
                                )

                                // Verify GetAll on Root and Player
                                val rootAll = propsRemote.GetAll(LinuxMprisService.ROOT_IFACE)
                                assertEquals("PaperPlay", rootAll["Identity"]?.value)
                                assertEquals("paperplay", rootAll["DesktopEntry"]?.value)
                                assertEquals(true, rootAll["CanQuit"]?.value)
                                assertEquals(true, rootAll["CanRaise"]?.value)

                                val playerAll = propsRemote.GetAll(LinuxMprisService.PLAYER_IFACE)
                                assertEquals("Playing", playerAll["PlaybackStatus"]?.value)
                                assertEquals(0.8, playerAll["Volume"]?.value as Double, 0.001)

                                // Verify individual Properties.Get on complex types (Metadata, SupportedUriSchemes)
                                @Suppress("UNCHECKED_CAST")
                                val schemes = propsRemote.Get<List<String>>(LinuxMprisService.ROOT_IFACE, "SupportedUriSchemes")
                                assertEquals(emptyList<String>(), schemes)

                                @Suppress("UNCHECKED_CAST")
                                val meta = propsRemote.Get<Map<String, Any>>(LinuxMprisService.PLAYER_IFACE, "Metadata")
                                fun unwrap(v: Any?): Any? = if (v is Variant<*>) v.value else v
                                val trackId = unwrap(meta["mpris:trackid"]) as? DBusPath
                                assertEquals(LinuxMprisService.trackPathFor("track-real-1"), trackId?.path)
                                assertEquals(240_000_000L, unwrap(meta["mpris:length"]))
                                assertEquals("Real Bus Track", unwrap(meta["xesam:title"]))
                                assertEquals(listOf("Artist Alpha", "Artist Beta"), unwrap(meta["xesam:artist"]))
                                assertEquals("Real Bus Album", unwrap(meta["xesam:album"]))

                                val pos = propsRemote.Get<Long>(LinuxMprisService.PLAYER_IFACE, "Position")
                                assertTrue(pos >= 15_000_000L, "Position should be >= 15s")

                                // Methods
                                rootRemote.Raise()
                                playerRemote.Play()
                                playerRemote.Pause()
                                playerRemote.PlayPause()
                                playerRemote.Stop()
                                playerRemote.Next()
                                playerRemote.Previous()
                                playerRemote.Seek(5_000_000L)
                                playerRemote.SetPosition(DBusPath(LinuxMprisService.trackPathFor("track-real-1")), 42_000_000L)
                                assertFailsWith<DBusExecutionException> {
                                    playerRemote.OpenUri("file:///tmp/x.mp3")
                                }
                                rootRemote.Quit()

                                // Setters
                                propsRemote.Set(LinuxMprisService.PLAYER_IFACE, "Volume", Variant(0.45))
                                propsRemote.Set(LinuxMprisService.PLAYER_IFACE, "Shuffle", Variant(true))
                                propsRemote.Set(LinuxMprisService.PLAYER_IFACE, "LoopStatus", Variant("Playlist"))

                                assertTrue("Raise" in calls)
                                assertTrue("Play" in calls)
                                assertTrue("Pause" in calls)
                                assertTrue("PlayPause" in calls)
                                assertTrue("Stop" in calls)
                                assertTrue("Next" in calls)
                                assertTrue("Previous" in calls)
                                assertTrue("Seek:5000000" in calls)
                                assertEquals(42_000_000L, setPositionUsValue)
                                assertEquals(0.45, setVolumeValue, 0.001)
                                assertEquals(true, setShuffleValue)
                                assertEquals(MprisLoopStatus.Playlist, setLoopValue)
                                assertTrue("Quit" in calls)

                                // Seeked signal
                                mpris.notifySeeked(42_000_000L)
                                assertTrue(seekedLatch.await(3, TimeUnit.SECONDS), "Expected Seeked signal")
                                assertEquals(42_000_000L, observedSeekedPos)
                            } finally {
                                runCatching { propSig.close() }
                                runCatching { seekSig.close() }
                            }
                        } finally {
                            runCatching { clientConn.close() }
                        }
                    }
                }
            } finally {
                artDir.deleteRecursively()
            }
        }
    }
}
