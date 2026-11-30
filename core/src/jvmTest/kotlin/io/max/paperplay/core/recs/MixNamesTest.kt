package io.max.paperplay.core.recs

import io.max.paperplay.core.library.Song
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MixNamesTest {
    private val mondayMorning = Moment(1_796_016_000_000L, 2026, 11, 30, 8) // 2026-11-30 is Monday
    private val tuesdayMorning = Moment(1_796_102_400_000L, 2026, 12, 1, 8) // 2026-12-01 is Tuesday
    private val fridayEvening = Moment(1_796_392_800_000L, 2026, 12, 4, 19) // 2026-12-04 is Friday

    private fun song(
        uid: String,
        title: String = "Song $uid",
        artist: String = "Artist $uid",
        genre: String? = "Bollywood",
        lyrics: String? = null,
    ): Song = Song(
        1L, 1L, uid, "r-$uid", title, artist, "Album $uid", 210L, 5_000_000L, "audio/flac", "$uid.flac", 1000L,
        null, null, null, genre, 2022L, null, false, false, false, 1L, null, 0L, null, false, 0L, 0L, 0L,
        false, 0L, 0L, 0L, null, null, null, null,
    ).copy(lyrics = lyrics)

    private fun rawVec(
        loudness: Float,
        centroid: Float,
        bassShare: Float,
        bpm: Float,
        onsetRate: Float,
        modeMajor: Float,
        keyStrength: Float,
    ): FloatArray = FloatArray(RecIndex.DIMS).apply {
        this[0] = loudness
        this[3] = centroid
        this[5] = centroid * 2f
        this[9] = bassShare
        this[14] = bpm
        this[15] = 0.8f
        this[16] = onsetRate
        this[18] = modeMajor
        this[19] = keyStrength
    }

    @Test
    fun weekdayCalculationMatchesKnownGregorianDates() {
        // 2026-11-30 = Monday (1), 2026-12-04 = Friday (5), 2024-02-29 (leap day) = Thursday (4)
        assertEquals(1, MixNames.weekdayOf(2026, 11, 30))
        assertEquals(5, MixNames.weekdayOf(2026, 12, 4))
        assertEquals(4, MixNames.weekdayOf(2024, 2, 29))
    }

    @Test
    fun dailyNamesAreDeterministicUniqueAndWithinLengthCap() {
        val songs = (0 until 12).map { i -> song("s$i", artist = "AritstVeryLongNameNumber$i", genre = "Bollywood") }
        val vecs = songs.associate { it.unique_id to rawVec(-18f, 1300f, 0.20f, 78f, 1.4f, 0f, 0.5f) }

        val used1 = HashSet<String>()
        val used2 = HashSet<String>()
        val titles1 = (1..5).map { idx ->
            MixNames.nameDailyMix("daily$idx", songs, null, vecs, allowLookups = false, usedTitles = used1)
        }
        val titles2 = (1..5).map { idx ->
            MixNames.nameDailyMix("daily$idx", songs, null, vecs, allowLookups = false, usedTitles = used2)
        }

        assertEquals(titles1, titles2)
        assertEquals(titles1.map { it.lowercase() }.toSet().size, titles1.size)
        for (t in titles1) {
            assertTrue(t.length <= 28, "Daily mix title too long (${t.length}): '$t'")
            assertFalse(t.contains("Your sound", ignoreCase = true))
        }
    }

    @Test
    fun contradictionGuardPreventsMismatchedFeelWords() {
        val fastLoudSongs = (0 until 10).map { i -> song("f$i", artist = "Artist $i", genre = "K-Pop") }
        val fastLoudVecs = fastLoudSongs.associate { it.unique_id to rawVec(-6f, 2900f, 0.25f, 136f, 4.8f, 1f, 0.6f) }
        val fastTitle = MixNames.nameDailyMix("daily1", fastLoudSongs, null, fastLoudVecs, allowLookups = false, usedTitles = HashSet())
        val calmForbidden = listOf("mellow", "sleepy", "quiet", "soft", "gentle", "laid-back", "chill")
        assertFalse(calmForbidden.any { fastTitle.contains(it, ignoreCase = true) }, "Fast loud cluster got calm title: $fastTitle")

        val calmQuietSongs = (0 until 10).map { i -> song("c$i", artist = "Artist $i", genre = "Ambient") }
        val calmQuietVecs = calmQuietSongs.associate { it.unique_id to rawVec(-24f, 1100f, 0.15f, 70f, 1.0f, 0f, 0.5f) }
        val calmTitle = MixNames.nameDailyMix("daily2", calmQuietSongs, null, calmQuietVecs, allowLookups = false, usedTitles = HashSet())
        val highForbidden = listOf("upbeat", "electric", "driving", "lively", "high-energy", "rush", "pulse", "party")
        assertFalse(highForbidden.any { calmTitle.contains(it, ignoreCase = true) }, "Calm cluster got high-energy title: $calmTitle")
    }

    @Test
    fun fallbackChainAvoidsYourSoundWithAndWithoutGenresOrVectors() {
        val noVecNoGenre = (0 until 8).map { i -> song("ng$i", artist = "Pritam", genre = null) }
        val artistFallback = MixNames.nameDailyMix("daily1", noVecNoGenre, null, emptyMap(), allowLookups = false, usedTitles = HashSet())
        assertTrue(artistFallback.contains("Pritam"), "Expected artist fallback, got '$artistFallback'")
        assertFalse(artistFallback.contains("Your sound", ignoreCase = true))

        val koreanOst = (0 until 8).map { i -> song("k$i", title = "사랑 노래 $i", artist = "Crush", genre = "Soundtrack") }
        val kdrama = MixNames.nameDailyMix("daily2", koreanOst, null, emptyMap(), allowLookups = false, usedTitles = HashSet())
        assertTrue(kdrama.contains("K-drama", ignoreCase = true), "Expected K-drama noun, got '$kdrama'")

        val blankSongs = (0 until 4).map { i -> song("b$i", artist = "", genre = null) }
        val blankFallback = MixNames.nameDailyMix("daily3", blankSongs, null, emptyMap(), allowLookups = false, usedTitles = HashSet())
        assertFalse(blankFallback.contains("Your sound", ignoreCase = true))
        assertTrue(blankFallback.isNotBlank() && blankFallback.length <= 28)
    }

    @Test
    fun crossDayStabilityKeepsNameWhenClusterCharacterMatchesAndChangesWhenCharacterShifts() {
        val chillBollywood = (0 until 10).map { i -> song("b$i", artist = "Amit Trivedi", genre = "Bollywood") }
        val chillVecs = chillBollywood.associate { it.unique_id to rawVec(-20f, 1400f, 0.2f, 80f, 1.4f, 0f, 0.5f) }

        val day1Name = MixNames.nameDailyMix("daily1", chillBollywood, null, chillVecs, allowLookups = false, usedTitles = HashSet())
        val day2SameCharName = MixNames.nameDailyMix("daily1", chillBollywood, null, chillVecs, allowLookups = false, usedTitles = HashSet())
        assertEquals(day1Name, day2SameCharName)

        val shiftedSongs = (0 until 10).map { i -> song("e$i", artist = "New Artist", genre = "EDM") }
        val shiftedVecs = shiftedSongs.associate { it.unique_id to rawVec(-5f, 3000f, 0.4f, 134f, 4.5f, 1f, 0.6f) }
        val day2ShiftedName = MixNames.nameDailyMix("daily1", shiftedSongs, null, shiftedVecs, allowLookups = false, usedTitles = HashSet())
        assertNotEquals(day1Name, day2ShiftedName)
    }

    @Test
    fun daylistIncludesWeekdayDaypartAndWeatherOnlyWhenProvided() {
        val songs = (0 until 10).map { i -> song("d$i", artist = "Artist $i", genre = "Bollywood") }
        val vecs = songs.associate { it.unique_id to rawVec(-19f, 1400f, 0.2f, 82f, 1.4f, 0f, 0.5f) }

        val noWeather = MixNames.nameDaylist(songs, vecs, mondayMorning, weather = null, allowLookups = false, usedTitles = HashSet())
        assertTrue(noWeather.length <= 32, "Daylist too long: $noWeather")
        assertTrue(noWeather.contains("Monday", ignoreCase = true), "Expected full weekday 'Monday' in '$noWeather'")
        assertFalse(noWeather.contains("Rainy", ignoreCase = true))

        val rainy = MixNames.nameDaylist(songs, vecs, mondayMorning, weather = WeatherKind.RAIN, allowLookups = false, usedTitles = HashSet())
        assertTrue(rainy.length <= 32, "Rainy daylist too long: $rainy")
        assertTrue(rainy.contains("Rainy", ignoreCase = true), "Expected Rainy in '$rainy'")

        val nightClear = MixNames.nameDaylist(
            songs, vecs,
            Moment(1_796_425_200_000L, 2026, 12, 4, 23),
            weather = WeatherKind.CLEAR,
            allowLookups = false,
            usedTitles = HashSet(),
        )
        assertFalse(nightClear.contains("Sunny", ignoreCase = true), "Never say Sunny at 23:00: $nightClear")

        val friEve = MixNames.nameDaylist(songs, vecs, fridayEvening, weather = null, allowLookups = false, usedTitles = HashSet())
        assertNotEquals(noWeather, friEve)
    }

    @Test
    fun lookupsFlagGatesLyricAndThemeWordsAndNeverClaimsSadFromLoudnessAlone() {
        val quietNoLyrics = (0 until 10).map { i -> song("q$i", title = "Track $i", artist = "Artist $i", genre = "Pop", lyrics = null) }
        val quietVecs = quietNoLyrics.associate { it.unique_id to rawVec(-25f, 1100f, 0.2f, 70f, 1.0f, 0f, 0.6f) }
        val titleNoLyrics = MixNames.nameDailyMix("daily1", quietNoLyrics, null, quietVecs, allowLookups = true, usedTitles = HashSet())
        assertFalse(titleNoLyrics.contains("sad", ignoreCase = true), "Never infer sad from loudness/minor alone: $titleNoLyrics")

        val romanticSongs = (0 until 8).map { i -> song("r$i", title = "Love Song $i", artist = "Arijit", genre = "Bollywood") }
        val withoutLookups = MixNames.nameDailyMix("daily1", romanticSongs, null, emptyMap(), allowLookups = false, usedTitles = HashSet())
        val withLookups = MixNames.nameDailyMix("daily1", romanticSongs, null, emptyMap(), allowLookups = true, usedTitles = HashSet())
        assertFalse(withoutLookups.contains("Romantic", ignoreCase = true))
        assertTrue(withLookups.contains("Romantic", ignoreCase = true), "Expected theme word with lookups=true, got '$withLookups'")
    }

    @Test
    fun weatherChangeRefreshesOnlyDaylistInMixSchedule() = runBlocking {
        val taste = TasteSettings()
        val k1 = DailyMixSchedule.makeKey(mondayMorning, taste, 0, 200, weather = null)
        val k2 = DailyMixSchedule.makeKey(tuesdayMorning, taste, 0, 200, weather = null)
        val kWeather = DailyMixSchedule.makeKey(mondayMorning, taste, 0, 200, weather = WeatherKind.RAIN)

        assertEquals(MixRefreshAction.KEEP, DailyMixSchedule.decide(k1, k1, cachedSoundMixCount = 3))
        assertEquals(MixRefreshAction.REFRESH_NOW_ONLY, DailyMixSchedule.decide(k1, kWeather, cachedSoundMixCount = 3))
        assertEquals(MixRefreshAction.REBUILD_ALL, DailyMixSchedule.decide(k1, k2, cachedSoundMixCount = 3))
    }

    @Test
    fun titlesNeverRepeatWordOrStemAndAlwaysUseFullWeekdays() {
        assertTrue(MixNames.hasRepeatedWordOrStem("Driving hip-hop drive"))
        assertTrue(MixNames.hasRepeatedWordOrStem("Late-night indie night"))
        assertTrue(MixNames.hasRepeatedWordOrStem("High-energy pop energy"))
        assertFalse(MixNames.hasRepeatedWordOrStem("Driving hip-hop energy"))

        // Stress-test daily mix naming across genres & bands
        val genres = listOf("Hip-Hop & Rap", "Bollywood", "K-Pop", "Indie", "Ambient", "Electronic")
        val used = HashSet<String>()
        for ((idx, g) in genres.withIndex()) {
            val songs = (0 until 8).map { i -> song("st_${idx}_$i", artist = "Artist $i", genre = g) }
            val vecs = songs.associate {
                it.unique_id to rawVec(
                    loudness = if (idx % 2 == 0) -6f else -20f,
                    centroid = 1900f,
                    bassShare = 0.35f,
                    bpm = if (idx % 2 == 0) 134f else 78f,
                    onsetRate = if (idx % 2 == 0) 4.4f else 1.3f,
                    modeMajor = if (idx % 2 == 0) 1f else 0f,
                    keyStrength = 0.55f,
                )
            }
            val title = MixNames.nameDailyMix("daily${idx + 1}", songs, null, vecs, allowLookups = false, usedTitles = used)
            assertFalse(MixNames.hasRepeatedWordOrStem(title), "Repeated word/stem in daily title '$title'")
            assertTrue(title.length <= 28, "Daily title too long: '$title'")
        }

        // Stress-test daylist on longest weekday ("Wednesday") + longest daypart ("afternoon") + long genre
        val wednesdayAfternoon = Moment(1_796_220_000_000L, 2026, 12, 2, 14) // 2026-12-02 is Wednesday
        val longGenreSongs = (0 until 8).map { i -> song("w$i", artist = "Artist $i", genre = "Electronic") }
        val longVecs = longGenreSongs.associate { it.unique_id to rawVec(-8f, 2400f, 0.25f, 128f, 4.0f, 1f, 0.5f) }
        val shortWeekdays = Regex("\\b(Sun|Mon|Tue|Wed|Thu|Fri|Sat)\\b")
        for (wx in listOf(null, WeatherKind.RAIN, WeatherKind.CLEAR, WeatherKind.CLOUDY)) {
            val t = MixNames.nameDaylist(longGenreSongs, longVecs, wednesdayAfternoon, wx, allowLookups = false, usedTitles = HashSet())
            assertTrue(t.length <= 32, "Daylist exceeded 32 chars: '$t'")
            assertTrue(t.contains("Wednesday"), "Expected full weekday 'Wednesday' in '$t'")
            assertFalse(shortWeekdays.containsMatchIn(t), "Found abbreviated weekday in '$t'")
            assertFalse(MixNames.hasRepeatedWordOrStem(t), "Repeated word/stem in daylist '$t'")
            assertFalse(t.contains("Clear ", ignoreCase = true), "Awkward 'Clear' prefix in '$t'")
        }
    }
}
