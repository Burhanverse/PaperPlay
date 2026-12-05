package io.max.paperplay.platform.linux

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.security.MessageDigest

enum class MprisPlaybackStatus(val wire: String) {
    Playing("Playing"),
    Paused("Paused"),
    Stopped("Stopped"),
}

enum class MprisLoopStatus(val wire: String) {
    None("None"),
    Track("Track"),
    Playlist("Playlist"),
}

data class MprisSnapshot(
    val trackKey: String = "",
    val title: String = "",
    val artists: List<String> = emptyList(),
    val album: String = "",
    val coverPathOrUrl: String? = null,
    val durationUs: Long = 0L,
    val positionUs: Long = 0L,
    val playbackStatus: MprisPlaybackStatus = MprisPlaybackStatus.Stopped,
    val loopStatus: MprisLoopStatus = MprisLoopStatus.None,
    val shuffle: Boolean = false,
    val volume: Double = 1.0,
    val canGoNext: Boolean = false,
    val canGoPrevious: Boolean = false,
    val canSeek: Boolean = false,
)

data class MprisCallbacks(
    val onRaise: () -> Unit = {},
    val onQuit: () -> Unit = {},
    val onPlay: () -> Unit = {},
    val onPause: () -> Unit = {},
    val onPlayPause: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onSeekDeltaUs: (Long) -> Unit = {},
    val onSetPositionUs: (Long) -> Unit = {},
    val onSetLoopStatus: (MprisLoopStatus) -> Unit = {},
    val onSetShuffle: (Boolean) -> Unit = {},
    val onSetVolume: (Double) -> Unit = {},
)

/** Abstraction over the session bus for exporting MPRIS and emitting signals (fakeable in tests). */
interface MprisBus : AutoCloseable {
    fun start(busName: String, objectPath: String, root: Any): Boolean
    fun emitPropertiesChanged(objectPath: String, iface: String, changed: Map<String, Any>)
    fun emitSeeked(objectPath: String, positionUs: Long)
    fun release(busName: String, objectPath: String)
    override fun close() {}
}

class DbusMprisBus(
    private val dbus: LinuxDbus = LinuxDbus.shared,
    private val log: (String) -> Unit = {},
) : MprisBus {
    private var exported = false

    override fun start(busName: String, objectPath: String, root: Any): Boolean {
        if (!dbus.isAvailable()) {
            log("MPRIS skipped: D-Bus session bus unavailable (${dbus.lastError ?: "unknown error"})")
            return false
        }
        return runCatching {
            dbus.withConnection { conn ->
                runCatching { conn.unExportObject(objectPath) }
                conn.exportObject(objectPath, root as DBusInterface)
                val bus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
                val rc = bus.RequestName(busName, UInt32(0L)).toInt()
                exported = (rc == 1 || rc == 4)
                if (!exported) {
                    runCatching { conn.unExportObject(objectPath) }
                    log("MPRIS skipped: RequestName($busName) returned $rc")
                }
                exported
            }
        }.onFailure { t ->
            log("MPRIS D-Bus start failed: ${t::class.simpleName}: ${t.message}")
        }.getOrDefault(false)
    }

    override fun emitPropertiesChanged(objectPath: String, iface: String, changed: Map<String, Any>) {
        if (!exported || changed.isEmpty()) return
        runCatching {
            val conn = dbus.ensureConnected()
            val variants = changed.mapValues { (_, v) -> toVariant(v) }
            conn.sendMessage(Properties.PropertiesChanged(objectPath, iface, variants, emptyList()))
        }
    }

    override fun emitSeeked(objectPath: String, positionUs: Long) {
        if (!exported) return
        runCatching {
            val conn = dbus.ensureConnected()
            conn.sendMessage(MprisPlayer.Seeked(objectPath, positionUs))
        }
    }

    override fun release(busName: String, objectPath: String) {
        if (!exported) return
        exported = false
        runCatching {
            val conn = dbus.ensureConnected()
            runCatching { conn.unExportObject(objectPath) }
            val bus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
            bus.ReleaseName(busName)
        }
    }

    private fun toVariant(value: Any): Variant<*> = when (value) {
        is Variant<*> -> value
        is Map<*, *> -> {
            @Suppress("UNCHECKED_CAST")
            val m = value as Map<String, Variant<*>>
            Variant(m, "a{sv}")
        }
        else -> Variant(value)
    }
}

@DBusInterfaceName("org.mpris.MediaPlayer2")
interface MprisRoot : DBusInterface {
    fun Raise()
    fun Quit()
}

@DBusInterfaceName("org.mpris.MediaPlayer2.Player")
interface MprisPlayer : DBusInterface {
    fun Next()
    fun Previous()
    fun Pause()
    fun PlayPause()
    fun Stop()
    fun Play()
    fun Seek(Offset: Long)
    fun SetPosition(TrackId: DBusPath, Position: Long)
    fun OpenUri(Uri: String)

    class Seeked(path: String, val Position: Long) : DBusSignal(path, Position)
}

/**
 * MPRIS v2 service (`org.mpris.MediaPlayer2.paperplay`) over [MprisBus].
 * Zero timers while paused, idle, or playing: `Position` is computed on demand.
 */
class LinuxMprisService(
    private val callbacks: MprisCallbacks,
    private val bus: MprisBus = DbusMprisBus(),
    private val artCacheDir: File = File(LinuxPaths.current.cacheDir, "mpris-art"),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val lock = Any()
    private var started = false
    private var snapshot = MprisSnapshot()
    private var positionAnchorMs = clockMs()
    private var lastArtSource: String? = null
    private var lastArtUri: String? = null

    fun start(): Boolean = synchronized(lock) {
        if (started) return true
        val ok = bus.start(BUS_NAME, OBJECT_PATH, DbusEndpoint())
        if (!ok) {
            log("MPRIS disabled: D-Bus session bus unavailable or name already owned")
            return false
        }
        started = true
        return true
    }

    fun update(next: MprisSnapshot) = synchronized(lock) {
        val prev = snapshot
        val artUri = resolveArtUriLocked(next.coverPathOrUrl)
        snapshot = next
        positionAnchorMs = clockMs()
        if (!started) return

        val playerChanged = linkedMapOf<String, Any>()
        if (prev.playbackStatus != next.playbackStatus ||
            prev.trackKey != next.trackKey ||
            prev.canGoNext != next.canGoNext ||
            prev.canGoPrevious != next.canGoPrevious
        ) {
            val hasTrack = next.trackKey.isNotBlank()
            playerChanged["PlaybackStatus"] = next.playbackStatus.wire
            playerChanged["CanPlay"] = hasTrack
            playerChanged["CanPause"] = hasTrack
            playerChanged["CanGoNext"] = next.canGoNext
            playerChanged["CanGoPrevious"] = next.canGoPrevious
            playerChanged["CanSeek"] = hasTrack && next.canSeek
        }
        if (prev.loopStatus != next.loopStatus) {
            playerChanged["LoopStatus"] = next.loopStatus.wire
        }
        if (prev.shuffle != next.shuffle) {
            playerChanged["Shuffle"] = next.shuffle
        }
        if (kotlin.math.abs(prev.volume - next.volume) > 0.005) {
            playerChanged["Volume"] = next.volume.coerceIn(0.0, 1.0)
        }
        if (prev.trackKey != next.trackKey ||
            prev.title != next.title ||
            prev.artists != next.artists ||
            prev.album != next.album ||
            prev.durationUs != next.durationUs ||
            prev.coverPathOrUrl != next.coverPathOrUrl
        ) {
            playerChanged["Metadata"] = buildMetadataVariants(next, artUri)
        }

        if (playerChanged.isNotEmpty()) {
            bus.emitPropertiesChanged(OBJECT_PATH, PLAYER_IFACE, playerChanged)
        }
    }

    fun notifySeeked(positionUs: Long) = synchronized(lock) {
        snapshot = snapshot.copy(positionUs = positionUs.coerceAtLeast(0L))
        positionAnchorMs = clockMs()
        if (started) {
            bus.emitSeeked(OBJECT_PATH, snapshot.positionUs)
        }
    }

    fun currentPositionUs(): Long = synchronized(lock) {
        val base = snapshot.positionUs.coerceAtLeast(0L)
        if (snapshot.playbackStatus != MprisPlaybackStatus.Playing) return base
        val elapsedUs = ((clockMs() - positionAnchorMs).coerceAtLeast(0L)) * 1_000L
        val pos = base + elapsedUs
        return if (snapshot.durationUs > 0L) pos.coerceAtMost(snapshot.durationUs) else pos
    }

    fun currentTrackObjectPath(): String = synchronized(lock) {
        trackPathFor(snapshot.trackKey)
    }

    fun getRootProperties(): Map<String, Any> = mapOf(
        "CanQuit" to true,
        "CanRaise" to true,
        "HasTrackList" to false,
        "Identity" to "PaperPlay",
        "DesktopEntry" to "paperplay",
        "SupportedUriSchemes" to emptyList<String>(),
        "SupportedMimeTypes" to emptyList<String>(),
    )

    fun getPlayerProperties(): Map<String, Any> = synchronized(lock) {
        val hasTrack = snapshot.trackKey.isNotBlank()
        mapOf(
            "PlaybackStatus" to snapshot.playbackStatus.wire,
            "LoopStatus" to snapshot.loopStatus.wire,
            "Rate" to 1.0,
            "Shuffle" to snapshot.shuffle,
            "Metadata" to buildMetadataVariants(snapshot, lastArtUri),
            "Volume" to snapshot.volume.coerceIn(0.0, 1.0),
            "Position" to currentPositionUs(),
            "MinimumRate" to 1.0,
            "MaximumRate" to 1.0,
            "CanGoNext" to snapshot.canGoNext,
            "CanGoPrevious" to snapshot.canGoPrevious,
            "CanPlay" to hasTrack,
            "CanPause" to hasTrack,
            "CanSeek" to (hasTrack && snapshot.canSeek),
            "CanControl" to true,
        )
    }

    fun handleSetPosition(trackIdPath: String, positionUs: Long) {
        val expected = synchronized(lock) { trackPathFor(snapshot.trackKey) }
        if (trackIdPath != expected || positionUs < 0L) return
        val dur = synchronized(lock) { snapshot.durationUs }
        if (dur > 0L && positionUs > dur) return
        callbacks.onSetPositionUs(positionUs)
    }

    private fun resolveArtUriLocked(coverPathOrUrl: String?): String? {
        if (coverPathOrUrl.isNullOrBlank()) {
            cleanupArtDir()
            lastArtSource = null
            lastArtUri = null
            return null
        }
        if (coverPathOrUrl == lastArtSource && lastArtUri != null) {
            return lastArtUri
        }
        lastArtSource = coverPathOrUrl
        if (coverPathOrUrl.startsWith("http://") || coverPathOrUrl.startsWith("https://")) {
            lastArtUri = coverPathOrUrl
            return lastArtUri
        }
        val src = File(coverPathOrUrl.removePrefix("file://"))
        if (!src.isFile) {
            lastArtUri = null
            return null
        }
        return runCatching {
            artCacheDir.mkdirs()
            val ext = src.extension.ifBlank { "jpg" }
            val digest = MessageDigest.getInstance("SHA-1")
                .digest("${src.absolutePath}:${src.lastModified()}:${src.length()}".toByteArray())
                .joinToString("") { "%02x".format(it) }
            val dest = File(artCacheDir, "art_$digest.$ext")
            if (!dest.isFile) {
                artCacheDir.listFiles().orEmpty().forEach { if (it.name != dest.name) it.delete() }
                src.copyTo(dest, overwrite = true)
            }
            dest.toURI().toString().also { lastArtUri = it }
        }.getOrNull()
    }

    private fun cleanupArtDir() {
        runCatching { artCacheDir.listFiles().orEmpty().forEach { it.delete() } }
    }

    private fun buildMetadataVariants(snap: MprisSnapshot, artUri: String?): Map<String, Variant<*>> {
        if (snap.trackKey.isBlank()) {
            return mapOf("mpris:trackid" to Variant(DBusPath("/org/mpris/MediaPlayer2/TrackList/NoTrack")))
        }
        val out = linkedMapOf<String, Variant<*>>()
        out["mpris:trackid"] = Variant(DBusPath(trackPathFor(snap.trackKey)))
        if (snap.durationUs > 0L) {
            out["mpris:length"] = Variant(snap.durationUs)
        }
        if (!artUri.isNullOrBlank()) {
            out["mpris:artUrl"] = Variant(artUri)
        }
        out["xesam:title"] = Variant(snap.title)
        val artistList = snap.artists.filter { it.isNotBlank() }.ifEmpty { listOf("Unknown artist") }
        out["xesam:artist"] = Variant(artistList, "as")
        if (snap.album.isNotBlank()) {
            out["xesam:album"] = Variant(snap.album)
        }
        return out
    }

    override fun close() = synchronized(lock) {
        if (started) {
            bus.release(BUS_NAME, OBJECT_PATH)
            started = false
        }
        cleanupArtDir()
        bus.close()
    }

    private inner class DbusEndpoint : MprisRoot, MprisPlayer, Properties {
        override fun isRemote(): Boolean = false
        override fun getObjectPath(): String = OBJECT_PATH

        override fun Raise() = callbacks.onRaise()
        override fun Quit() = callbacks.onQuit()

        override fun Next() = callbacks.onNext()
        override fun Previous() = callbacks.onPrevious()
        override fun Pause() = callbacks.onPause()
        override fun PlayPause() = callbacks.onPlayPause()
        override fun Stop() = callbacks.onStop()
        override fun Play() = callbacks.onPlay()
        override fun Seek(Offset: Long) = callbacks.onSeekDeltaUs(Offset)
        override fun SetPosition(TrackId: DBusPath, Position: Long) = handleSetPosition(TrackId.path, Position)
        override fun OpenUri(Uri: String) {
            throw DBusExecutionException("OpenUri is not supported")
        }

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            val map = when (interfaceName) {
                ROOT_IFACE -> getRootProperties()
                PLAYER_IFACE -> getPlayerProperties()
                else -> throw DBusExecutionException("Unknown interface $interfaceName")
            }
            val raw = map[propertyName]
                ?: throw DBusExecutionException("Unknown property $interfaceName.$propertyName")
            return toDbusValue(raw) as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) {
            if (interfaceName != PLAYER_IFACE) return
            when (propertyName) {
                "LoopStatus" -> {
                    val v = (value as? String)?.let { s -> MprisLoopStatus.entries.firstOrNull { it.wire == s } }
                    if (v != null) callbacks.onSetLoopStatus(v)
                }
                "Shuffle" -> (value as? Boolean)?.let(callbacks.onSetShuffle)
                "Volume" -> (value as? Number)?.toDouble()?.let { callbacks.onSetVolume(it.coerceIn(0.0, 1.0)) }
            }
        }

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> {
            val raw = when (interfaceName) {
                ROOT_IFACE -> getRootProperties()
                PLAYER_IFACE -> getPlayerProperties()
                else -> emptyMap()
            }
            return raw.mapValues { (_, v) -> toVariantValue(v) }
        }

        private fun toDbusValue(v: Any): Any = when (v) {
            is Variant<*> -> v
            is Map<*, *> -> toVariantValue(v)
            is List<*> -> toVariantValue(v)
            else -> v
        }

        @Suppress("UNCHECKED_CAST")
        private fun toVariantValue(v: Any): Variant<*> = when (v) {
            is Variant<*> -> v
            is Map<*, *> -> Variant(v as Map<String, Variant<*>>, "a{sv}")
            is List<*> -> Variant(v as List<String>, "as")
            else -> Variant(v)
        }
    }

    companion object {
        const val BUS_NAME = "org.mpris.MediaPlayer2.paperplay"
        const val OBJECT_PATH = "/org/mpris/MediaPlayer2"
        const val ROOT_IFACE = "org.mpris.MediaPlayer2"
        const val PLAYER_IFACE = "org.mpris.MediaPlayer2.Player"

        fun trackPathFor(trackKey: String): String {
            if (trackKey.isBlank()) return "/org/mpris/MediaPlayer2/TrackList/NoTrack"
            val hex = trackKey.encodeToByteArray().joinToString("") { "%02x".format(it) }.take(48)
            return "/io/max/paperplay/track/t_$hex"
        }
    }
}
