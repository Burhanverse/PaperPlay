package io.max.paperplay.player

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import io.max.paperplay.platform.linux.LinuxLibraryPaths
import java.io.File

/** The part of the libmpv client API the player uses (client.h). All calls are thread safe. */
internal interface MpvLib : Library {
    fun mpv_client_api_version(): NativeLong
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_set_option_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_free(data: Pointer?)
    /** [args] must end with a null entry. */
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_observe_property(ctx: Pointer, replyUserdata: Long, name: String, format: Int): Int
    /** Returns an mpv_event that stays valid until the next call; read it at once. */
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer

    /** Asks for log messages of [minLevel] ("warn", "error"...) as EVENT_LOG_MESSAGE events. */
    fun mpv_request_log_messages(ctx: Pointer, minLevel: String): Int
    fun mpv_wakeup(ctx: Pointer)
    fun mpv_error_string(error: Int): String
}

/** Constants from client.h. */
internal object MpvC {
    const val FORMAT_FLAG = 3
    const val FORMAT_DOUBLE = 5

    const val EVENT_NONE = 0
    const val EVENT_SHUTDOWN = 1
    const val EVENT_LOG_MESSAGE = 2
    const val EVENT_START_FILE = 6
    const val EVENT_END_FILE = 7
    const val EVENT_FILE_LOADED = 8
    const val EVENT_AUDIO_RECONFIG = 18
    const val EVENT_PLAYBACK_RESTART = 21
    const val EVENT_PROPERTY_CHANGE = 22

    const val END_EOF = 0
    const val END_STOP = 2
    const val END_QUIT = 3
    const val END_ERROR = 4
    const val END_REDIRECT = 5
}

internal fun formatMpvApiVersion(raw: Long): String = "${raw ushr 16}.${raw and 0xFFFF}"

internal fun isMpvApiV2(raw: Long): Boolean = (raw ushr 16) == 2L

internal fun isAcceptedLinuxMpvFile(file: File): Boolean = file.isFile && file.name == "libmpv.so.2"

/**
 * Pure discovery helper for Linux `libmpv.so.2`.
 * Priority: `PAPERPLAY_MPV` -> bundled `resources/mpv/linux` (and dev dirs) -> system lib dirs.
 * Only `libmpv.so.2` is accepted.
 */
internal fun findLinuxMpvFile(
    envOverride: String?,
    resourcesDir: File?,
    devDirs: List<File> = listOf(
        File("desktopApp/src/jvmMain/resources/mpv/linux"),
        File("../desktopApp/src/jvmMain/resources/mpv/linux"),
    ),
    systemDirs: List<File> = LinuxLibraryPaths.mpvSystemLibDirs.map(::File),
): File? {
    if (!envOverride.isNullOrBlank()) {
        val p = File(envOverride)
        if (p.isFile) {
            if (isAcceptedLinuxMpvFile(p)) return p
        } else {
            File(p, "libmpv.so.2").takeIf(::isAcceptedLinuxMpvFile)?.let { return it }
        }
    }
    val bundled = buildList {
        if (resourcesDir != null) {
            add(File(resourcesDir, "mpv/linux"))
            add(File(resourcesDir, "mpv"))
            add(resourcesDir)
        }
        addAll(devDirs)
    }
    bundled.map { File(it, "libmpv.so.2") }.firstOrNull(::isAcceptedLinuxMpvFile)?.let { return it }
    return systemDirs.map { File(it, "libmpv.so.2") }.firstOrNull(::isAcceptedLinuxMpvFile)
}

/**
 * Finds `libmpv-2.dll` (Windows) or `libmpv.so.2` (Linux) and loads it through JNA.
 *
 * Windows priority: packaged `resources/mpv/windows/` -> dev copy -> `PAPERPLAY_MPV`.
 * Linux priority: `PAPERPLAY_MPV` -> `resources/mpv/linux/` -> `/usr/lib`, `/usr/lib64`,
 * `/usr/lib/<multiarch>`, `/usr/local/lib` -> `Native.load("mpv")` by name (verified API v2).
 */
internal object MpvLoader {
    private val os = System.getProperty("os.name", "").lowercase()
    private val windows = os.startsWith("windows")
    private val linux = os.startsWith("linux")
    private val libName = if (windows) "libmpv-2.dll" else "libmpv.so.2"

    val file: File? by lazy { find() }

    val lib: MpvLib? by lazy {
        if (windows) {
            val f = file ?: return@lazy null
            loadAndVerify(f.absolutePath, f.absolutePath, requireV2 = false)
        } else if (linux) {
            val f = file
            if (f != null) {
                loadAndVerify(f.absolutePath, f.absolutePath, requireV2 = true)
            } else {
                // Fall back to dynamic linker lookup by name ("mpv"), verifying ABI v2.
                loadAndVerify("mpv", "system:libmpv.so.2", requireV2 = true)
            }
        } else {
            null
        }
    }

    val available: Boolean get() = if (windows) file != null else (file != null || lib != null)

    private fun loadAndVerify(loadTarget: String, sourceLabel: String, requireV2: Boolean): MpvLib? = runCatching {
        // UTF-8 both ways: file names and titles must survive the trip.
        val loaded = Native.load(loadTarget, MpvLib::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
        val ver = runCatching { loaded.mpv_client_api_version().toLong() }.getOrDefault(0L)
        if (requireV2 && !isMpvApiV2(ver)) {
            PlayLog.log("mpv", "rejected libmpv from $sourceLabel: unsupported client API ${formatMpvApiVersion(ver)} (need 2.x / libmpv.so.2)")
            return@runCatching null
        }
        PlayLog.log("mpv", "loaded libmpv from $sourceLabel (client API ${formatMpvApiVersion(ver)})")
        loaded
    }.onFailure { PlayLog.log("mpv", "could not load $sourceLabel: $it") }.getOrNull()

    private fun find(): File? {
        val resources = System.getProperty("compose.application.resources.dir")?.let { File(it) }
        if (linux) {
            return findLinuxMpvFile(
                envOverride = System.getenv("PAPERPLAY_MPV"),
                resourcesDir = resources,
            )
        }
        val folders = buildList {
            if (resources != null) { add(File(resources, "mpv/windows")); add(File(resources, "mpv")); add(resources) }
            add(File("desktopApp/src/jvmMain/resources/mpv/windows"))
            add(File("../desktopApp/src/jvmMain/resources/mpv/windows"))
        }
        folders.map { File(it, libName) }.firstOrNull { it.isFile }?.let { return it }
        val env = System.getenv("PAPERPLAY_MPV") ?: return null
        val p = File(env)
        return if (p.isFile) p else File(p, libName).takeIf { it.isFile }
    }
}
