package io.max.paperplay.core.recs

import io.max.paperplay.core.library.Song
import io.max.paperplay.core.metadata.songLanguage
import io.max.paperplay.core.metadata.albumKey
import io.max.paperplay.core.metadata.genreFamily
import io.max.paperplay.player.PlayLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A generated mix on Home. [id] is stable for one kind of mix, so its page and saved copy find it again. */
class DailyMix(
    val id: String,
    val title: String,
    val songs: List<Song>,
    val subtitle: String = "",
    val slotLabel: String = "",
)

/** Action decided by [DailyMixSchedule.decide] for the current Home plan state. */
enum class MixRefreshAction { KEEP, REFRESH_NOW_ONLY, REBUILD_ALL }

/**
 * Pure cache-key and refresh-decision logic for daily mixes.
 * Daily sound/taste mixes and "New to you" stay put all day; only the daylist ("now") refreshes per 3-hour bucket or weather change.
 */
object DailyMixSchedule {
    data class MixCacheKey(
        val dayKey: String,
        val resetAt: Long,
        val tasteHash: Int,
        val refreshNonce: Int,
        val libSize: Int,
        val hourBucket: Int,
        val weatherKey: String = "",
    ) {
        fun encode(): String = "v2|$dayKey|$resetAt|$tasteHash|$refreshNonce|$libSize|$hourBucket|$weatherKey"

        companion object {
            fun parse(raw: String?): MixCacheKey? {
                if (raw.isNullOrBlank() || !raw.startsWith("v2|")) return null
                val p = raw.split('|')
                if (p.size != 7 && p.size != 8) return null
                return MixCacheKey(
                    dayKey = p[1],
                    resetAt = p[2].toLongOrNull() ?: return null,
                    tasteHash = p[3].toIntOrNull() ?: return null,
                    refreshNonce = p[4].toIntOrNull() ?: return null,
                    libSize = p[5].toIntOrNull() ?: return null,
                    hourBucket = p[6].toIntOrNull() ?: return null,
                    weatherKey = p.getOrNull(7).orEmpty(),
                )
            }
        }
    }

    /** Stable hash of taste settings that affect mix selection (excludes lookups/play counts/favorites count). */
    fun tasteHash(taste: TasteSettings): Int {
        var h = if (taste.useListens) 1 else 0
        h = 31 * h + if (taste.restRecent) 1 else 0
        val sortedSources = taste.sources.entries.sortedBy { it.key }
        for ((k, v) in sortedSources) {
            h = 31 * h + k.hashCode()
            h = 31 * h + if (v) 1 else 0
        }
        return h
    }

    fun makeKey(
        now: Moment,
        taste: TasteSettings,
        refreshNonce: Int,
        libSize: Int,
        weather: WeatherKind? = null,
    ): MixCacheKey = MixCacheKey(
        dayKey = now.dayKey,
        resetAt = taste.resetAt,
        tasteHash = tasteHash(taste),
        refreshNonce = refreshNonce,
        libSize = libSize,
        hourBucket = now.hour / 3,
        weatherKey = weather?.name.orEmpty(),
    )

    fun decide(
        cachedKey: MixCacheKey?,
        current: MixCacheKey,
        cachedSoundMixCount: Int,
    ): MixRefreshAction {
        if (cachedKey == null) return MixRefreshAction.REBUILD_ALL
        if (cachedKey.dayKey != current.dayKey) return MixRefreshAction.REBUILD_ALL
        if (cachedKey.resetAt != current.resetAt) return MixRefreshAction.REBUILD_ALL
        if (cachedKey.tasteHash != current.tasteHash) return MixRefreshAction.REBUILD_ALL
        if (cachedKey.refreshNonce != current.refreshNonce) return MixRefreshAction.REBUILD_ALL
        if (cachedSoundMixCount <= 0) return MixRefreshAction.REBUILD_ALL
        val largeShift = maxOf(25, cachedKey.libSize / 5)
        if (abs(current.libSize - cachedKey.libSize) >= largeShift) return MixRefreshAction.REBUILD_ALL
        if (cachedKey.hourBucket != current.hourBucket) return MixRefreshAction.REFRESH_NOW_ONLY
        if (cachedKey.weatherKey != current.weatherKey) return MixRefreshAction.REFRESH_NOW_ONLY
        return MixRefreshAction.KEEP
    }
}

/** Persistence and greedy nearest-centre slot matching for cross-day Daily Mix identity (`daily1`..`daily6`). */
object MixCentresCodec {
    fun encode(centres: Map<String, DoubleArray>): String =
        centres.entries.sortedBy { it.key }.joinToString("\n") { (id, v) ->
            "$id\t${v.joinToString(",")}"
        }

    fun decode(raw: String?): Map<String, DoubleArray> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, DoubleArray>()
        for (line in raw.lineSequence()) {
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            val id = line.substring(0, tab)
            val vec = line.substring(tab + 1).split(',').mapNotNull { it.toDoubleOrNull() }.toDoubleArray()
            if (vec.size >= RecIndex.DIMS) out[id] = vec
        }
        return out
    }

    /**
     * Matches [newCentres] to [previous] slot ids (`daily1`..`dailyN`) by highest cosine similarity (>= [minCosine]),
     * assigning unmatched clusters to the lowest unused `daily1`..`dailyN` slot.
     */
    fun matchSlots(
        newCentres: List<DoubleArray>,
        previous: Map<String, DoubleArray>,
        minCosine: Double = 0.35,
    ): List<String> {
        if (newCentres.isEmpty()) return emptyList()
        val maxSlots = maxOf(newCentres.size, 6)
        val allSlots = (1..maxSlots).map { "daily$it" }
        val assigned = arrayOfNulls<String>(newCentres.size)
        val usedSlots = HashSet<String>()

        if (previous.isNotEmpty()) {
            val pairs = ArrayList<Triple<Int, String, Double>>(newCentres.size * previous.size)
            for (i in newCentres.indices) {
                for ((prevId, prevVec) in previous) {
                    if (prevVec.size != newCentres[i].size) continue
                    val sim = Recommender.cosine(newCentres[i], prevVec)
                    if (sim >= minCosine) pairs += Triple(i, prevId, sim)
                }
            }
            pairs.sortWith(compareByDescending<Triple<Int, String, Double>> { it.third }.thenBy { it.second }.thenBy { it.first })
            for ((idx, slotId, _) in pairs) {
                if (assigned[idx] == null && usedSlots.add(slotId)) {
                    assigned[idx] = slotId
                }
            }
        }

        var nextIdx = 0
        for (i in newCentres.indices) {
            if (assigned[i] != null) continue
            while (nextIdx < allSlots.size && allSlots[nextIdx] in usedSlots) nextIdx++
            val slot = if (nextIdx < allSlots.size) allSlots[nextIdx++] else "daily${i + 1}"
            usedSlots += slot
            assigned[i] = slot
        }
        return assigned.map { it!! }
    }
}

/**
 * Tunable thresholds for [RecMixes], kept in one place so they can be tuned from phone `recs` logs.
 *
 * **Untested guesses (tuned on synthetic fixtures, not yet validated on real phone libraries):**
 * [minLikedForSoundMixes], [minAnalysedForLibraryMixes], [minEligibleForMetadataMixes],
 * [minK], [maxK], [minClusterSizeFloor], [minClusterSizeCeiling], [minClusterSizeDivisor],
 * [homogeneousSilhouetteThreshold], [favoritesSharePct], [deepCutsSharePct], [freshSharePct],
 * [maxTwoOptPasses], [artistAdjacencyPenalty], [albumAdjacencyPenalty], [crossDayMinCosine].
 */
data class DailyMixConfig(
    /** Untested guess: minimum liked analysed songs before clustering only liked tracks. */
    val minLikedForSoundMixes: Int = 18,
    /** Untested guess: minimum analysed eligible songs before clustering the whole analysed library. */
    val minAnalysedForLibraryMixes: Int = 30,
    /** Untested guess: minimum eligible songs for metadata-only cold-start mixes. */
    val minEligibleForMetadataMixes: Int = 16,
    /** Untested guess: lowest cluster count evaluated by silhouette. */
    val minK: Int = 3,
    /** Untested guess: highest cluster count evaluated by silhouette. */
    val maxK: Int = 6,
    /** Untested guess: minimum cluster size lower bound before merging tiny clusters. */
    val minClusterSizeFloor: Int = 4,
    /** Untested guess: minimum cluster size upper bound. */
    val minClusterSizeCeiling: Int = 8,
    /** Untested guess: divisor of point count used for dynamic minimum cluster size. */
    val minClusterSizeDivisor: Int = 15,
    /** Untested guess: cosine silhouette below this triggers Chill/Mid-tempo/Upbeat band fallback. */
    val homogeneousSilhouetteThreshold: Double = 0.22,
    val silhouetteSampleCap: Int = 400,
    val targetLength: Int = 40,
    val legacyLength: Int = 30,
    val minLength: Int = 8,
    /** Untested guess: bucket share targets (favorites / deep cuts / fresh). */
    val favoritesSharePct: Int = 55,
    val deepCutsSharePct: Int = 30,
    val freshSharePct: Int = 15,
    val maxPerArtist: Int = 3,
    val restMs: Long = 2L * 86_400_000L,
    val recentNegativeMs: Long = 30L * 86_400_000L,
    /** Untested guess: maximum 2-opt passes over total transition cost. */
    val maxTwoOptPasses: Int = 6,
    /** Untested guess: penalty for back-to-back songs by the same primary artist. */
    val artistAdjacencyPenalty: Double = 100.0,
    /** Untested guess: penalty for back-to-back songs from the same album. */
    val albumAdjacencyPenalty: Double = 40.0,
    /** Untested guess: minimum centre cosine similarity to keep cross-day mix slot identity. */
    val crossDayMinCosine: Double = 0.35,
)

/**
 * Generates Daily Mixes on Home and autoplay suggestions from [Recommender], [RecIndex], and [Mood].
 */
object RecMixes {
    private const val TARGET_LENGTH = 40
    private const val LEGACY_LENGTH = 30
    private const val MIN_LENGTH = 8
    private const val PER_ARTIST = 3
    private const val REST_MS = 2 * 86_400_000L
    private const val RECENT_NEG_MS = 30L * 86_400_000L

    /**
     * The song to play after [queue] ran out: the model's pick that sounds like, or tends to follow, the last song, from the whole
     * library. Never a song already in the queue, one the person rejected, or one by the last song's artist more than once in a row.
     */
    suspend fun next(
        songs: List<Song>,
        vectors: Map<String, FloatArray>,
        events: List<PlayEvent>,
        lists: List<TasteList>,
        now: Moment,
        queue: List<Song>,
    ): Song? = withContext(Dispatchers.Default) {
        val last = queue.lastOrNull() ?: return@withContext null
        val inLists = HashMap<String, Int>()
        for (l in lists) for (id in l.songIds) inLists[id] = (inLists[id] ?: 0) + 1
        val rec = Recommender.build(
            songs.map { RecSong(it.unique_id, it.artist, genreFamily(it.genre), it.favorite, inLists[it.unique_id] ?: 0) },
            vectors,
            events,
            now.epochMs,
        )
        val byId = songs.associateBy { it.unique_id }
        val taken = queue.map { it.unique_id }.toSet()
        val rejected = events.filter { it.heardMs == 0L }.map { it.uid }.toSet()
        val lastArtist = firstArtist(last.artist).lowercase()
        val after = rec.rank(now.hour, after = last.unique_id, exclude = taken + rejected).toMap()
        val close = rec.similar(last.unique_id, 40).filter { it.first !in taken && it.first !in rejected }
        val pool = close.map { it.first }.sortedByDescending { after[it] ?: 0.0 } + after.entries.sortedByDescending { it.value }.map { it.key }
        pool.asSequence().mapNotNull { byId[it] }
            .firstOrNull { firstArtist(it.artist).lowercase() != lastArtist }
            ?: pool.firstNotNullOfOrNull { byId[it] }
    }

    /** Public 5-arg entry point; delegates to [buildWithReport]. */
    suspend fun build(
        songs: List<Song>,
        vectors: Map<String, FloatArray>,
        events: List<PlayEvent>,
        lists: List<TasteList>,
        now: Moment,
    ): List<DailyMix> = buildWithReport(songs, vectors, events, lists, now).mixes

    /** Rebuilds only the 3-hour daylist ("now") mix without changing daily sound mixes or "New to you". */
    suspend fun buildRightNow(
        songs: List<Song>,
        vectors: Map<String, FloatArray>,
        events: List<PlayEvent>,
        lists: List<TasteList>,
        now: Moment,
        recIndex: RecIndex? = null,
        recommender: Recommender? = null,
        taste: TasteSettings = TasteSettings(),
        weather: WeatherKind? = null,
    ): DailyMix? = withContext(Dispatchers.Default) {
        if (songs.isEmpty()) return@withContext null
        val effectiveRaw = if (vectors.isNotEmpty()) vectors else recIndex?.rawVectors.orEmpty()
        val rec = recommender ?: buildRecommender(songs, effectiveRaw, events, lists, now)
        val byId = songs.associateBy { it.unique_id }
        val rejected = events.filter { it.heardMs == 0L }.mapTo(HashSet()) { it.uid }
        val lastHeard = lastHeardMap(events)
        val resting = if (taste.restRecent) restingSet(songs, lastHeard, now.epochMs) else emptySet()
        val eligible = songs.filter { it.unique_id !in rejected && RecEligibility.isEligible(it) }
        val eligibleSet = eligible.mapTo(HashSet()) { it.unique_id }
        val score = rec.rank(now.hour, exclude = rejected).toMap()
        val chosen = pickSimple(
            candidates = score.entries.filter { it.key in eligibleSet }.map { it.key to it.value },
            byId = byId,
            resting = resting,
            rejected = rejected,
            limit = TARGET_LENGTH,
        )
        if (chosen.size < MIN_LENGTH) return@withContext null
        val ordered = flow(chosen, effectiveRaw) { score[it.unique_id] ?: 0.0 }
        val title = MixNames.nameDaylist(ordered, effectiveRaw, now, weather, taste.lookups, HashSet())
        DailyMix("now", title, ordered, MixNames.artistSubtitle(ordered, "for right now"), slotLabel = "Daylist")
    }

    /**
     * Full daily mix build returning mixes, build path, cluster centres, bucket breakdown, and quality report.
     * Reuses [recIndex] and [recommender] when provided; safe to call off the main thread and cancellable.
     */
    suspend fun buildWithReport(
        songs: List<Song>,
        vectors: Map<String, FloatArray>,
        events: List<PlayEvent>,
        lists: List<TasteList>,
        now: Moment,
        recIndex: RecIndex? = null,
        recommender: Recommender? = null,
        previousCentres: Map<String, DoubleArray> = emptyMap(),
        taste: TasteSettings = TasteSettings(),
        config: DailyMixConfig = DailyMixConfig(),
        weather: WeatherKind? = null,
    ): MixBuildResult = withContext(Dispatchers.Default) {
        val ctx = currentCoroutineContext()
        if (songs.isEmpty()) {
            val emptyReport = MixQuality.evaluate("empty", emptyList(), emptyMap(), emptyMap(), emptyMap(), emptyMap())
            return@withContext MixBuildResult(emptyList(), "empty", emptyMap(), emptyMap(), emptyReport)
        }

        val effectiveRaw = if (vectors.isNotEmpty()) vectors else recIndex?.rawVectors.orEmpty()
        val inLists = listCounts(lists)
        val rec = recommender ?: buildRecommender(songs, effectiveRaw, events, lists, now)
        ctx.ensureActive()

        val byId = songs.associateBy { it.unique_id }
        val lastHeard = lastHeardMap(events)
        val resting = if (taste.restRecent) restingSet(songs, lastHeard, now.epochMs) else emptySet()
        val rejected = events.filter { it.heardMs == 0L }.mapTo(HashSet()) { it.uid }
        val recentNegative = events.filter {
            it.heardMs in 1L until 30_000L && now.epochMs - it.at < RECENT_NEG_MS
        }.mapTo(HashSet()) { it.uid }

        val eligible = songs.filter { it.unique_id !in rejected && RecEligibility.isEligible(it) }
        val eligibleIds = eligible.mapTo(HashSet()) { it.unique_id }
        val norm = extractNormalized(byId, effectiveRaw, recIndex)
        ctx.ensureActive()

        val score = rec.rank(now.hour, exclude = rejected).toMap()
        val heard = lastHeard.keys + songs.filter { it.plays > 0 || it.last_played_at != null }.map { it.unique_id }
        val newThresholdDate = percentileDate(eligible, 0.75)

        val likedVecIds = eligible
            .map { it.unique_id }
            .filter { it in norm && rec.affinity(it) > 0.2 }
            .ifEmpty {
                eligible.filter { it.unique_id in norm && (it.favorite || it.plays > 0) }.map { it.unique_id }
            }
            .sorted()
        val allEligibleVecIds = eligible.map { it.unique_id }.filter { it in norm }.sorted()

        val claimedInDaily = HashSet<String>()
        val centresOut = LinkedHashMap<String, DoubleArray>()
        val bucketsOut = LinkedHashMap<String, MixBucketCounts>()
        val dailyMixes = ArrayList<DailyMix>()
        var pathUsed = "none"
        var silByKOut: Map<Int, Double> = emptyMap()

        fun pickBucketedMix(
            candidates: List<Pair<String, Double>>,
            mixTarget: Int,
            provCap: Int,
        ): Pair<List<Song>, MixBucketCounts> {
            val ranked = candidates
                .asSequence()
                .filter { (id, _) -> id in eligibleIds && id !in claimedInDaily && id !in resting && id !in rejected }
                .sortedByDescending { it.second }
                .toList()
            if (ranked.isEmpty()) return emptyList<Song>() to MixBucketCounts(0, 0, 0)

            val provTarget = minOf(provCap, (mixTarget * 55) / 100)
            val deepTarget = ((mixTarget * 30) / 100).coerceAtLeast(1)
            val freshTarget = ((mixTarget * 15) / 100).coerceAtLeast(1)
            val perArtist = HashMap<String, Int>()
            val chosen = ArrayList<Song>(mixTarget)
            val usedHere = HashSet<String>(mixTarget * 2)

            fun canTake(s: Song): Boolean {
                if (s.unique_id in usedHere || s.unique_id in claimedInDaily) return false
                val a = firstArtist(s.artist).lowercase()
                return (perArtist[a] ?: 0) < PER_ARTIST
            }

            fun takeItem(s: Song) {
                usedHere += s.unique_id
                chosen += s
                val a = firstArtist(s.artist).lowercase()
                perArtist[a] = (perArtist[a] ?: 0) + 1
            }

            var provCount = 0
            var deepCount = 0
            var freshCount = 0

            // Bucket 1: Proven favorites (~55%)
            for ((id, _) in ranked) {
                if (provCount >= provTarget || chosen.size >= mixTarget) break
                val s = byId[id] ?: continue
                val isProven = s.favorite || rec.affinity(id) > 0.15 || (inLists[id] ?: 0) > 0 || s.plays >= 3L
                if (isProven && canTake(s)) {
                    takeItem(s)
                    provCount++
                }
            }
            // Bucket 2: Close deep cuts (~30%)
            for ((id, _) in ranked) {
                if (deepCount >= deepTarget || chosen.size >= mixTarget) break
                val s = byId[id] ?: continue
                val isDeepCut = s.plays <= 2L && id !in recentNegative
                if (isDeepCut && canTake(s)) {
                    takeItem(s)
                    deepCount++
                }
            }
            // Bucket 3: Fresh / new additions (~15%)
            for ((id, _) in ranked) {
                if (freshCount >= freshTarget || chosen.size >= mixTarget) break
                val s = byId[id] ?: continue
                val isFresh = (s.plays == 0L && id !in lastHeard) || s.date >= newThresholdDate
                if (isFresh && canTake(s)) {
                    takeItem(s)
                    freshCount++
                }
            }
            // Fill any remaining capacity up to mixTarget from highest-ranked unclaimed cluster items (preferring non-proven if provCap reached).
            for ((id, _) in ranked) {
                if (chosen.size >= mixTarget) break
                val s = byId[id] ?: continue
                val isProven = s.favorite || rec.affinity(id) > 0.15 || (inLists[id] ?: 0) > 0 || s.plays >= 3L
                if (isProven && provCount >= provCap) continue
                if (canTake(s)) {
                    takeItem(s)
                    if (s.plays <= 2L && id !in recentNegative) deepCount++
                    else if ((s.plays == 0L && id !in lastHeard) || s.date >= newThresholdDate) freshCount++
                    else provCount++
                }
            }
            for ((id, _) in ranked) {
                if (chosen.size >= mixTarget) break
                val s = byId[id] ?: continue
                if (canTake(s)) {
                    takeItem(s)
                    if (s.plays <= 2L && id !in recentNegative) deepCount++
                    else if ((s.plays == 0L && id !in lastHeard) || s.date >= newThresholdDate) freshCount++
                    else provCount++
                }
            }
            return chosen to MixBucketCounts(provCount, deepCount, freshCount)
        }

        val clusterIds = when {
            likedVecIds.size >= config.minLikedForSoundMixes -> {
                pathUsed = "sound-liked"
                likedVecIds
            }
            allEligibleVecIds.size >= config.minAnalysedForLibraryMixes -> {
                pathUsed = "sound-library"
                allEligibleVecIds
            }
            else -> emptyList()
        }

        val totalProven = eligible.count { s ->
            val id = s.unique_id
            s.favorite || rec.affinity(id) > 0.15 || (inLists[id] ?: 0) > 0 || s.plays >= 3L
        }
        val usedTitles = HashSet<String>()

        if (clusterIds.isNotEmpty()) {
            val clustering = chooseSoundClusters(clusterIds, norm, config)
            silByKOut = clustering.silhouetteByK
            ctx.ensureActive()
            val kCount = clustering.centres.size.coerceAtLeast(1)
            val mixTarget = minOf(config.targetLength, maxOf(config.minLength, eligible.size / kCount))
            val provCap = maxOf(6, totalProven / kCount)
            val slotIds = MixCentresCodec.matchSlots(clustering.centres, previousCentres, config.crossDayMinCosine)
            val order = clustering.centres.indices.sortedBy { slotIds[it] }
            for (g in order) {
                ctx.ensureActive()
                val centre = clustering.centres[g]
                val slotId = slotIds[g]
                val mixNum = slotId.removePrefix("daily").toIntOrNull() ?: (dailyMixes.size + 1)
                val base = norm.entries
                    .filter { (id, _) -> id in eligibleIds && id !in claimedInDaily }
                    .map { (id, v) ->
                        val sim = Recommender.cosine(v, centre)
                        val recScore = score[id] ?: 0.5
                        id to (sim * 0.62 + recScore * 0.38)
                    }
                val candidates = keepToOneLanguage(base, byId, mixTarget)
                val (picked, buckets) = pickBucketedMix(candidates, mixTarget, provCap)
                if (picked.size < config.minLength) continue
                picked.forEach { claimedInDaily += it.unique_id }
                val ordered = flow(picked, effectiveRaw, config) { score[it.unique_id] ?: 0.0 }
                val bandHint = clustering.bandLabels.getOrNull(g)
                val title = MixNames.nameDailyMix(slotId, ordered, centre, effectiveRaw, taste.lookups, usedTitles, bandHint)
                val sub = MixNames.artistSubtitle(ordered)
                dailyMixes += DailyMix(slotId, title, ordered, sub, slotLabel = "Daily Mix $mixNum")
                centresOut[slotId] = centre
                bucketsOut[slotId] = buckets
            }
            val silPairs = silByKOut.entries.sortedBy { it.key }.joinToString(",") { (k, v) -> "$k:${((v * 100).roundToInt() / 100.0)}" }
            PlayLog.log(
                "recs",
                "mixes clusters path=$pathUsed chosenK=${clustering.centres.size} silByK=[$silPairs] bestSil=${((clustering.silhouette * 100).roundToInt() / 100.0)} thresh=${config.homogeneousSilhouetteThreshold} homogeneous=${clustering.homogeneousFallback}",
            )
        }

        // Cold-start / metadata fallback when vectors are too sparse OR sound clustering yielded < 3 mixes on a 40+ library.
        if (dailyMixes.isEmpty() && eligible.size >= config.minEligibleForMetadataMixes) {
            pathUsed = "metadata-fallback"
            val metaBuckets = buildMetadataMixBuckets(eligible, score, rec, now)
            val kCount = metaBuckets.size.coerceAtLeast(1)
            val mixTarget = minOf(TARGET_LENGTH, maxOf(MIN_LENGTH, eligible.size / kCount))
            val provCap = maxOf(6, totalProven / kCount)
            var slot = 1
            for ((hint, pool) in metaBuckets) {
                if (dailyMixes.size >= 5) break
                ctx.ensureActive()
                val candidates = pool.map { s ->
                    val sScore = score[s.unique_id] ?: rec.predictWithoutSound(s.unique_id, now.hour)
                    s.unique_id to sScore
                }
                val (picked, buckets) = pickBucketedMix(candidates, mixTarget, provCap)
                if (picked.size < MIN_LENGTH) continue
                picked.forEach { claimedInDaily += it.unique_id }
                val ordered = flow(picked, effectiveRaw) { score[it.unique_id] ?: 0.0 }
                val id = "daily$slot"
                val title = MixNames.nameDailyMix(id, ordered, null, effectiveRaw, taste.lookups, usedTitles, hint)
                dailyMixes += DailyMix(id, title, ordered, MixNames.artistSubtitle(ordered), slotLabel = "Daily Mix $slot")
                bucketsOut[id] = buckets
                slot++
            }
            PlayLog.log("recs", "mixes clusters path=$pathUsed mixes=${dailyMixes.size} eligible=${eligible.size}")
        }

        val out = ArrayList<DailyMix>(dailyMixes.size + 2)
        out += dailyMixes

        // Daylist ("now", 3-hour refresh)
        val nowSongs = pickSimple(
            candidates = score.entries.filter { it.key in eligibleIds }.map { it.key to it.value },
            byId = byId,
            resting = resting,
            rejected = rejected,
            limit = TARGET_LENGTH,
        )
        if (nowSongs.size >= MIN_LENGTH) {
            val ordered = flow(nowSongs, effectiveRaw) { score[it.unique_id] ?: 0.0 }
            val daylistTitle = MixNames.nameDaylist(ordered, effectiveRaw, now, weather, taste.lookups, usedTitles)
            out += DailyMix("now", daylistTitle, ordered, MixNames.artistSubtitle(ordered, "for right now"), slotLabel = "Daylist")
            bucketsOut["now"] = MixBucketCounts(
                favorites = ordered.count { it.favorite || it.plays >= 3L },
                deepCuts = ordered.count { it.plays in 1L..2L },
                fresh = ordered.count { it.plays == 0L },
            )
        }

        // "New to you" (unheard)
        val newSongs = pickSimple(
            candidates = score.entries.filter { it.key in eligibleIds && it.key !in heard }.map { it.key to it.value },
            byId = byId,
            resting = resting,
            rejected = rejected,
            limit = TARGET_LENGTH,
        )
        if (newSongs.size >= MIN_LENGTH) {
            val ordered = flow(newSongs, effectiveRaw) { score[it.unique_id] ?: 0.0 }
            out += DailyMix("new", "New to you", ordered, MixNames.artistSubtitle(ordered, "fresh picks"))
            bucketsOut["new"] = MixBucketCounts(0, 0, ordered.size)
        }

        val report = MixQuality.evaluate(pathUsed, out, centresOut, bucketsOut, effectiveRaw, norm, silByKOut)
        MixQuality.logSummary(report)
        MixBuildResult(out, pathUsed, centresOut, bucketsOut, report)
    }

    /** Previous Daily Mix builder retained strictly as a baseline for [MixHoldoutEvaluator]. */
    internal suspend fun buildLegacy(
        songs: List<Song>,
        vectors: Map<String, FloatArray>,
        events: List<PlayEvent>,
        lists: List<TasteList>,
        now: Moment,
    ): List<DailyMix> = withContext(Dispatchers.Default) {
        if (songs.isEmpty()) return@withContext emptyList()
        val rec = buildRecommender(songs, vectors, events, lists, now)
        val byId = songs.associateBy { it.unique_id }
        val lastHeard = lastHeardMap(events)
        val resting = restingSet(songs, lastHeard, now.epochMs)
        val rejected = events.filter { it.heardMs == 0L }.map { it.uid }.toSet()
        val score = rec.rank(now.hour, exclude = rejected).toMap()
        val norm = Recommender.normalize(vectors.filterKeys { it in byId })
        val used = HashSet<String>()
        val out = ArrayList<DailyMix>()

        fun pick(candidates: List<Pair<String, Double>>): List<Song> {
            val perArtist = HashMap<String, Int>()
            val chosen = ArrayList<Song>()
            for ((id, _) in candidates.sortedByDescending { (id, s) -> s - if (id in used) 0.15 else 0.0 }) {
                if (id in resting || id in rejected) continue
                val s = byId[id] ?: continue
                val a = firstArtist(s.artist).lowercase()
                if ((perArtist[a] ?: 0) >= PER_ARTIST) continue
                perArtist[a] = (perArtist[a] ?: 0) + 1
                chosen += s
                if (chosen.size >= LEGACY_LENGTH) break
            }
            return chosen
        }

        fun add(id: String, title: String, list: List<Song>) {
            if (list.size < MIN_LENGTH) return
            out += DailyMix(id, title, flowGreedy(list, vectors))
            list.forEach { used += it.unique_id }
        }

        val liked = byId.keys.filter { it in norm && rec.affinity(it) > 0.2 }.ifEmpty {
            songs.filter { it.unique_id in norm && (it.favorite || it.plays > 0) }.map { it.unique_id }
        }
        val k = (liked.size / 25).coerceIn(if (liked.size >= 16) 2 else 0, 5)
        if (k > 0) {
            val groups = kMeans(liked.map { norm[it]!! }, k)
            val size = IntArray(groups.size)
            for (id in liked) size[groupOf(norm[id]!!, groups)]++
            val names = HashMap<String, Int>()
            for (g in groups.indices.sortedByDescending { size[it] }) {
                val candidates = norm.map { (id, v) -> id to (Recommender.cosine(v, groups[g]) + (score[id] ?: 0.0)) }
                val base = legacyNameFor(groups[g])
                val n = (names[base] ?: 0) + 1
                names[base] = n
                add("sound$g", if (n > 1) "$base $n" else base, pick(candidates))
            }
        }
        add("now", titleForHour(now.hour), pick(score.toList()))
        val heard = lastHeard.keys + songs.filter { it.plays > 0 || it.last_played_at != null }.map { it.unique_id }
        add("new", "New to you", pick(score.filterKeys { it !in heard }.toList()))
        out
    }

    internal data class ClusterSelection(
        val centres: List<DoubleArray>,
        val silhouette: Double,
        val homogeneousFallback: Boolean,
        val bandLabels: List<String> = emptyList(),
        val silhouetteByK: Map<Int, Double> = emptyMap(),
    )

    internal fun chooseSoundClusters(
        ids: List<String>,
        norm: Map<String, DoubleArray>,
        config: DailyMixConfig = DailyMixConfig(),
    ): ClusterSelection {
        val points = ids.mapNotNull { norm[it] }
        if (points.size < config.minLength) return ClusterSelection(emptyList(), 0.0, false)
        val minClusterSize = maxOf(config.minClusterSizeFloor, minOf(config.minClusterSizeCeiling, points.size / config.minClusterSizeDivisor))
        val maxK = minOf(config.maxK, points.size / minClusterSize)

        var bestCentres: List<DoubleArray> = emptyList()
        var bestSil = Double.NEGATIVE_INFINITY
        val silByK = LinkedHashMap<Int, Double>()
        if (maxK >= config.minK) {
            for (k in config.minK..maxK) {
                val rawCentres = kMeans(points, k)
                val merged = mergeSmallClusters(points, rawCentres, minClusterSize)
                if (merged.size < 2) continue
                val sil = cosineSilhouette(points, merged, config.silhouetteSampleCap)
                silByK[k] = sil
                if (sil > bestSil) {
                    bestSil = sil
                    bestCentres = merged
                }
            }
        }

        if (bestCentres.size >= 2 && bestSil >= config.homogeneousSilhouetteThreshold) {
            return ClusterSelection(bestCentres, bestSil, homogeneousFallback = false, silhouetteByK = silByK)
        }

        // Homogeneous library fallback: split into 2 or 3 energy/tempo quantile bands.
        val bandCount = if (points.size >= 24) 3 else 2
        val scored = points.indices.sortedBy { i ->
            val p = points[i]
            0.6 * (p[0] + p[16]) + 0.4 * p[14]
        }
        val bands = ArrayList<DoubleArray>(bandCount)
        val labels = if (bandCount == 3) listOf("chill", "mid-tempo", "upbeat") else listOf("chill", "upbeat")
        val usedLabels = ArrayList<String>(bandCount)
        for (b in 0 until bandCount) {
            val start = (b * scored.size) / bandCount
            val end = ((b + 1) * scored.size) / bandCount
            if (end <= start) continue
            val mean = DoubleArray(points[0].size)
            for (pos in start until end) {
                val p = points[scored[pos]]
                for (d in mean.indices) mean[d] += p[d]
            }
            val n = (end - start).toDouble()
            for (d in mean.indices) mean[d] /= n
            bands += mean
            usedLabels += labels[b]
        }
        return ClusterSelection(
            centres = bands,
            silhouette = if (bestSil.isFinite()) bestSil else 0.0,
            homogeneousFallback = true,
            bandLabels = usedLabels,
            silhouetteByK = silByK,
        )
    }

    private fun mergeSmallClusters(
        points: List<DoubleArray>,
        centres: List<DoubleArray>,
        minSize: Int,
    ): List<DoubleArray> {
        var cur = centres.toMutableList()
        while (cur.size > 2) {
            val counts = IntArray(cur.size)
            for (p in points) counts[groupOf(p, cur)]++
            val smallestIdx = counts.indices.minByOrNull { counts[it] } ?: break
            if (counts[smallestIdx] >= minSize) break
            cur.removeAt(smallestIdx)
            // Recompute remaining centres once after dropping the tiny cluster.
            val sums = List(cur.size) { DoubleArray(points[0].size) }
            val newCounts = IntArray(cur.size)
            for (p in points) {
                val g = groupOf(p, cur)
                newCounts[g]++
                for (d in p.indices) sums[g][d] += p[d]
            }
            for (g in cur.indices) {
                if (newCounts[g] > 0) {
                    for (d in sums[g].indices) cur[g][d] = sums[g][d] / newCounts[g]
                }
            }
        }
        return cur
    }

    private fun cosineSilhouette(points: List<DoubleArray>, centres: List<DoubleArray>, sampleCap: Int = 400): Double {
        if (centres.size < 2 || points.size < 4) return 0.0
        val step = maxOf(1, points.size / sampleCap)
        val sample = ArrayList<DoubleArray>(min(points.size, sampleCap))
        val assign = ArrayList<Int>(min(points.size, sampleCap))
        var idx = 0
        while (idx < points.size && sample.size < sampleCap) {
            val p = points[idx]
            sample += p
            assign += groupOf(p, centres)
            idx += step
        }
        val k = centres.size
        var total = 0.0
        var counted = 0
        for (i in sample.indices) {
            val myCluster = assign[i]
            val sumByCluster = DoubleArray(k)
            val cntByCluster = IntArray(k)
            for (j in sample.indices) {
                if (i == j) continue
                val dist = 1.0 - Recommender.cosine(sample[i], sample[j])
                val cj = assign[j]
                sumByCluster[cj] += dist
                cntByCluster[cj]++
            }
            val a = if (cntByCluster[myCluster] > 0) sumByCluster[myCluster] / cntByCluster[myCluster] else 0.0
            var b = Double.POSITIVE_INFINITY
            for (c in 0 until k) {
                if (c != myCluster && cntByCluster[c] > 0) {
                    b = minOf(b, sumByCluster[c] / cntByCluster[c])
                }
            }
            if (!b.isFinite()) continue
            val denom = maxOf(a, b)
            if (denom > 1e-9) {
                total += (b - a) / denom
                counted++
            }
        }
        return if (counted == 0) 0.0 else total / counted
    }

    /**
     * Songs of one sound often span languages (a Tamil and an English love song). When most of the best candidates whose language
     * is known share one, songs known to be in another rank lower, so the mix keeps to one language where the library allows;
     * songs of unknown language are left as they are.
     */
    internal fun keepToOneLanguage(candidates: List<Pair<String, Double>>, byId: Map<String, Song>, target: Int): List<Pair<String, Double>> {
        val top = candidates.sortedByDescending { it.second }.take(target)
        val known = top.mapNotNull { (id, _) -> byId[id]?.let(::songLanguage) }
        val main = known.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value * 10 >= known.size * 6 }?.key
            ?: return candidates
        return candidates.map { (id, sc) ->
            val lang = byId[id]?.let(::songLanguage)
            id to if (lang != null && lang != main) sc - 0.25 else sc
        }
    }

    private fun buildMetadataMixBuckets(
        eligible: List<Song>,
        score: Map<String, Double>,
        rec: Recommender,
        now: Moment,
    ): List<Pair<String, List<Song>>> {
        val ranked = eligible.sortedByDescending { score[it.unique_id] ?: rec.predictWithoutSound(it.unique_id, now.hour) }
        val byGenre = LinkedHashMap<String, MutableList<Song>>()
        for (s in ranked) {
            val gf = genreFamily(s.genre)
            if (!gf.isNullOrBlank()) byGenre.getOrPut(gf) { ArrayList() } += s
        }
        val buckets = ArrayList<Pair<String, List<Song>>>()
        val usedInBuckets = HashSet<String>()
        for ((gf, list) in byGenre.entries.sortedByDescending { it.value.size }) {
            val avail = list.filter { it.unique_id !in usedInBuckets }
            if (avail.size >= MIN_LENGTH) {
                buckets += gf.lowercase() to avail
                avail.take(TARGET_LENGTH).forEach { usedInBuckets += it.unique_id }
                if (buckets.size >= 4) break
            }
        }

        // Supplement with Mood energy/valence pockets when genres are sparse or < 3 mixes.
        if (buckets.size < 3) {
            val remaining = ranked.filter { it.unique_id !in usedInBuckets }
            if (remaining.size >= MIN_LENGTH * 2) {
                val traits = remaining.associate { it.unique_id to analyzeSong(it) }
                val calm = remaining.filter { (traits[it.unique_id]?.energy ?: 0.0) <= 0.1 }
                val upbeat = remaining.filter { (traits[it.unique_id]?.energy ?: 0.0) > 0.1 }
                if (calm.size >= MIN_LENGTH && buckets.size < 5) {
                    buckets += "chill" to calm
                    calm.take(TARGET_LENGTH).forEach { usedInBuckets += it.unique_id }
                }
                if (upbeat.size >= MIN_LENGTH && buckets.size < 5) {
                    buckets += "upbeat" to upbeat
                    upbeat.take(TARGET_LENGTH).forEach { usedInBuckets += it.unique_id }
                }
            }
        }

        // Last resort for large metadata-only libraries with uniform genre/no lyrics: split ranked songs into 3 disjoint bands.
        if (buckets.size < 3 && ranked.size >= 36) {
            val rem = ranked.filter { it.unique_id !in usedInBuckets }
            val need = 3 - buckets.size
            if (rem.size >= need * MIN_LENGTH) {
                val chunk = rem.size / need
                val labels = listOf("favorites & hits", "deep cuts", "fresh rotation")
                for (i in 0 until need) {
                    val start = i * chunk
                    val end = if (i == need - 1) rem.size else (i + 1) * chunk
                    val slice = rem.subList(start, end)
                    if (slice.size >= MIN_LENGTH) buckets += labels[i % labels.size] to slice
                }
            }
        }
        return buckets
    }

    private fun buildRecommender(
        songs: List<Song>,
        vectors: Map<String, FloatArray>,
        events: List<PlayEvent>,
        lists: List<TasteList>,
        now: Moment,
    ): Recommender {
        val inLists = listCounts(lists)
        return Recommender.build(
            songs.map { RecSong(it.unique_id, it.artist, genreFamily(it.genre), it.favorite, inLists[it.unique_id] ?: 0) },
            vectors,
            events,
            now.epochMs,
        ).also { it.warmSoundsLiked() }
    }

    private fun listCounts(lists: List<TasteList>): Map<String, Int> {
        val inLists = HashMap<String, Int>()
        for (l in lists) for (id in l.songIds) inLists[id] = (inLists[id] ?: 0) + 1
        return inLists
    }

    private fun lastHeardMap(events: List<PlayEvent>): HashMap<String, Long> {
        val lastHeard = HashMap<String, Long>(events.size)
        for (e in events) lastHeard[e.uid] = maxOf(lastHeard[e.uid] ?: 0L, e.at)
        return lastHeard
    }

    private fun restingSet(songs: List<Song>, lastHeard: Map<String, Long>, nowMs: Long): Set<String> =
        songs.filter { nowMs - (lastHeard[it.unique_id] ?: it.last_played_at ?: 0L) < REST_MS }
            .mapTo(HashSet()) { it.unique_id }

    private fun extractNormalized(
        byId: Map<String, Song>,
        rawVectors: Map<String, FloatArray>,
        recIndex: RecIndex?,
    ): Map<String, DoubleArray> {
        if (recIndex != null && recIndex.hasVectors) {
            val out = HashMap<String, DoubleArray>(min(byId.size, recIndex.size))
            val tmp = FloatArray(RecIndex.DIMS)
            for (uid in byId.keys) {
                if (recIndex.copyVector(uid, tmp)) {
                    out[uid] = DoubleArray(RecIndex.DIMS) { d -> tmp[d].toDouble() }
                }
            }
            return out
        }
        return Recommender.normalize(rawVectors.filterKeys { it in byId })
    }

    private fun percentileDate(songs: List<Song>, p: Double): Long {
        if (songs.isEmpty()) return Long.MAX_VALUE
        val dates = songs.map { it.date }.sorted()
        val idx = ((dates.size - 1) * p).toInt().coerceIn(dates.indices)
        return dates[idx]
    }

    private fun pickSimple(
        candidates: List<Pair<String, Double>>,
        byId: Map<String, Song>,
        resting: Set<String>,
        rejected: Set<String>,
        limit: Int,
    ): List<Song> {
        val perArtist = HashMap<String, Int>()
        val chosen = ArrayList<Song>(limit)
        for ((id, _) in candidates.sortedByDescending { it.second }) {
            if (id in resting || id in rejected) continue
            val s = byId[id] ?: continue
            val a = firstArtist(s.artist).lowercase()
            if ((perArtist[a] ?: 0) >= PER_ARTIST) continue
            perArtist[a] = (perArtist[a] ?: 0) + 1
            chosen += s
            if (chosen.size >= limit) break
        }
        return chosen
    }

    private fun titleForHour(h: Int) = when (h) {
        in 5..10 -> "Right now: morning"
        in 11..16 -> "Right now: afternoon"
        in 17..21 -> "Right now: evening"
        else -> "Right now: late night"
    }

    /** Deterministic subtitle combining top dominant artists with dominant genre or sound feel. */
    internal fun subtitleFor(songs: List<Song>, soundHint: String): String {
        if (songs.isEmpty()) return soundHint.replaceFirstChar { it.uppercase() }
        val artistCounts = LinkedHashMap<String, Pair<String, Int>>()
        val genreCounts = LinkedHashMap<String, Int>()
        for (s in songs) {
            val a = firstArtist(s.artist).trim()
            if (a.isNotEmpty()) {
                val key = a.lowercase()
                val cur = artistCounts[key]
                artistCounts[key] = (cur?.first ?: a) to ((cur?.second ?: 0) + 1)
            }
            val gf = genreFamily(s.genre)?.trim()
            if (!gf.isNullOrEmpty()) genreCounts[gf] = (genreCounts[gf] ?: 0) + 1
        }
        val topArtists = artistCounts.values
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .take(2)
            .map { it.first }

        val topGenre = genreCounts.entries
            .maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key })
            ?.takeIf { it.value * 4 >= songs.size }
            ?.key
            ?.lowercase()

        val feel = when {
            topGenre != null && soundHint.isNotBlank() && !soundHint.equals(topGenre, ignoreCase = true) -> "$soundHint $topGenre"
            topGenre != null -> topGenre
            soundHint.isNotBlank() -> soundHint
            else -> "your sound"
        }

        return when (topArtists.size) {
            0 -> feel.replaceFirstChar { it.uppercase() }
            1 -> "${topArtists[0]} and $feel"
            else -> "${topArtists[0]}, ${topArtists[1]} and $feel"
        }
    }

    private fun soundDescriptor(c: DoubleArray): String {
        val loud = c[0] + c[16]
        val tempo = c[14]
        val bass = c[9]
        val bright = c[3] + c[5]
        return when {
            tempo > 0.15 && loud > 0.2 -> "upbeat"
            tempo < -0.15 && loud < -0.2 -> "slow and soft"
            loud > 0.25 -> "energetic"
            loud < -0.25 -> "mellow"
            bass > 0.2 -> "bass-driven"
            bright > 0.3 -> "bright"
            bright < -0.3 -> "warm"
            else -> "smooth"
        }
    }

    private fun legacyNameFor(c: DoubleArray): String {
        val loud = c[0] + c[16]
        val tempo = c[14]
        val bass = c[9]
        val bright = c[3] + c[5]
        val words = buildList {
            when {
                tempo > 0.15 && loud > 0.2 -> add("Upbeat")
                tempo < -0.15 && loud < -0.2 -> add("Slow and soft")
                loud > 0.25 -> add("Loud")
                loud < -0.25 -> add("Mellow")
            }
            when {
                bass > 0.2 -> add("bass heavy")
                bright > 0.3 -> add("bright")
                bright < -0.3 -> add("warm")
            }
        }
        return if (words.isEmpty()) "Your sound" else words.joinToString(", ").replaceFirstChar { it.uppercase() }
    }

    private fun groupOf(v: DoubleArray, centres: List<DoubleArray>): Int =
        centres.indices.maxByOrNull { Recommender.cosine(v, centres[it]) } ?: 0

    /** Spherical k-means with a fixed, spread-out start (farthest points), so the same library gives the same groups. */
    internal fun kMeans(points: List<DoubleArray>, k: Int, rounds: Int = 12): List<DoubleArray> {
        if (points.isEmpty() || k <= 0) return emptyList()
        val centres = arrayListOf(points[0].copyOf())
        while (centres.size < min(k, points.size)) {
            centres += points.maxByOrNull { p -> -centres.maxOf { Recommender.cosine(p, it) } }!!.copyOf()
        }
        repeat(rounds) {
            val sums = List(centres.size) { DoubleArray(points[0].size) }
            val counts = IntArray(centres.size)
            for (p in points) {
                val g = groupOf(p, centres)
                counts[g]++
                for (i in p.indices) sums[g][i] += p[i]
            }
            for (g in centres.indices) {
                val n = counts[g]
                if (n > 0) for (i in sums[g].indices) centres[g][i] = sums[g][i] / n
            }
        }
        return centres
    }

    /** Legacy greedy nearest-neighbour walk from calmest song (unpenalized acoustic [step] only). */
    internal fun flowGreedy(list: List<Song>, vectors: Map<String, FloatArray>): List<Song> {
        val (known, unknown) = list.partition { vectors[it.unique_id]?.size?.let { n -> n >= 45 } == true }
        if (known.size < 3) return list
        val left = known.toMutableList()
        fun v(s: Song) = vectors[s.unique_id]!!
        fun energy(s: Song) = v(s)[0] + v(s)[16] * 2f
        val out = ArrayList<Song>()
        var cur = left.minByOrNull(::energy)!!
        left.remove(cur); out += cur
        while (left.isNotEmpty()) {
            val a = v(cur)
            val next = left.minByOrNull { s -> step(a, v(s)) }!!
            left.remove(next); out += next; cur = next
        }
        return out + unknown
    }

    /** Greedy nearest-step walk starting from [anchor] under the exact same cost ([transitionCost] or [step]). */
    internal fun flowGreedyFromAnchor(
        list: List<Song>,
        vectors: Map<String, FloatArray>,
        anchor: Song? = null,
        includePenalties: Boolean = true,
        config: DailyMixConfig = DailyMixConfig(),
    ): List<Song> {
        val (known, unknown) = list.partition { vectors[it.unique_id]?.size?.let { n -> n >= 45 } == true }
        if (known.size < 3) return list
        val start = if (anchor != null && known.any { it.unique_id == anchor.unique_id }) {
            known.first { it.unique_id == anchor.unique_id }
        } else {
            pickAnchor(known, vectors, null)
        }
        val left = known.toMutableList()
        left.remove(start)
        val out = ArrayList<Song>(known.size + unknown.size)
        out += start
        var cur = start
        while (left.isNotEmpty()) {
            val next = left.minByOrNull { cand ->
                edgeCost(cur, cand, vectors, includePenalties, config)
            }!!
            left.remove(next)
            out += next
            cur = next
        }
        return out + unknown
    }

    /** Bounded 2-opt pass over [route] (fixing index 0) under [edgeCost]; never worsens total cost. */
    internal fun improveTwoOpt(
        route: List<Song>,
        vectors: Map<String, FloatArray>,
        includePenalties: Boolean = true,
        config: DailyMixConfig = DailyMixConfig(),
    ): List<Song> {
        val m = route.size
        if (m < 4) return route
        val arr = route.toMutableList()
        var pass = 0
        var improved = true
        while (improved && pass < config.maxTwoOptPasses) {
            improved = false
            pass++
            for (i in 1 until m - 1) {
                for (j in i + 1 until m) {
                    val before = edgeCost(arr[i - 1], arr[i], vectors, includePenalties, config) +
                        if (j + 1 < m) edgeCost(arr[j], arr[j + 1], vectors, includePenalties, config) else 0.0
                    val after = edgeCost(arr[i - 1], arr[j], vectors, includePenalties, config) +
                        if (j + 1 < m) edgeCost(arr[i], arr[j + 1], vectors, includePenalties, config) else 0.0
                    if (after + 1e-9 < before) {
                        var l = i
                        var r = j
                        while (l < r) {
                            val tmp = arr[l]
                            arr[l] = arr[r]
                            arr[r] = tmp
                            l++
                            r--
                        }
                        improved = true
                    }
                }
            }
        }
        return arr
    }

    private fun pickAnchor(
        known: List<Song>,
        vectors: Map<String, FloatArray>,
        scoreOf: ((Song) -> Double)?,
    ): Song {
        fun rawEnergy(s: Song) = (vectors[s.unique_id]!![0] + vectors[s.unique_id]!![16] * 2f).toDouble()
        val sortedByEnergy = known.sortedBy(::rawEnergy)
        val lo = (sortedByEnergy.size * 0.20).toInt().coerceIn(0, sortedByEnergy.lastIndex)
        val hi = (sortedByEnergy.size * 0.55).toInt().coerceIn(lo, sortedByEnergy.lastIndex)
        val anchorBand = sortedByEnergy.subList(lo, hi + 1)
        return if (scoreOf != null) anchorBand.maxByOrNull(scoreOf) ?: sortedByEnergy.first()
        else anchorBand.first()
    }

    /**
     * Orders a mix with a high-affinity anchor, gentle energy arc, nearest-step walk, bounded 2-opt refinement,
     * and artist/album separation so the same artist or album never plays back to back when avoidable.
     */
    internal fun flow(
        list: List<Song>,
        vectors: Map<String, FloatArray>,
        config: DailyMixConfig = DailyMixConfig(),
        scoreOf: ((Song) -> Double)? = null,
    ): List<Song> {
        if (list.size < 3) return separateAdjacent(list)
        val (known, unknown) = list.partition { vectors[it.unique_id]?.size?.let { n -> n >= 45 } == true }
        if (known.size < 3) return separateAdjacent(list)

        fun v(s: Song) = vectors[s.unique_id]!!
        fun rawEnergy(s: Song) = (v(s)[0] + v(s)[16] * 2f).toDouble()

        val sortedByEnergy = known.sortedBy(::rawEnergy)
        val minE = rawEnergy(sortedByEnergy.first())
        val spanE = (rawEnergy(sortedByEnergy.last()) - minE).takeIf { it > 1e-6 } ?: 1.0
        fun normEnergy(s: Song) = ((rawEnergy(s) - minE) / spanE).coerceIn(0.0, 1.0)

        val anchor = pickAnchor(known, vectors, scoreOf)
        val left = known.toMutableList()
        val route = ArrayList<Song>(known.size)
        left.remove(anchor)
        route += anchor
        var cur = anchor

        val nTotal = known.size.toDouble()
        while (left.isNotEmpty()) {
            val posFrac = route.size / nTotal
            // Gentle energy arc: 0.35 -> peak 0.85 around 65% -> 0.40 settle.
            val targetEnergy = 0.35 + 0.50 * sin(posFrac * kotlin.math.PI * 0.78)
            val next = left.minByOrNull { cand ->
                transitionCost(cur, cand, vectors, config) + 0.35 * abs(normEnergy(cand) - targetEnergy)
            }!!
            left.remove(next)
            route += next
            cur = next
        }

        val refined = improveTwoOpt(route, vectors, includePenalties = true, config = config)
        return separateAdjacent(refined + unknown)
    }

    private fun separateAdjacent(songs: List<Song>): List<Song> {
        if (songs.size < 3) return songs
        val arr = songs.toMutableList()
        fun conflict(a: Song, b: Song): Boolean {
            val aa = firstArtist(a.artist).lowercase()
            val ba = firstArtist(b.artist).lowercase()
            if (aa.isNotEmpty() && aa == ba) return true
            val albA = albumKey(a.album)
            val albB = albumKey(b.album)
            return albA.isNotEmpty() && albA == albB
        }
        for (i in 0 until arr.lastIndex) {
            if (!conflict(arr[i], arr[i + 1])) continue
            val swapIdx = ((i + 2) until arr.size).firstOrNull { j ->
                !conflict(arr[i], arr[j]) &&
                    (j + 1 >= arr.size || !conflict(arr[i + 1], arr[j + 1])) &&
                    !conflict(arr[j - 1], arr[i + 1])
            }
            if (swapIdx != null) {
                val tmp = arr[i + 1]
                arr[i + 1] = arr[swapIdx]
                arr[swapIdx] = tmp
            }
        }
        return arr
    }

    private fun edgeCost(
        a: Song,
        b: Song,
        vectors: Map<String, FloatArray>,
        includePenalties: Boolean,
        config: DailyMixConfig,
    ): Double = if (includePenalties) transitionCost(a, b, vectors, config) else stepCost(a, b, vectors)

    private fun stepCost(a: Song, b: Song, vectors: Map<String, FloatArray>): Double {
        val va = vectors[a.unique_id]
        val vb = vectors[b.unique_id]
        return if (va != null && vb != null && va.size >= 45 && vb.size >= 45) step(va, vb) else 0.0
    }

    /** Transition cost between [a] and [b]: acoustic [step] plus artist/album adjacency penalties. */
    internal fun transitionCost(
        a: Song,
        b: Song,
        vectors: Map<String, FloatArray>,
        config: DailyMixConfig = DailyMixConfig(),
    ): Double {
        var cost = stepCost(a, b, vectors)
        val aa = firstArtist(a.artist).lowercase()
        val ba = firstArtist(b.artist).lowercase()
        if (aa.isNotEmpty() && aa == ba) cost += config.artistAdjacencyPenalty
        val albA = albumKey(a.album)
        val albB = albumKey(b.album)
        if (albA.isNotEmpty() && albA == albB) cost += config.albumAdjacencyPenalty
        return cost
    }

    internal fun totalTransitionCost(
        songs: List<Song>,
        vectors: Map<String, FloatArray>,
        config: DailyMixConfig = DailyMixConfig(),
    ): Double {
        if (songs.size < 2) return 0.0
        var sum = 0.0
        for (i in 0 until songs.lastIndex) sum += transitionCost(songs[i], songs[i + 1], vectors, config)
        return sum
    }

    /** Pure acoustic [step] sum along [songs], excluding artist/album adjacency penalties. */
    internal fun totalStepCost(songs: List<Song>, vectors: Map<String, FloatArray>): Double {
        if (songs.size < 2) return 0.0
        var sum = 0.0
        for (i in 0 until songs.lastIndex) sum += stepCost(songs[i], songs[i + 1], vectors)
        return sum
    }

    /** How jarring it is to go from a song to the next: tempo ratio, key distance on the circle of fifths, loudness. */
    internal fun step(a: FloatArray, b: FloatArray): Double {
        val ta = a[14].toDouble().coerceAtLeast(40.0)
        val tb = b[14].toDouble().coerceAtLeast(40.0)
        val r = maxOf(ta, tb) / minOf(ta, tb)
        val tempo = minOf(abs(r - 1.0), abs(r / 2.0 - 1.0) + 0.05)
        fun fifths(pc: Int) = (pc * 7) % 12
        fun place(v: FloatArray) = fifths(((v[17].toInt() + if (v[18] < 0.5f) 3 else 0) % 12 + 12) % 12)
        val d = abs(place(a) - place(b)).let { min(it, 12 - it) }
        val loud = abs(a[0] - b[0]) / 6.0
        return tempo * 4.0 + d / 6.0 + loud
    }
}
