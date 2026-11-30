package io.max.paperplay.core.recs

import io.max.paperplay.core.library.Song
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecMixesTest {
    private val day = 86_400_000L
    private val nowMs = 1_000L * day
    private val nowMoment = Moment(nowMs, 2026, 11, 30, 14)

    private fun v(bpm: Float, key: Int, major: Boolean, db: Float) = FloatArray(45).also {
        it[14] = bpm; it[17] = key.toFloat(); it[18] = if (major) 1f else 0f; it[0] = db
    }

    private fun clusterVec(cluster: Int, seed: Int, bpm: Float = 110f + cluster * 15f, db: Float = -14f + cluster * 2f): FloatArray {
        val rnd = Random(seed)
        return FloatArray(45) { d ->
            when (d) {
                0 -> db + (rnd.nextFloat() - 0.5f) * 1.5f
                14 -> bpm + (rnd.nextFloat() - 0.5f) * 4f
                16 -> 0.5f + cluster * 0.4f + (rnd.nextFloat() - 0.5f) * 0.1f
                17 -> ((cluster * 3) % 12).toFloat()
                18 -> if (cluster % 2 == 0) 1f else 0f
                else -> {
                    val base = if (d % 6 == cluster % 6) 2.5f else -0.4f
                    base + (rnd.nextFloat() - 0.5f) * 0.15f
                }
            }
        }
    }

    private fun song(
        uid: String,
        artist: String = "Artist $uid",
        album: String = "Album $uid",
        genre: String? = "Electronic",
        durationSec: Long = 210L,
        plays: Long = 0L,
        favorite: Boolean = false,
        date: Long = nowMs - 30 * day,
        lastPlayedAt: Long? = null,
    ): Song = Song(
        1L, 1L, uid, "r-$uid", "Title $uid", artist, album, durationSec, 5_000_000L, "audio/flac", "$uid.flac", date,
        null, null, null, genre, 2022L, null, favorite, false, false, 1L, null, 0L, lastPlayedAt, false, 0L, 0L, 0L,
        false, 0L, plays, 0L, null, null, null, null,
    )

    @Test
    fun a_close_tempo_and_key_is_a_smaller_step() {
        val c120 = v(120f, 0, true, -12f)
        assertTrue(RecMixes.step(c120, v(122f, 7, true, -12f)) < RecMixes.step(c120, v(150f, 6, true, -12f)))
        // Double time and the relative minor (A minor next to C major) both mix fine.
        assertTrue(RecMixes.step(c120, v(60f, 0, true, -12f)) < 0.3)
        assertEquals(0.0, RecMixes.step(c120, v(120f, 9, false, -12f)), 1e-9)
    }

    @Test
    fun k_means_separates_two_clear_groups() {
        val a = List(10) { doubleArrayOf(1.0, 0.1 * it, 0.0) }
        val b = List(10) { doubleArrayOf(-1.0, 0.0, 0.1 * it) }
        val c = RecMixes.kMeans(a + b, 2)
        assertEquals(2, c.size)
        assertTrue(c[0][0] * c[1][0] < 0, "one centre per side")
    }

    @Test
    fun dailyMixScheduleStaysPutAllDayAndOnlyRebuildsNowPer3Hours() {
        val taste = TasteSettings(useListens = true, restRecent = true)
        val morning = Moment(nowMs, 2026, 11, 30, 8)
        val afternoon = Moment(nowMs + 4 * 3_600_000L, 2026, 11, 30, 12)
        val nextDay = Moment(nowMs + day, 2026, 12, 1, 8)

        val kMorning = DailyMixSchedule.makeKey(morning, taste, refreshNonce = 0, libSize = 500)
        val parsed = DailyMixSchedule.MixCacheKey.parse(kMorning.encode())
        assertEquals(kMorning, parsed)
        assertNull(DailyMixSchedule.MixCacheKey.parse("2026-11-30:2:500:10:0:0:0"))

        // Same day, same 3h bucket -> KEEP even if favorites/listens/features change externally.
        assertEquals(MixRefreshAction.KEEP, DailyMixSchedule.decide(kMorning, kMorning, cachedSoundMixCount = 3))

        // Different 3h bucket on same day -> REFRESH_NOW_ONLY (sound mixes stay put).
        val kAfternoon = DailyMixSchedule.makeKey(afternoon, taste, refreshNonce = 0, libSize = 500)
        assertEquals(MixRefreshAction.REFRESH_NOW_ONLY, DailyMixSchedule.decide(kMorning, kAfternoon, cachedSoundMixCount = 3))

        // Day change, explicit refresh, clearLearned (resetAt), or large library shift -> REBUILD_ALL.
        val kNextDay = DailyMixSchedule.makeKey(nextDay, taste, refreshNonce = 0, libSize = 500)
        assertEquals(MixRefreshAction.REBUILD_ALL, DailyMixSchedule.decide(kMorning, kNextDay, cachedSoundMixCount = 3))

        val kRefreshed = DailyMixSchedule.makeKey(morning, taste, refreshNonce = 1, libSize = 500)
        assertEquals(MixRefreshAction.REBUILD_ALL, DailyMixSchedule.decide(kMorning, kRefreshed, cachedSoundMixCount = 3))

        val kCleared = DailyMixSchedule.makeKey(morning, taste.copy(resetAt = 99L), refreshNonce = 0, libSize = 500)
        assertEquals(MixRefreshAction.REBUILD_ALL, DailyMixSchedule.decide(kMorning, kCleared, cachedSoundMixCount = 3))

        val kLargeShift = DailyMixSchedule.makeKey(morning, taste, refreshNonce = 0, libSize = 650)
        assertEquals(MixRefreshAction.REBUILD_ALL, DailyMixSchedule.decide(kMorning, kLargeShift, cachedSoundMixCount = 3))
    }

    @Test
    fun coldStartLibraryWithFewLikedOrNoVectorsStillBuildsThreePlusMixes() = runBlocking {
        // Case 1: 60 analysed songs with 0 plays and 0 favorites.
        val analysedSongs = (0 until 60).map { i ->
            song("a$i", artist = "Artist ${i % 25}", album = "Album $i", genre = "Indie", plays = 0L, favorite = false)
        }
        val vecs = analysedSongs.mapIndexed { i, s -> s.unique_id to clusterVec(i % 3, 500 + i) }.toMap()
        val resAnalysed = RecMixes.buildWithReport(analysedSongs, vecs, emptyList(), emptyList(), nowMoment)
        val dailyAnalysed = resAnalysed.mixes.filter { it.id.startsWith("daily") }
        assertTrue(dailyAnalysed.size >= 3, "expected >= 3 daily mixes for cold-start analysed library, got ${dailyAnalysed.size}")
        assertEquals("sound-library", resAnalysed.path)

        // Case 2: 60 metadata-only songs with 0 vectors and 0 plays.
        val genres = listOf("Rock", "Electronic", "Jazz", "Pop")
        val metaSongs = (0 until 60).map { i ->
            song("m$i", artist = "MetaArtist ${i % 30}", album = "MetaAlbum $i", genre = genres[i % genres.size], plays = 0L, favorite = false)
        }
        val resMeta = RecMixes.buildWithReport(metaSongs, emptyMap(), emptyList(), emptyList(), nowMoment)
        val dailyMeta = resMeta.mixes.filter { it.id.startsWith("daily") }
        assertTrue(dailyMeta.size >= 3, "expected >= 3 daily mixes for metadata-only library, got ${dailyMeta.size}")
        assertEquals("metadata-fallback", resMeta.path)
    }

    @Test
    fun silhouetteChoosesNaturalKAndFallsBackForHomogeneousLibrary() {
        // 4 distinct well-separated clusters -> silhouette chooses k = 4.
        val ids = (0 until 80).map { "s$it" }
        val raw = ids.mapIndexed { i, id -> id to clusterVec(i % 4, 100 + i) }.toMap()
        val norm = Recommender.normalize(raw)
        val natural = RecMixes.chooseSoundClusters(ids, norm)
        assertFalse(natural.homogeneousFallback)
        assertEquals(4, natural.centres.size)

        // Homogeneous single-cluster library (isotropic Gaussian cloud around one centroid + smooth tempo/energy spread).
        val rndHomo = Random(123)
        val homoRaw = ids.mapIndexed { i, id ->
            val t = i.toFloat() / ids.size
            id to FloatArray(45) { d ->
                when (d) {
                    0 -> -15f + t * 8f + (rndHomo.nextFloat() - 0.5f) * 2f
                    14 -> 90f + t * 50f + (rndHomo.nextFloat() - 0.5f) * 6f
                    16 -> 0.5f + t * 0.6f + (rndHomo.nextFloat() - 0.5f) * 0.2f
                    else -> (rndHomo.nextFloat() - 0.5f) * 2f
                }
            }
        }.toMap()
        val homoNorm = Recommender.normalize(homoRaw)
        val homo = RecMixes.chooseSoundClusters(ids, homoNorm)
        assertTrue(homo.homogeneousFallback, "homogeneous library should trigger energy/tempo band fallback")
        assertEquals(3, homo.centres.size)
        assertEquals(listOf("chill", "mid-tempo", "upbeat"), homo.bandLabels)
    }

    @Test
    fun bucketSharesAndHardOneSongOneMixAndEligibilityHold() = runBlocking {
        // 160 eligible songs across 3 sound clusters with mix of favorites, deep cuts (<= 2 plays), and fresh (0 plays, recent date)
        val eligible = (0 until 160).map { i ->
            val fav = i % 3 == 0
            val plays = when {
                fav -> 6L
                i % 3 == 1 -> 1L
                else -> 0L
            }
            val date = if (plays == 0L) nowMs - day else nowMs - 60 * day
            song("s$i", artist = "Artist ${i % 45}", album = "Album $i", genre = "Electronic", plays = plays, favorite = fav, date = date)
        }
        val ineligible = listOf(
            song("short40", artist = "BadA", durationSec = 40L, plays = 10L, favorite = true),
            song("long1000", artist = "BadB", durationSec = 1000L, plays = 10L, favorite = true),
            song("pod1", artist = "BadC", genre = "Podcast", durationSec = 240L, plays = 10L, favorite = true),
        )
        val all = eligible + ineligible
        val vecs = all.mapIndexed { i, s -> s.unique_id to clusterVec(i % 3, 700 + i) }.toMap()
        val events = eligible.filter { it.favorite }.map {
            PlayEvent(it.unique_id, nowMs - 5 * day, 14, 200_000L, 210_000L, null)
        }

        val res = RecMixes.buildWithReport(all, vecs, events, emptyList(), nowMoment)
        val daily = res.mixes.filter { it.id.startsWith("daily") }
        assertTrue(daily.isNotEmpty())
        assertEquals(0, res.report.soundMixOverlapCount, "a song must appear in at most one daily sound mix")

        val badIds = ineligible.map { it.unique_id }.toSet()
        for (mix in res.mixes) {
            for (s in mix.songs) {
                assertFalse(s.unique_id in badIds, "ineligible song ${s.unique_id} leaked into ${mix.id}")
            }
        }
        for (mix in daily) {
            val buckets = res.bucketsByMixId.getValue(mix.id)
            assertTrue(buckets.favorites > 0 && buckets.deepCuts > 0 && buckets.fresh > 0, "all 3 buckets should be populated in ${mix.id}: $buckets")
            val maxByArtist = mix.songs.groupingBy { firstArtist(it.artist).lowercase() }.eachCount().values.maxOrNull() ?: 0
            assertTrue(maxByArtist <= 3, "artist cap <= 3 violated in ${mix.id}: $maxByArtist")
        }
    }

    @Test
    fun twoOptOrderingReducesOrMatchesGreedyCostAndAvoidsAdjacentArtistsAndAlbums() {
        val songs = (0 until 24).map { i ->
            song(
                "o$i",
                artist = "Artist ${i % 8}",
                album = "Album ${i % 8}",
                plays = (i % 5).toLong(),
            )
        }
        val vecs = songs.mapIndexed { i, s ->
            val bpm = 90f + ((i * 37) % 70)
            val key = (i * 5) % 12
            s.unique_id to v(bpm, key, i % 2 == 0, -15f + (i % 6))
        }.toMap()

        val greedy = RecMixes.flowGreedy(songs, vecs)
        val improved = RecMixes.flow(songs, vecs) { it.plays.toDouble() }

        val greedyCost = RecMixes.totalTransitionCost(greedy, vecs)
        val improvedCost = RecMixes.totalTransitionCost(improved, vecs)
        assertTrue(improvedCost <= greedyCost + 1e-6, "2-opt flow ($improvedCost) should not exceed greedy ($greedyCost)")

        for (i in 0 until improved.lastIndex) {
            assertTrue(
                firstArtist(improved[i].artist).lowercase() != firstArtist(improved[i + 1].artist).lowercase(),
                "adjacent artist at $i: ${improved[i].artist}",
            )
            assertTrue(
                improved[i].album != improved[i + 1].album,
                "adjacent album at $i: ${improved[i].album}",
            )
        }
    }

    @Test
    fun crossDayIdentityMatchesCentresAndGeneratesDeterministicSubtitles() {
        val c0 = DoubleArray(45) { if (it == 0) 1.0 else 0.0 }
        val c1 = DoubleArray(45) { if (it == 5) 1.0 else 0.0 }
        val c2 = DoubleArray(45) { if (it == 14) 1.0 else 0.0 }

        val prev = mapOf("daily1" to c0, "daily2" to c1, "daily3" to c2)
        // Reversed order on day 2 must still match back to daily3, daily1, daily2.
        val matched = MixCentresCodec.matchSlots(listOf(c2, c0, c1), prev)
        assertEquals(listOf("daily3", "daily1", "daily2"), matched)
        assertEquals(prev.keys, MixCentresCodec.decode(MixCentresCodec.encode(prev)).keys)

        val subSongs = listOf(
            song("x1", artist = "Muse", genre = "Alternative Rock"),
            song("x2", artist = "Muse", genre = "Alternative Rock"),
            song("x3", artist = "Radiohead", genre = "Alternative Rock"),
            song("x4", artist = "Radiohead", genre = "Alternative Rock"),
            song("x5", artist = "Other", genre = "Indie"),
        )
        val sub = RecMixes.subtitleFor(subSongs, "mellow")
        assertTrue(sub.contains("Muse") && sub.contains("Radiohead"), "expected dominant artists in '$sub'")
        assertEquals(sub, RecMixes.subtitleFor(subSongs, "mellow"))
    }

    /**
     * Synthetic regression sanity check only (NOT evidence of real-world taste quality, because
     * clusters and listen probabilities are generated by the test itself).
     */
    @Test
    fun mixQualityReportAndSyntheticHoldoutSanityCheck() = runBlocking {
        val rnd = Random(2026)
        val songs = (0 until 120).map { i ->
            val c = i % 3
            song("h$i", artist = "Artist ${i % 35}", album = "Alb $i", genre = "Genre$c", plays = 4L, favorite = (c == 0 && i < 24))
        }
        val vecs = songs.mapIndexed { i, s -> s.unique_id to clusterVec(i % 3, 900 + i) }.toMap()
        val events = (0 until 200).map { i ->
            val idx = rnd.nextInt(120)
            val c = idx % 3
            val finish = if (c == 0) rnd.nextDouble() < 0.85 else rnd.nextDouble() < 0.30
            PlayEvent("h$idx", nowMs - (200 - i) * 3_600_000L, 14, if (finish) 200_000L else 8_000L, 210_000L, null)
        }
        val res = RecMixes.buildWithReport(songs, vecs, events, emptyList(), nowMoment)
        assertEquals(0, res.report.soundMixOverlapCount)
        assertTrue(res.report.perMix.isNotEmpty())
        assertTrue(res.report.distinctness > 0.0)

        val holdout = MixHoldoutEvaluator.evaluateHoldout(songs, vecs, events, emptyList(), nowMoment)
        assertTrue(holdout.trainEvents > 0 && holdout.testEvents > 0)
        assertTrue(holdout.newHitRate >= holdout.randomHitRate, "sanity check: new (${holdout.newHitRate}) vs random (${holdout.randomHitRate})")
    }

    @Test
    fun twoOptIsNeverWorseThanGreedyUnderSameCostFunction() {
        var sawStrictPenaltyImprovement = false
        var sawStrictStepImprovement = false
        for (seed in 1..10) {
            val rnd = Random(seed * 97)
            val count = 24 + (seed % 5) * 4
            val songs = (0 until count).map { i ->
                song("t${seed}_$i", artist = "Artist ${i % 9}", album = "Album ${i % 11}")
            }
            val vecs = songs.associate { s ->
                s.unique_id to v(
                    bpm = 75f + rnd.nextInt(95),
                    key = rnd.nextInt(12),
                    major = rnd.nextBoolean(),
                    db = -18f + rnd.nextInt(12),
                )
            }
            val anchor = songs.first()

            val greedyPen = RecMixes.flowGreedyFromAnchor(songs, vecs, anchor = anchor, includePenalties = true)
            val twoOptPen = RecMixes.improveTwoOpt(greedyPen, vecs, includePenalties = true)
            val penBefore = RecMixes.totalTransitionCost(greedyPen, vecs)
            val penAfter = RecMixes.totalTransitionCost(twoOptPen, vecs)
            assertTrue(penAfter <= penBefore + 1e-9, "seed=$seed penAfter ($penAfter) > penBefore ($penBefore)")
            if (penAfter + 1e-6 < penBefore) sawStrictPenaltyImprovement = true

            val greedyStep = RecMixes.flowGreedyFromAnchor(songs, vecs, anchor = anchor, includePenalties = false)
            val twoOptStep = RecMixes.improveTwoOpt(greedyStep, vecs, includePenalties = false)
            val stepBefore = RecMixes.totalStepCost(greedyStep, vecs)
            val stepAfter = RecMixes.totalStepCost(twoOptStep, vecs)
            assertTrue(stepAfter <= stepBefore + 1e-9, "seed=$seed stepAfter ($stepAfter) > stepBefore ($stepBefore)")
            if (stepAfter + 1e-6 < stepBefore) sawStrictStepImprovement = true
        }
        assertTrue(sawStrictPenaltyImprovement, "expected 2-opt to strictly improve penalized cost on at least one seed")
        assertTrue(sawStrictStepImprovement, "expected 2-opt to strictly improve step cost on at least one seed")
    }

    @Test
    fun configThresholdsAndPerKSilhouetteAreRecordedAndRespected() = runBlocking {
        val songs = (0 until 80).map { i ->
            song("c$i", artist = "Artist ${i % 20}", album = "Album $i", plays = 3L, favorite = (i < 24))
        }
        val vecs = songs.mapIndexed { i, s -> s.unique_id to clusterVec(i % 4, 300 + i) }.toMap()
        val defaultRes = RecMixes.buildWithReport(songs, vecs, emptyList(), emptyList(), nowMoment)
        assertTrue(defaultRes.report.silhouetteByK.containsKey(3))
        assertTrue(defaultRes.report.silhouetteByK.containsKey(4))

        val strictConfig = DailyMixConfig(homogeneousSilhouetteThreshold = 0.999)
        val forcedFallback = RecMixes.buildWithReport(songs, vecs, emptyList(), emptyList(), nowMoment, config = strictConfig)
        assertTrue(forcedFallback.mixes.any { it.subtitle.contains("chill") || it.subtitle.contains("upbeat") })
    }
}
