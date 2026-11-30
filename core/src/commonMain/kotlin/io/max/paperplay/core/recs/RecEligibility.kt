package io.max.paperplay.core.recs

import io.max.paperplay.core.library.Song

/**
 * Eligibility filter for Smart Shuffle and recommendation candidates:
 * skips songs shorter than 45 s or longer than 15 min (unknown duration 0 is allowed),
 * and skips spoken-word genres using the existing [Song.duration_sec] and [Song.genre] fields.
 */
object RecEligibility {
    const val MIN_DURATION_SEC = 45L
    const val MAX_DURATION_SEC = 900L

    private val spokenWordTokens = setOf(
        "podcast",
        "podcasts",
        "audiobook",
        "audiobooks",
        "spoken word",
        "spoken",
        "speech",
        "comedy",
        "stand-up",
        "standup",
        "talk",
        "talk radio",
        "news",
        "interview",
        "lecture",
        "lectures",
        "books & spoken",
        "radio drama",
        "monologue",
        "sermon",
    )

    private val genreSeparators = charArrayOf(';', ',', '/', '&')

    fun isSpokenWordGenre(genre: String?): Boolean {
        val raw = genre?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        if (raw in spokenWordTokens) return true
        if (
            raw.contains("podcast") ||
            raw.contains("audiobook") ||
            raw.contains("spoken word") ||
            raw.contains("stand-up") ||
            raw.contains("books & spoken")
        ) {
            return true
        }
        return raw.split(*genreSeparators).any { it.trim() in spokenWordTokens }
    }

    fun isEligible(durationSec: Long, genre: String?): Boolean {
        if (durationSec in 1L until MIN_DURATION_SEC) return false
        if (durationSec > MAX_DURATION_SEC) return false
        if (isSpokenWordGenre(genre)) return false
        return true
    }

    fun isEligible(song: Song): Boolean = isEligible(song.duration_sec, song.genre)
}
