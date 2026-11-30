package io.max.paperplay.core.recs

import io.max.paperplay.core.library.Song
import io.max.paperplay.core.metadata.albumKey
import io.max.paperplay.player.PlayLog
import kotlin.math.roundToInt
import kotlin.random.Random

/** Bucket breakdown inside a daily mix. */
data class MixBucketCounts(
    val favorites: Int,
    val deepCuts: Int,
    val fresh: Int,
) {
    val total: Int get() = favorites + deepCuts + fresh
}

/** Per-mix quality metrics computed by [MixQuality.evaluate]. */
data class MixQualityMetrics(
    val mixId: String,
    val title: String,
    val songCount: Int,
    /** Mean pairwise cosine similarity between songs in the mix (0 when < 2 vectors). */
    val coherence: Double,
    /** Distinct primary artists / song count in [0, 1]. */
    val artistDiversity: Double,
    /** Share of songs with plays <= 2 in [0, 1]. */
    val noveltyShare: Double,
    val buckets: MixBucketCounts,
    val totalTransitionCost: Double,
    val greedyTransitionCost: Double,
    val totalStepCost: Double,
    val greedyStepCost: Double,
    val legacyStepCost: Double,
    val adjacentArtistCount: Int,
    val adjacentAlbumCount: Int,
)

/** Whole-build quality report across all generated mixes. */
data class DailyMixQualityReport(
    val path: String,
    val perMix: List<MixQualityMetrics>,
    /** Mean cosine similarity between daily mix centres (lower = more distinct). */
    val meanCentreSimilarity: Double,
    /** `1.0 - meanCentreSimilarity`, clamped to [0, 2]. */
    val distinctness: Double,
    /** Number of song appearances shared between different daily sound/taste mixes (must be 0). */
    val soundMixOverlapCount: Int,
    val silhouetteByK: Map<Int, Double> = emptyMap(),
)

/** Result of [RecMixes.buildWithReport], including centres and quality telemetry. */
data class MixBuildResult(
    val mixes: List<DailyMix>,
    val path: String,
    val centres: Map<String, DoubleArray>,
    val bucketsByMixId: Map<String, MixBucketCounts>,
    val report: DailyMixQualityReport,
)

/**
 * Pure quality evaluator for [DailyMix] builds: coherence, distinctness, artist diversity,
 * novelty share, bucket shares, cross-mix overlap, transition cost, and adjacent-artist/album checks.
 */
object MixQuality {
    fun evaluate(
        path: String,
        mixes: List<DailyMix>,
        centres: Map<String, DoubleArray>,
        bucketsByMixId: Map<String, MixBucketCounts>,
        vectors: Map<String, FloatArray>,
        norm: Map<String, DoubleArray>,
        silhouetteByK: Map<Int, Double> = emptyMap(),
    ): DailyMixQualityReport {
        val perMix = mixes.map { mix ->
            val songs = mix.songs
            val coherence = meanPairwiseCosine(songs, norm)
            val artists = songs.mapTo(HashSet()) { firstArtist(it.artist).lowercase() }
            val diversity = if (songs.isEmpty()) 0.0 else artists.size.toDouble() / songs.size
            val novelty = if (songs.isEmpty()) 0.0 else songs.count { it.plays <= 2L }.toDouble() / songs.size
            val buckets = bucketsByMixId[mix.id] ?: MixBucketCounts(0, 0, 0)
            val totalCost = RecMixes.totalTransitionCost(songs, vectors)
            val sameAnchorGreedy = RecMixes.flowGreedyFromAnchor(songs, vectors, anchor = songs.firstOrNull(), includePenalties = true)
            val greedyCost = RecMixes.totalTransitionCost(sameAnchorGreedy, vectors)
            val stepCost = RecMixes.totalStepCost(songs, vectors)
            val greedyStepCost = RecMixes.totalStepCost(sameAnchorGreedy, vectors)
            val legacyStepCost = RecMixes.totalStepCost(RecMixes.flowGreedy(songs, vectors), vectors)
            var adjArtist = 0
            var adjAlbum = 0
            for (i in 0 until songs.lastIndex) {
                val a = songs[i]
                val b = songs[i + 1]
                val aa = firstArtist(a.artist).lowercase()
                val ba = firstArtist(b.artist).lowercase()
                if (aa.isNotEmpty() && aa == ba) adjArtist++
                val albA = albumKey(a.album)
                val albB = albumKey(b.album)
                if (albA.isNotEmpty() && albA == albB) adjAlbum++
            }
            MixQualityMetrics(
                mixId = mix.id,
                title = mix.title,
                songCount = songs.size,
                coherence = coherence,
                artistDiversity = diversity,
                noveltyShare = novelty,
                buckets = buckets,
                totalTransitionCost = totalCost,
                greedyTransitionCost = greedyCost,
                totalStepCost = stepCost,
                greedyStepCost = greedyStepCost,
                legacyStepCost = legacyStepCost,
                adjacentArtistCount = adjArtist,
                adjacentAlbumCount = adjAlbum,
            )
        }

        val centreList = centres.entries.sortedBy { it.key }.map { it.value }
        var simSum = 0.0
        var simCount = 0
        for (i in centreList.indices) {
            for (j in i + 1 until centreList.size) {
                simSum += Recommender.cosine(centreList[i], centreList[j])
                simCount++
            }
        }
        val meanCentreSim = if (simCount == 0) 0.0 else simSum / simCount
        val distinctness = (1.0 - meanCentreSim).coerceIn(0.0, 2.0)

        val seenSound = HashSet<String>()
        var overlap = 0
        for (mix in mixes) {
            if (mix.id == "now" || mix.id == "new") continue
            for (s in mix.songs) {
                if (!seenSound.add(s.unique_id)) overlap++
            }
        }

        return DailyMixQualityReport(
            path = path,
            perMix = perMix,
            meanCentreSimilarity = meanCentreSim,
            distinctness = distinctness,
            soundMixOverlapCount = overlap,
            silhouetteByK = silhouetteByK,
        )
    }

    fun logSummary(report: DailyMixQualityReport) {
        PlayLog.log(
            "recs",
            "mixes summary path=${report.path} mixes=${report.perMix.size} distinct=${fmt2(report.distinctness)} overlap=${report.soundMixOverlapCount}",
        )
        for (m in report.perMix) {
            PlayLog.log(
                "recs",
                "mix ${m.mixId} n=${m.songCount} coh=${fmt2(m.coherence)} div=${fmt2(m.artistDiversity)} " +
                    "nov=${fmt2(m.noveltyShare)} penCost=${fmt2(m.totalTransitionCost)}/${fmt2(m.greedyTransitionCost)} " +
                    "stepCost=${fmt2(m.totalStepCost)}/${fmt2(m.greedyStepCost)} " +
                    "adjA=${m.adjacentArtistCount} adjAlb=${m.adjacentAlbumCount} b=${m.buckets.favorites}/${m.buckets.deepCuts}/${m.buckets.fresh}",
            )
        }
    }

    private fun meanPairwiseCosine(songs: List<Song>, norm: Map<String, DoubleArray>): Double {
        val vecs = songs.mapNotNull { norm[it.unique_id] }
        if (vecs.size < 2) return 0.0
        var sum = 0.0
        var count = 0
        for (i in vecs.indices) {
            for (j in i + 1 until vecs.size) {
                sum += Recommender.cosine(vecs[i], vecs[j])
                count++
            }
        }
        return if (count == 0) 0.0 else sum / count
    }

    private fun fmt2(v: Double): String = ((v * 100.0).roundToInt() / 100.0).toString()
}

/** Result of an offline chronological 80/20 hold-out check across new, legacy, and random mixes. */
data class MixHoldoutResult(
    val trainEvents: Int,
    val testEvents: Int,
    val heardThroughInTestCount: Int,
    val newHitRate: Double,
    val legacyHitRate: Double,
    val randomHitRate: Double,
    val perMixNewHitRates: Map<String, Double>,
)

/**
 * Offline hold-out evaluator: trains mixes on the first 80% of [events] and measures what share
 * of each mix's songs are heard through (`Recommender.labelOf == 1.0`) in the final 20% of [events].
 * Reusable directly on a read-only copy of `library.sqlite` or in synthetic regression tests.
 */
object MixHoldoutEvaluator {
    suspend fun evaluateHoldout(
        songs: List<Song>,
        vectors: Map<String, FloatArray>,
        events: List<PlayEvent>,
        lists: List<TasteList>,
        now: Moment,
        seed: Long = 2026L,
    ): MixHoldoutResult {
        if (events.size < 5 || songs.isEmpty()) {
            return MixHoldoutResult(events.size, 0, 0, 0.0, 0.0, 0.0, emptyMap())
        }
        val sorted = events.sortedBy { it.at }
        val split = ((sorted.size * 4) / 5).coerceIn(1, sorted.size - 1)
        val train = sorted.take(split)
        val test = sorted.drop(split)
        val heardThrough = test.filter { Recommender.labelOf(it) == 1.0 }.mapTo(HashSet()) { it.uid }
        val trainMoment = Moment(train.last().at, now.year, now.month, now.day, now.hour)

        val newRes = RecMixes.buildWithReport(songs, vectors, train, lists, trainMoment)
        val legacyMixes = RecMixes.buildLegacy(songs, vectors, train, lists, trainMoment)

        fun hitRateOf(mixes: List<DailyMix>): Pair<Double, Map<String, Double>> {
            if (mixes.isEmpty()) return 0.0 to emptyMap()
            var total = 0
            var hits = 0
            val per = LinkedHashMap<String, Double>(mixes.size)
            for (m in mixes) {
                if (m.songs.isEmpty()) {
                    per[m.id] = 0.0
                    continue
                }
                val mHits = m.songs.count { it.unique_id in heardThrough }
                per[m.id] = mHits.toDouble() / m.songs.size
                total += m.songs.size
                hits += mHits
            }
            return (if (total == 0) 0.0 else hits.toDouble() / total) to per
        }

        val (newRate, perNew) = hitRateOf(newRes.mixes)
        val (legacyRate, _) = hitRateOf(legacyMixes)

        val eligible = songs.filter { RecEligibility.isEligible(it) }
        val rnd = Random(seed)
        val randomSongs = eligible.shuffled(rnd).take(40)
        val randomHits = randomSongs.count { it.unique_id in heardThrough }
        val randomRate = if (randomSongs.isEmpty()) 0.0 else randomHits.toDouble() / randomSongs.size

        return MixHoldoutResult(
            trainEvents = train.size,
            testEvents = test.size,
            heardThroughInTestCount = heardThrough.size,
            newHitRate = newRate,
            legacyHitRate = legacyRate,
            randomHitRate = randomRate,
            perMixNewHitRates = perNew,
        )
    }
}
