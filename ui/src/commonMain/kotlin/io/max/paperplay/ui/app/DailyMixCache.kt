package io.max.paperplay.ui.app

import io.max.paperplay.core.library.Song
import io.max.paperplay.core.recs.DailyMix

/** Today's daily mixes saved as song ids in a preference, so Home shows them at once on launch. */
internal object DailyMixCache {
    const val PREF = "daily_mix_cache"
    private const val FIELD = '\t'
    private const val ID = '\u001f'

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    private fun inferSlotLabel(id: String): String = when {
        id == "now" -> "Daylist"
        id.startsWith("daily") && id.removePrefix("daily").toIntOrNull() != null -> "Daily Mix ${id.removePrefix("daily")}"
        else -> ""
    }

    fun encode(key: String, mixes: List<DailyMix>): String =
        (listOf(key) + mixes.map {
            "${it.id}$FIELD${clean(it.title)}$FIELD${it.songs.joinToString(ID.toString()) { s -> s.unique_id }}$FIELD${clean(it.subtitle)}$FIELD${clean(it.slotLabel)}"
        }).joinToString("\n")

    /** The saved key and mixes, with songs that are gone from the library dropped. Null when nothing usable is saved. */
    fun decode(raw: String?, songs: Map<String, Song>): Pair<String, List<DailyMix>>? {
        if (raw.isNullOrBlank()) return null
        val lines = raw.split('\n')
        val mixes = lines.drop(1).mapNotNull { line ->
            val p = line.split(FIELD)
            if (p.size < 3) return@mapNotNull null
            val list = p[2].split(ID).mapNotNull { songs[it] }
            val sub = p.getOrNull(3).orEmpty()
            val slot = p.getOrNull(4).orEmpty().ifBlank { inferSlotLabel(p[0]) }
            if (list.isEmpty()) null else DailyMix(p[0], p[1], list, sub, slot)
        }
        return lines[0] to mixes
    }
}
