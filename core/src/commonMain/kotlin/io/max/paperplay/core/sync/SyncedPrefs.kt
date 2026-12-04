package io.max.paperplay.core.sync

import io.max.paperplay.core.app.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The settings Telegram sync carries: the only place that decides it. Each one is a choice of the person, not of the device, so it
 * means the same on the phone and the PC. Left out on purpose: paths (background picture, profile photo, song folder), names (profile,
 * devices), tokens and accounts, audio outputs, DACs, EQ and other DSP (kept per output and per device), window and sidebar sizes,
 * the phone's navigation bar and the desktop-only panels, network and battery choices, and anything another device's hardware decides.
 * Keys are the library pref keys (`LibraryRepository.pref`) the screens read.
 */
object SyncedPrefs {
    val KEYS: Map<String, String> = linkedMapOf(
        "theme_mode" to "Light, dark or as the system: the person's choice on every screen",
        "theme_amoled" to "True black in dark mode",
        "theme_accent" to "The accent colour: one of the named colours, the wallpaper or the playing song's cover",
        "ui_style" to "Default or Modern look",
        "player_style" to "The full-screen player's look",
        "icon_set" to "Which icon set the app draws",
        "progress_bar_style" to "The seek bar's wave",
        "lyrics_text_size" to "How large lyrics are drawn",
        "lyrics_secondary" to "Whether a second lyrics line (romanized or translated) shows",
        "lyrics_secondary_kind" to "Romanized or translated second line",
        "song_sort" to "How song lists are ordered",
        "song_sort_rev" to "Song lists in reverse order",
        "smart_shuffle_mode" to "Smart Shuffle's mode (flow or rediscovery)",
        "keep_playing" to "Play related songs when the queue runs out",
        "index_auto" to "Refresh the chat index on start and every few hours",
        "index_auto_copy" to "Copy songs found in the index into the main chat on their own",
    )

    /** A longer value is not a setting of this list; it is never written. */
    const val MAX_VALUE = 200
}

/**
 * Settings of [SyncedPrefs] in their own small file. Per setting the later change wins, by the time it was made. A setting never chosen on
 * a device (no saved value) takes the other device's choice; values that were already set when this device first looked count as "time
 * unknown" (0), so turning sync on never overwrites a device's look with another device's older choices; only changes made after that
 * travel over a set value.
 *
 * What was seen and when it changed is kept in the platform settings ([meta]), never in the library or a backup.
 */
class PrefsSection(
    private val read: (String) -> String?,
    /** A direct write, not the screen's save: it must not count as a change made here. */
    private val write: (String, String) -> Unit,
    private val meta: Settings,
    private val clock: () -> Long,
    /** Settings arrived: the screens read them again. */
    private val onApplied: () -> Unit = {},
) : SyncSection {
    override val kind = "prefs"

    private class Seen(val value: String?, val at: Long)
    private val lock = Any()

    private fun load(): MutableMap<String, Seen> = runCatching {
        (Json.parseToJsonElement(meta.get(META)?.ifEmpty { null } ?: "{}") as JsonObject).mapNotNull { (k, v) ->
            val a = v as? JsonArray ?: return@mapNotNull null
            k to Seen((a.getOrNull(0) as? JsonPrimitive)?.contentOrNull, (a.getOrNull(1) as? JsonPrimitive)?.longOrNull ?: 0L)
        }.toMap(HashMap())
    }.getOrDefault(HashMap())

    private fun save(m: Map<String, Seen>) = meta.put(
        META, JsonObject(m.entries.sortedBy { it.key }.associate { (k, s) -> k to JsonArray(listOf(s.value?.let(::JsonPrimitive) ?: JsonNull, JsonPrimitive(s.at))) }).toString(),
    )

    /** The current value and change time of every synced setting; a value that differs from what was seen last changed now. */
    private fun current(): MutableMap<String, Seen> {
        val seen = load()
        var dirty = false
        for (k in SyncedPrefs.KEYS.keys) {
            val v = read(k)
            val s = seen[k]
            if (s != null && s.value == v) continue
            // Never looked at before (sync just turned on, or a key new to the list): how old the value is is unknown.
            seen[k] = Seen(v, if (s == null) 0L else clock())
            dirty = true
        }
        if (dirty) save(seen)
        return seen
    }

    /** The screen saved [key]: its change time is now. */
    fun noteChanged(key: String) {
        if (key !in SyncedPrefs.KEYS) return
        synchronized(lock) {
            val seen = current()
            seen[key] = Seen(read(key), clock())
            save(seen)
        }
    }

    override fun build(): JsonObject? {
        val rows = synchronized(lock) { current() }.filter { (k, s) -> k in SyncedPrefs.KEYS && s.value != null && s.value.length <= SyncedPrefs.MAX_VALUE }
        if (rows.isEmpty()) return null
        return JsonObject(
            mapOf(
                "v" to JsonPrimitive(VERSION),
                "p" to JsonObject(rows.entries.sortedBy { it.key }.associate { (k, s) -> k to JsonArray(listOf(JsonPrimitive(s.value), JsonPrimitive(s.at))) }),
            ),
        )
    }

    override fun apply(data: JsonObject): Int {
        val remote = decode(data)
        if (remote.isEmpty()) return 0
        return synchronized(lock) { merge(remote) }
    }

    private fun merge(remote: Map<String, Pair<String, Long>>): Int {
        val seen = current()
        var changed = 0
        for ((k, rv) in remote) {
            val (value, at) = rv
            val l = seen[k]
            val localValue = l?.value
            val localAt = l?.at ?: 0L
            when {
                // Never chosen here: the other device's choice fills in.
                localValue == null -> { write(k, value); seen[k] = Seen(value, at); changed++ }
                localValue == value -> if (at > localAt) seen[k] = Seen(value, at)
                // The later change wins; a tie keeps this device's value.
                at > localAt -> { write(k, value); seen[k] = Seen(value, at); changed++ }
            }
        }
        save(seen)
        if (changed > 0) onApplied()
        return changed
    }

    companion object {
        const val VERSION = 1
        /** Platform settings key of what was seen: key to [value or null, change time]. */
        const val META = "tg_sync_prefs_seen"

        /** Throws IllegalArgumentException on a damaged file. Keys outside [SyncedPrefs] and overlong values are dropped. */
        fun decode(o: JsonObject): Map<String, Pair<String, Long>> {
            val v = (o["v"] as? JsonPrimitive)?.intOrNull ?: throw IllegalArgumentException("no version")
            if (v > VERSION) return emptyMap()
            val p = o["p"] as? JsonObject ?: throw IllegalArgumentException("no settings")
            return p.mapNotNull { (k, e) ->
                val a = e as? JsonArray ?: throw IllegalArgumentException("bad setting")
                val value = (a.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: throw IllegalArgumentException("bad setting")
                val at = (a.getOrNull(1) as? JsonPrimitive)?.longOrNull ?: throw IllegalArgumentException("bad setting")
                if (k !in SyncedPrefs.KEYS || value.length > SyncedPrefs.MAX_VALUE) null else k to (value to at)
            }.toMap()
        }
    }
}
