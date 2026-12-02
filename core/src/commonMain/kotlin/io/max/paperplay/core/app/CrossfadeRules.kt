package io.max.paperplay.core.app

import io.max.paperplay.core.library.Song

/**
 * When a change of song crossfades, and for how long. Pure, so both devices and the tests agree.
 *
 * - A song that ends by itself fades into the next one over the chosen time (Spotify style).
 * - A change made by hand (next, previous, picking a song) blends for at most [SKIP_BLEND_MS] (Apple style).
 * - No crossfade: repeat one, the end of the queue, songs shorter than twice the fade, and an album heard in order
 *   (shuffle off, the next song from the same album), which stays gapless.
 */
object CrossfadeRules {
    const val MAX_SECONDS = 12
    const val SKIP_BLEND_MS = 1_500L
    /** The second player is opened this far ahead of where the fade starts. */
    const val AUTO_LEAD_MS = 800L
    const val SKIP_LEAD_MS = 250L
    /** Positions arrive every half second on the phone, so the start is looked for this much early. */
    const val TICK_SLACK_MS = 600L
    /** A fade shorter than this is not worth a second player. */
    const val MIN_FADE_MS = 1_000L

    fun settingMs(seconds: Int): Long = seconds.coerceIn(0, MAX_SECONDS) * 1000L

    /** An album heard in order keeps its gapless joins. */
    fun keepsGapless(current: Song, next: Song, shuffled: Boolean): Boolean {
        if (shuffled) return false
        val a = current.album.trim()
        return a.isNotEmpty() && a.equals(next.album.trim(), ignoreCase = true)
    }

    /**
     * The fade to start now for the song ending by itself, or 0 when not now (too early, or no crossfade for this change).
     * [durationMs] and [positionMs] are the song that plays; [next] is the song after it in the queue.
     */
    fun autoFadeMs(
        settingMs: Long,
        current: Song?,
        next: Song?,
        repeatOne: Boolean,
        shuffled: Boolean,
        durationMs: Long,
        positionMs: Long,
    ): Long {
        if (settingMs <= 0 || current == null || next == null || repeatOne || durationMs <= 0) return 0
        if (durationMs < 2 * settingMs) return 0
        if (keepsGapless(current, next, shuffled)) return 0
        val remaining = durationMs - positionMs
        if (remaining > settingMs + AUTO_LEAD_MS + TICK_SLACK_MS) return 0
        val fade = (remaining - AUTO_LEAD_MS).coerceAtMost(settingMs)
        return if (fade >= MIN_FADE_MS) fade else 0
    }

    /** The blend for a change made by hand; 0 when crossfade is off. */
    fun skipBlendMs(settingMs: Long): Long = if (settingMs <= 0) 0 else settingMs.coerceAtMost(SKIP_BLEND_MS)
}
