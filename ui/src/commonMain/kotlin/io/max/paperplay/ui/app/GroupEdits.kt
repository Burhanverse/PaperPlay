package io.max.paperplay.ui.app

import androidx.compose.runtime.mutableIntStateOf
import io.max.paperplay.ui.state.SongUi

/**
 * The person's changes to the made-up groups on the Search page (genres, languages, decades): a group can be hidden, renamed, and
 * songs that were put in it by mistake taken out. Nothing happens to the songs. Kept in [UiPrefs] by group key, such as
 * "genre:Telugu" or "language:Telugu", so a rename does not lose the rest.
 */
internal object GroupEdits {
    /** Bumped on every change, so the Search page groups again. */
    val version = mutableIntStateOf(0)

    private fun lines(prefs: UiPrefs?, key: String): Set<String> =
        prefs?.getString(key)?.split('\n')?.filter { it.isNotEmpty() }?.toSet().orEmpty()

    private fun save(prefs: UiPrefs, key: String, set: Set<String>) {
        prefs.putString(key, set.joinToString("\n"))
        version.intValue++
    }

    fun hidden(prefs: UiPrefs?): Set<String> = lines(prefs, "groups_hidden")

    fun setHidden(prefs: UiPrefs, group: String, hide: Boolean) =
        save(prefs, "groups_hidden", if (hide) hidden(prefs) + group else hidden(prefs) - group)

    /** The name the person gave [group], else its own name (the part after the colon). */
    fun name(prefs: UiPrefs?, group: String): String =
        prefs?.getString("group_name:$group")?.takeIf { it.isNotBlank() } ?: group.substringAfter(':')

    fun rename(prefs: UiPrefs, group: String, name: String) {
        prefs.putString("group_name:$group", if (name.trim() == group.substringAfter(':')) "" else name.trim())
        version.intValue++
    }

    /** Ids of the songs taken out of [group]. */
    fun taken(prefs: UiPrefs?, group: String): Set<String> = lines(prefs, "group_out:$group")

    fun takeOut(prefs: UiPrefs, group: String, songId: String) = save(prefs, "group_out:$group", taken(prefs, group) + songId)

    fun putBack(prefs: UiPrefs, group: String, songId: String) = save(prefs, "group_out:$group", taken(prefs, group) - songId)

    /** [songs] of [group] without the ones taken out. */
    fun songsOf(prefs: UiPrefs?, group: String, songs: List<SongUi>): List<SongUi> {
        val out = taken(prefs, group)
        return if (out.isEmpty()) songs else songs.filter { it.id !in out }
    }
}
