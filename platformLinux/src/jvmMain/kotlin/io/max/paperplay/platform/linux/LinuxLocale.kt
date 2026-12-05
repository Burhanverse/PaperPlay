package io.max.paperplay.platform.linux

import com.sun.jna.Library
import com.sun.jna.Native

/**
 * Linux C runtime `LC_NUMERIC` locale helpers.
 *
 * libmpv requires `LC_NUMERIC` to be `"C"` at `mpv_create()` / `mpv_initialize()`,
 * whereas the JVM/AWT/Skiko or the user's environment (e.g. `en_IN`, `en_US.UTF-8`)
 * may set a non-C numeric locale.
 */
object LinuxLocale {
    const val LC_NUMERIC = 1

    private interface LibC : Library {
        fun setlocale(category: Int, locale: String?): String?
    }

    private val isLinux: Boolean
        get() = System.getProperty("os.name", "").lowercase().startsWith("linux")

    private val libc: LibC? by lazy {
        if (!isLinux) null
        else runCatching { Native.load("c", LibC::class.java) }.getOrNull()
    }

    /** Returns the current C `LC_NUMERIC` locale string, or null off Linux / on failure. */
    fun currentNumericLocale(): String? = libc?.let { runCatching { it.setlocale(LC_NUMERIC, null) }.getOrNull() }

    /** Sets `LC_NUMERIC` to [locale] (e.g. `""` for env locale or `"C"`) and returns the resulting locale. */
    fun setNumericLocale(locale: String): String? = libc?.let { runCatching { it.setlocale(LC_NUMERIC, locale) }.getOrNull() }

    /**
     * Sets `LC_NUMERIC` to `"C"` and verifies `setlocale(LC_NUMERIC, null)` returns `"C"`.
     * Invokes [onNotC] if the verification did not return `"C"`.
     */
    fun ensureNumericLocaleC(onNotC: (String?) -> Unit = {}): String? {
        val c = libc ?: return null
        runCatching { c.setlocale(LC_NUMERIC, "C") }
        val actual = runCatching { c.setlocale(LC_NUMERIC, null) }.getOrNull()
        if (actual != "C") {
            onNotC(actual)
        }
        return actual
    }
}
