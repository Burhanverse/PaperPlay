package io.max.paperplay.core.recs

import io.max.paperplay.core.library.Song
import io.max.paperplay.core.metadata.genreFamily
import io.max.paperplay.core.metadata.languagesOfText
import kotlin.math.abs

enum class EnergyBand { CALM, MID, HIGH }
enum class TempoBand { SLOW, STEADY, FAST }
enum class ModeLean { MAJOR, MINOR, NEUTRAL }
enum class TimbreLean { BASS_HEAVY, BRIGHT, WARM, BALANCED }
enum class Daypart { MORNING, AFTERNOON, EVENING, NIGHT }

/**
 * Curated word banks, thresholds, and contradiction rules for descriptive Daily Mix and Daylist titles.
 * All names are built strictly from measured audio vectors, genre families, local clock/weekday, optional
 * already-fetched [WeatherKind], and (when `taste.lookups == true`) verified lyric/title themes.
 */
data class MixNameConfig(
    val maxDailyTitleChars: Int = 28,
    val maxDaylistTitleChars: Int = 32,
    val preferredDaylistChars: Int = 28,
    /** Minimum mean key strength `v[19]` (with >= 40% analysed tracks) before major/minor mode tints the wording. */
    val minKeyStrengthForMode: Double = 0.30,
    val minAnalysedShareForAudio: Double = 0.40,
    val minThemeShare: Double = 0.25,
    val minThemeSongs: Int = 3,
    val weekdaysFull: List<String> = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"),
    val weekdaysShort: List<String> = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"),
    val calmAdjectives: List<String> = listOf("Mellow", "Soft", "Easy", "Quiet", "Gentle", "Laid-back"),
    val midAdjectives: List<String> = listOf("Smooth", "Golden", "Easygoing", "Warm", "Velvet", "Steady"),
    val highAdjectives: List<String> = listOf("Upbeat", "Electric", "Driving", "Lively", "High-energy", "Bright"),
    val majorAdjectives: List<String> = listOf("Warm", "Golden", "Bright", "Radiant"),
    val minorAdjectives: List<String> = listOf("Moody", "Velvet", "Hazy", "Midnight"),
    val bassAdjectives: List<String> = listOf("Bass-heavy", "Deep", "Sub-heavy"),
    val brightAdjectives: List<String> = listOf("Crisp", "Bright", "Sparkling"),
    val warmAdjectives: List<String> = listOf("Warm", "Lush", "Velvet"),
    val calmNouns: List<String> = listOf("drift", "evenings", "chill", "unwind", "vibes"),
    val midNouns: List<String> = listOf("grooves", "vibes", "sessions", "feels", "mix"),
    val highNouns: List<String> = listOf("energy", "rush", "pulse", "drive", "hits"),
    val daypartFeels: Map<Daypart, Map<EnergyBand, List<String>>> = mapOf(
        Daypart.MORNING to mapOf(
            EnergyBand.CALM to listOf("Sleepy", "Gentle", "Slow", "Quiet"),
            EnergyBand.MID to listOf("Easy", "Warm", "Fresh", "Golden"),
            EnergyBand.HIGH to listOf("Upbeat", "Bright", "Lively", "Fresh"),
        ),
        Daypart.AFTERNOON to mapOf(
            EnergyBand.CALM to listOf("Mellow", "Easy", "Laid-back", "Soft"),
            EnergyBand.MID to listOf("Smooth", "Golden", "Steady", "Warm"),
            EnergyBand.HIGH to listOf("Upbeat", "Lively", "Driving", "Bright"),
        ),
        Daypart.EVENING to mapOf(
            EnergyBand.CALM to listOf("Mellow", "Unwind", "Soft", "Gentle"),
            EnergyBand.MID to listOf("Smooth", "Velvet", "Golden", "Warm"),
            EnergyBand.HIGH to listOf("Electric", "Upbeat", "Lively", "Driving"),
        ),
        Daypart.NIGHT to mapOf(
            EnergyBand.CALM to listOf("Late-night", "Quiet", "Sleepy", "Mellow"),
            EnergyBand.MID to listOf("Midnight", "Velvet", "Smooth", "After-hours"),
            EnergyBand.HIGH to listOf("Electric", "After-hours", "Neon", "Driving"),
        ),
    ),
    val themeAdjectives: Map<String, String> = mapOf(
        "love" to "Romantic",
        "night" to "Late-night",
        "rain" to "Rainy-day",
        "drive" to "Road-trip",
        "party" to "Party",
        "happy" to "Feel-good",
        "sad" to "Heartfelt",
    ),
    val genreNouns: Map<String, String> = mapOf(
        "Hip-Hop & Rap" to "hip-hop",
        "R&B & Soul" to "R&B",
        "J-Pop" to "J-pop",
        "K-Pop" to "K-pop",
        "Mandopop" to "Mandopop",
        "Anime" to "anime",
        "Bollywood" to "Bollywood",
        "Punjabi" to "Punjabi",
        "Indian" to "Indian",
        "Phonk" to "phonk",
        "Funk" to "funk",
        "Latin" to "Latin",
        "Afrobeats" to "Afrobeats",
        "Metal" to "metal",
        "EDM" to "EDM",
        "Electronic" to "electronic",
        "Ambient" to "ambient",
        "Folk" to "folk",
        "Alternative" to "indie",
        "Classical" to "classical",
        "Jazz" to "jazz",
        "Devotional" to "devotional",
        "World" to "world",
        "Rock" to "rock",
        "Pop" to "pop",
        "Dance" to "dance",
        "Soundtrack" to "soundtrack",
        "Instrumental" to "instrumental",
    ),
)

internal data class MixProfile(
    val energyBand: EnergyBand,
    val tempoBand: TempoBand,
    val modeLean: ModeLean,
    val timbreLean: TimbreLean,
    val dominantGenre: String?,
    val secondaryGenre: String?,
    val topArtist: String?,
    val dominantTheme: String?,
    val hasAudio: Boolean,
) {
    val characterKey: String
        get() = "$energyBand|$tempoBand|$modeLean|$timbreLean|${dominantGenre.orEmpty()}|${dominantTheme.orEmpty()}"
}

object MixNames {
    private val calmWords = setOf(
        "mellow", "soft", "easy", "quiet", "gentle", "laid-back", "sleepy", "slow", "unwind", "drift", "chill",
    )
    private val highWords = setOf(
        "upbeat", "electric", "driving", "lively", "high-energy", "rush", "pulse", "energy", "party", "neon",
    )

    /** Sakamoto's algorithm: returns 0 = Sunday .. 6 = Saturday for a proleptic Gregorian date. */
    fun weekdayOf(year: Int, month: Int, day: Int): Int {
        val t = intArrayOf(0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4)
        val y = if (month < 3) year - 1 else year
        val m = month.coerceIn(1, 12)
        return (y + y / 4 - y / 100 + y / 400 + t[m - 1] + day) % 7
    }

    fun daypartOf(hour: Int): Daypart = when (hour) {
        in 5..10 -> Daypart.MORNING
        in 11..16 -> Daypart.AFTERNOON
        in 17..20 -> Daypart.EVENING
        else -> Daypart.NIGHT
    }

    internal fun daypartLabel(part: Daypart, short: Boolean = false): String = when (part) {
        Daypart.MORNING -> "morning"
        Daypart.AFTERNOON -> "afternoon"
        Daypart.EVENING -> "evening"
        Daypart.NIGHT -> if (short) "night" else "late night"
    }

    internal fun weatherWord(weather: WeatherKind, hour: Int): String = when (weather) {
        WeatherKind.RAIN -> "Rainy"
        WeatherKind.STORM -> "Stormy"
        WeatherKind.SNOW -> "Snowy"
        WeatherKind.CLOUDY -> "Cloudy"
        WeatherKind.CLEAR -> when (hour) {
            in 6..16 -> "Sunny"
            in 17..20 -> "Golden"
            else -> "Starry"
        }
    }

    /** Dominant primary artists for card/page subtitles (never "Your sound"). */
    fun artistSubtitle(songs: List<Song>, fallback: String = ""): String {
        if (songs.isEmpty()) return fallback
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        for (s in songs) {
            val a = firstArtist(s.artist).trim()
            if (a.isEmpty()) continue
            val key = a.lowercase()
            val cur = counts[key]
            counts[key] = (cur?.first ?: a) to ((cur?.second ?: 0) + 1)
        }
        val top = counts.values
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .take(3)
            .map { it.first }
        return when {
            top.size >= 2 -> top.take(2).joinToString(", ")
            top.size == 1 -> top[0]
            fallback.isNotBlank() -> fallback
            else -> "${songs.size} songs"
        }
    }

    /**
     * Generates a short, descriptive Daily Mix title (e.g. "Mellow Bollywood evenings", "K-drama feels").
     * Deterministic for a given `(slotId, cluster character)` so it stays put all day and across days when the
     * cluster keeps its character, while avoiding duplicate titles inside [usedTitles].
     */
    fun nameDailyMix(
        slotId: String,
        songs: List<Song>,
        centre: DoubleArray?,
        rawVectors: Map<String, FloatArray>,
        allowLookups: Boolean,
        usedTitles: MutableSet<String>,
        bandHint: String? = null,
        config: MixNameConfig = MixNameConfig(),
    ): String {
        val profile = buildProfile(songs, centre, rawVectors, allowLookups, bandHint, config)
        val seed = stableHash("$slotId|${profile.characterKey}")
        val candidates = buildDailyCandidates(profile, seed, config)
        val chosen = pickUniqueValid(candidates, profile, hour = 12, maxLen = config.maxDailyTitleChars, usedTitles)
            ?: uniqueFallback(profile, usedTitles, config.maxDailyTitleChars)
        usedTitles += chosen.lowercase()
        return chosen
    }

    /**
     * Generates a Spotify daylist-style title (e.g. "Sleepy Bollywood Monday morning", "Rainy upbeat K-pop Friday").
     * Only includes a weather word when [weather] is non-null (already fetched; never triggers network work).
     */
    fun nameDaylist(
        songs: List<Song>,
        rawVectors: Map<String, FloatArray>,
        now: Moment,
        weather: WeatherKind?,
        allowLookups: Boolean,
        usedTitles: MutableSet<String>,
        config: MixNameConfig = MixNameConfig(),
    ): String {
        val profile = buildProfile(songs, null, rawVectors, allowLookups, null, config)
        val seed = stableHash("now|${now.dayKey}|${now.hour / 3}|${weather?.name.orEmpty()}|${profile.characterKey}")
        val candidates = buildDaylistCandidates(profile, now, weather, seed, config)
        val chosen = if (weather != null) {
            val wxWord = weatherWord(weather, now.hour)
            val withWeather = candidates.filter { it.startsWith(wxWord, ignoreCase = true) }
            pickUniqueValid(withWeather, profile, now.hour, config.preferredDaylistChars, usedTitles)
                ?: pickUniqueValid(withWeather, profile, now.hour, config.maxDaylistTitleChars, usedTitles)
                ?: pickUniqueValid(candidates, profile, now.hour, config.preferredDaylistChars, usedTitles)
                ?: pickUniqueValid(candidates, profile, now.hour, config.maxDaylistTitleChars, usedTitles)
                ?: uniqueFallback(profile, usedTitles, config.maxDaylistTitleChars)
        } else {
            pickUniqueValid(candidates, profile, now.hour, config.preferredDaylistChars, usedTitles)
                ?: pickUniqueValid(candidates, profile, now.hour, config.maxDaylistTitleChars, usedTitles)
                ?: uniqueFallback(profile, usedTitles, config.maxDaylistTitleChars)
        }
        usedTitles += chosen.lowercase()
        return chosen
    }

    internal fun buildProfile(
        songs: List<Song>,
        centre: DoubleArray?,
        rawVectors: Map<String, FloatArray>,
        allowLookups: Boolean,
        bandHint: String?,
        config: MixNameConfig,
    ): MixProfile {
        val genreCounts = LinkedHashMap<String, Int>()
        val artistCounts = LinkedHashMap<String, Pair<String, Int>>()
        var koreanCount = 0
        var indieTagCount = 0

        for (s in songs) {
            val gf = genreFamily(s.genre)?.trim()
            if (!gf.isNullOrEmpty()) genreCounts[gf] = (genreCounts[gf] ?: 0) + 1
            if (s.genre?.contains("indie", ignoreCase = true) == true) indieTagCount++
            if ((io.max.paperplay.core.metadata.songLanguage(s) ?: languagesOfText(s.title, s.artist, s.album).firstOrNull()) == "Korean") koreanCount++
            val a = firstArtist(s.artist).trim()
            if (a.isNotEmpty()) {
                val key = a.lowercase()
                val cur = artistCounts[key]
                artistCounts[key] = (cur?.first ?: a) to ((cur?.second ?: 0) + 1)
            }
        }

        val rankedGenres = genreCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        val minGenreCount = maxOf(1, songs.size / 4)
        val topFamily = rankedGenres.firstOrNull()?.takeIf { it.value >= minGenreCount }?.key
        val secondFamily = rankedGenres.getOrNull(1)?.takeIf { it.value >= minGenreCount }?.key

        fun displayGenre(family: String?): String? {
            if (family == null) return null
            if (family == "Soundtrack" && songs.isNotEmpty() && koreanCount * 5 >= songs.size * 2) return "K-drama"
            if (family == "Alternative" && indieTagCount == 0 && songs.isNotEmpty()) return "alt-rock"
            return config.genreNouns[family] ?: family.lowercase()
        }

        val dominantGenre = displayGenre(topFamily)
        val secondaryGenre = displayGenre(secondFamily)
        val topArtist = artistCounts.values
            .maxWithOrNull(compareBy<Pair<String, Int>> { it.second }.thenByDescending { it.first })
            ?.first

        val vecs = songs.mapNotNull { rawVectors[it.unique_id]?.takeIf { v -> v.size >= RecIndex.DIMS } }
        val hasAudio = songs.isNotEmpty() && vecs.size.toDouble() / songs.size >= config.minAnalysedShareForAudio

        var energyBand = EnergyBand.MID
        var tempoBand = TempoBand.STEADY
        var modeLean = ModeLean.NEUTRAL
        var timbreLean = TimbreLean.BALANCED

        if (hasAudio) {
            // Audio vector layout from engine/src/features.rs:
            // v[0]=loudness_db, v[3]=centroid_hz, v[5]=rolloff_hz, v[9]=<150Hz bass share,
            // v[14]=tempo_bpm, v[15]=tempo_conf, v[16]=onset_rate, v[18]=mode (1=major,0=minor), v[19]=key_strength.
            val meanLoud = vecs.map { it[0].toDouble() }.average()
            val meanOnset = vecs.map { it[16].toDouble() }.average()
            val meanBpm = vecs.filter { it[14] > 35f }.map { it[14].toDouble() }.ifEmpty { vecs.map { it[14].toDouble() } }.average()
            val meanBass = vecs.map { it[9].toDouble() }.average()
            val meanCentroid = vecs.map { it[3].toDouble() }.average()
            val meanKeyStrength = vecs.map { it[19].toDouble() }.average()
            val majorShare = vecs.count { it[18] > 0.5f }.toDouble() / vecs.size

            // Combine loudness + onset rate + tempo into an honest acoustic energy signal.
            val loudNorm = ((meanLoud + 24.0) / 18.0).coerceIn(-1.0, 1.0)
            val onsetNorm = ((meanOnset - 2.5) / 2.5).coerceIn(-1.0, 1.0)
            val bpmNorm = ((meanBpm - 110.0) / 35.0).coerceIn(-1.0, 1.0)
            val energyScore = loudNorm * 0.45 + onsetNorm * 0.35 + bpmNorm * 0.20

            energyBand = when {
                energyScore >= 0.22 -> EnergyBand.HIGH
                energyScore <= -0.20 -> EnergyBand.CALM
                else -> EnergyBand.MID
            }
            tempoBand = when {
                meanBpm >= 124.0 -> TempoBand.FAST
                meanBpm in 40.0..96.0 -> TempoBand.SLOW
                else -> TempoBand.STEADY
            }
            if (meanKeyStrength >= config.minKeyStrengthForMode) {
                modeLean = when {
                    majorShare >= 0.62 -> ModeLean.MAJOR
                    majorShare <= 0.38 -> ModeLean.MINOR
                    else -> ModeLean.NEUTRAL
                }
            }
            timbreLean = when {
                meanBass >= 0.32 -> TimbreLean.BASS_HEAVY
                meanCentroid >= 2500.0 -> TimbreLean.BRIGHT
                meanCentroid in 1.0..1550.0 -> TimbreLean.WARM
                else -> TimbreLean.BALANCED
            }
        } else if (centre != null && centre.size >= RecIndex.DIMS) {
            val zEnergy = centre[0] + centre[16]
            energyBand = when {
                zEnergy >= 0.20 -> EnergyBand.HIGH
                zEnergy <= -0.20 -> EnergyBand.CALM
                else -> EnergyBand.MID
            }
            tempoBand = when {
                centre[14] >= 0.20 -> TempoBand.FAST
                centre[14] <= -0.20 -> TempoBand.SLOW
                else -> TempoBand.STEADY
            }
            timbreLean = when {
                centre[9] >= 0.22 -> TimbreLean.BASS_HEAVY
                centre[3] + centre[5] >= 0.30 -> TimbreLean.BRIGHT
                centre[3] + centre[5] <= -0.30 -> TimbreLean.WARM
                else -> TimbreLean.BALANCED
            }
        } else {
            val feels = songs.mapNotNull { genreFeelOf(it.genre) }
            if (feels.isNotEmpty()) {
                val avgE = feels.map { it.second }.average()
                energyBand = when {
                    avgE >= 0.35 -> EnergyBand.HIGH
                    avgE <= -0.25 -> EnergyBand.CALM
                    else -> EnergyBand.MID
                }
            }
        }

        // Respect explicit band fallback labels ("chill", "mid-tempo", "upbeat") from homogeneous clustering.
        when (bandHint?.lowercase()) {
            "chill" -> energyBand = EnergyBand.CALM
            "upbeat" -> energyBand = EnergyBand.HIGH
            "mid-tempo" -> energyBand = EnergyBand.MID
        }

        val dominantTheme = if (allowLookups && songs.isNotEmpty()) {
            val themeCounts = LinkedHashMap<String, Int>()
            for (s in songs) {
                val traits = analyzeSong(s)
                for ((theme, weight) in traits.themes) {
                    if (weight >= 0.5) themeCounts[theme] = (themeCounts[theme] ?: 0) + 1
                }
                if (traits.hasSentiment) {
                    if (traits.valence >= 0.35) themeCounts["happy"] = (themeCounts["happy"] ?: 0) + 1
                    else if (traits.valence <= -0.35) themeCounts["sad"] = (themeCounts["sad"] ?: 0) + 1
                }
            }
            val minNeeded = maxOf(config.minThemeSongs, (songs.size * config.minThemeShare).toInt())
            themeCounts.entries
                .filter { it.key in config.themeAdjectives && it.value >= minNeeded }
                .maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                ?.key
        } else {
            null
        }

        return MixProfile(
            energyBand = energyBand,
            tempoBand = tempoBand,
            modeLean = modeLean,
            timbreLean = timbreLean,
            dominantGenre = dominantGenre,
            secondaryGenre = secondaryGenre,
            topArtist = topArtist,
            dominantTheme = dominantTheme,
            hasAudio = hasAudio,
        )
    }

    private val nonWordRe = Regex("[^a-z0-9]+")

    internal fun stemOf(token: String): String {
        val w = token.lowercase().trim()
        if (w.length <= 3) return w
        return when {
            w == "driving" || w == "drive" -> "driv"
            w == "energy" || w == "energetic" -> "energ"
            w.endsWith("ing") && w.length >= 6 -> w.dropLast(3)
            w.endsWith("ies") && w.length >= 5 -> w.dropLast(3) + "y"
            w.endsWith("es") && w.length >= 5 -> w.dropLast(2)
            w.endsWith("ed") && w.length >= 5 -> w.dropLast(2)
            w.endsWith("s") && !w.endsWith("ss") && w.length >= 4 -> w.dropLast(1)
            w.endsWith("y") && w.length >= 5 -> w.dropLast(1)
            else -> w
        }
    }

    /** True if any word or word-stem (e.g. "Driving" + "drive", "Late-night" + "night") repeats in [title]. */
    internal fun hasRepeatedWordOrStem(title: String): Boolean {
        val tokens = title.lowercase().split(nonWordRe).filter { it.isNotEmpty() }
        val seenWords = HashSet<String>(tokens.size)
        val seenStems = HashSet<String>(tokens.size)
        for (t in tokens) {
            if (!seenWords.add(t)) return true
            if (!seenStems.add(stemOf(t))) return true
        }
        return false
    }

    internal fun hasContradiction(title: String, profile: MixProfile, hour: Int): Boolean {
        if (hasRepeatedWordOrStem(title)) return true
        val tokens = title.lowercase().split(' ', ',', ':').filter { it.isNotEmpty() }
        val hasCalmWord = tokens.any { it in calmWords }
        val hasHighWord = tokens.any { it in highWords }
        if ((profile.energyBand == EnergyBand.HIGH || profile.tempoBand == TempoBand.FAST) && hasCalmWord) return true
        if ((profile.energyBand == EnergyBand.CALM || profile.tempoBand == TempoBand.SLOW) && hasHighWord) return true
        if (tokens.any { it == "sunny" } && hour !in 6..16) return true
        return false
    }

    private fun buildDailyCandidates(profile: MixProfile, seed: Long, config: MixNameConfig): List<String> {
        val adjs = adjectivesFor(profile, seed, config)
        val nouns = nounsFor(profile.energyBand, seed, config)
        val g = profile.dominantGenre
        val g2 = profile.secondaryGenre
        val themeAdj = profile.dominantTheme?.let { config.themeAdjectives[it] }
        val artist = profile.topArtist

        val out = ArrayList<String>()
        if (g != null) {
            if (themeAdj != null) {
                out += "$themeAdj $g"
                out += "$themeAdj $g ${nouns[0]}"
            }
            for (i in adjs.indices) {
                val adj = adjs[i]
                val noun = nouns[i % nouns.size]
                out += "$adj $g $noun"
                out += "$adj $g"
            }
            out += "${g.replaceFirstChar { it.uppercase() }} ${nouns[0]}"
            if (g2 != null && !g2.equals(g, ignoreCase = true)) {
                out += "${g.replaceFirstChar { it.uppercase() }} & $g2"
            }
        }
        if (artist != null) {
            val shortArtist = artist.take(18).trim()
            if (themeAdj != null) out += "$themeAdj $shortArtist"
            out += "${adjs[0]} $shortArtist"
            out += "$shortArtist ${nouns[0]}"
            out += "$shortArtist mix"
        }
        if (themeAdj != null) {
            out += "$themeAdj ${nouns[0]}"
        }
        for (i in adjs.indices) {
            for (j in nouns.indices) {
                out += "${adjs[i]} ${nouns[j]}"
            }
        }
        if (g != null) out += "${g.replaceFirstChar { it.uppercase() }} selection"
        out += "Daily selection"
        return out.map { it.trim().replace(Regex("\\s+"), " ") }.distinct()
    }

    private fun buildDaylistCandidates(
        profile: MixProfile,
        now: Moment,
        weather: WeatherKind?,
        seed: Long,
        config: MixNameConfig,
    ): List<String> {
        val wdIdx = weekdayOf(now.year, now.month, now.day)
        val wdFull = config.weekdaysFull[wdIdx]
        val part = daypartOf(now.hour)
        val partFull = daypartLabel(part, short = false)
        val partShort = daypartLabel(part, short = true)
        val wx = weather?.let { weatherWord(it, now.hour) }

        val bank = config.daypartFeels[part]?.get(profile.energyBand).orEmpty()
        val feels = (rotated(bank, seed) + adjectivesFor(profile, seed, config)).distinct()
        val g = profile.dominantGenre
        val artist = profile.topArtist?.take(14)?.trim()

        val out = ArrayList<String>()
        if (wx != null) {
            // Weather leads directly without stacking a second adjective (e.g. "Rainy Bollywood Monday morning").
            if (g != null) {
                out += "$wx $g $wdFull $partFull"
                if (partShort != partFull) out += "$wx $g $wdFull $partShort"
            }
            out += "$wx $wdFull $partFull"
            if (partShort != partFull) out += "$wx $wdFull $partShort"
            if (g != null) out += "$wx $g $wdFull"
            out += "$wx $wdFull"
        }

        for (feel in feels) {
            if (g != null) {
                out += "$feel $g $wdFull $partFull"
                if (partShort != partFull) out += "$feel $g $wdFull $partShort"
            }
            out += "$feel $wdFull $partFull"
            if (partShort != partFull) out += "$feel $wdFull $partShort"
            if (g != null) out += "$feel $g $wdFull"
            if (artist != null) {
                out += "$feel $artist $wdFull $partShort"
                out += "$feel $artist $wdFull"
            }
        }
        if (g != null) {
            out += "${g.replaceFirstChar { it.uppercase() }} $wdFull $partFull"
            if (partShort != partFull) out += "${g.replaceFirstChar { it.uppercase() }} $wdFull $partShort"
            out += "${g.replaceFirstChar { it.uppercase() }} $wdFull"
        }
        out += "$wdFull $partFull"
        if (partShort != partFull) out += "$wdFull $partShort"
        return out.map { it.trim().replace(Regex("\\s+"), " ") }.distinct()
    }

    private fun adjectivesFor(profile: MixProfile, seed: Long, config: MixNameConfig): List<String> {
        val base = when (profile.energyBand) {
            EnergyBand.CALM -> config.calmAdjectives
            EnergyBand.MID -> config.midAdjectives
            EnergyBand.HIGH -> config.highAdjectives
        }
        val extra = buildList {
            when (profile.modeLean) {
                ModeLean.MAJOR -> addAll(config.majorAdjectives)
                ModeLean.MINOR -> addAll(config.minorAdjectives)
                ModeLean.NEUTRAL -> Unit
            }
            when (profile.timbreLean) {
                TimbreLean.BASS_HEAVY -> addAll(config.bassAdjectives)
                TimbreLean.BRIGHT -> addAll(config.brightAdjectives)
                TimbreLean.WARM -> addAll(config.warmAdjectives)
                TimbreLean.BALANCED -> Unit
            }
        }
        return (rotated(base, seed) + rotated(extra, seed + 7)).distinct()
    }

    private fun nounsFor(band: EnergyBand, seed: Long, config: MixNameConfig): List<String> {
        val base = when (band) {
            EnergyBand.CALM -> config.calmNouns
            EnergyBand.MID -> config.midNouns
            EnergyBand.HIGH -> config.highNouns
        }
        return rotated(base, seed + 13)
    }

    private fun <T> rotated(list: List<T>, seed: Long): List<T> {
        if (list.size <= 1) return list
        val off = ((seed % list.size) + list.size).toInt() % list.size
        return list.drop(off) + list.take(off)
    }

    private fun pickUniqueValid(
        candidates: List<String>,
        profile: MixProfile,
        hour: Int,
        maxLen: Int,
        usedTitles: Set<String>,
    ): String? = candidates.firstOrNull { title ->
        title.length <= maxLen &&
            title.lowercase() !in usedTitles &&
            !hasContradiction(title, profile, hour)
    }

    private fun uniqueFallback(profile: MixProfile, usedTitles: Set<String>, maxLen: Int): String {
        val stem = (profile.dominantGenre?.replaceFirstChar { it.uppercase() }
            ?: profile.topArtist
            ?: "Daily selection").take((maxLen - 3).coerceAtLeast(8)).trim()
        if (stem.lowercase() !in usedTitles) return stem
        for (i in 2..20) {
            val cand = "$stem $i"
            if (cand.length <= maxLen && cand.lowercase() !in usedTitles) return cand
        }
        return "Mix ${usedTitles.size + 1}".take(maxLen)
    }
}
