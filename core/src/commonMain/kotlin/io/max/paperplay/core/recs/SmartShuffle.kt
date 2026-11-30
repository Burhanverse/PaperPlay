package io.max.paperplay.core.recs

import io.max.paperplay.core.library.Song
import io.max.paperplay.player.PlayLog
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.time.TimeSource

/** Smart Shuffle listening style. */
enum class SmartShuffleMode(val label: String, val prefValue: String) {
    FLOW("Flow", "flow"),
    REDISCOVERY("Rediscovery", "rediscovery");

    companion object {
        fun fromPref(raw: String?): SmartShuffleMode =
            entries.firstOrNull { it.prefValue.equals(raw, ignoreCase = true) } ?: FLOW
    }
}

/** Provenance tag attached to queue entries so the UI can badge and dismiss Smart Shuffle picks. */
enum class SmartPickKind {
    NONE,
    FLOW,
    REDISCOVERY,
}

/** Tunable weights and thresholds for [SmartShuffle], kept in one place. */
data class SmartShuffleConfig(
    val candidatePoolK: Int = 250,
    val metadataFallbackPoolMax: Int = 500,
    val rediscoverySampleSize: Int = 60,
    val rediscoveryEveryN: Int = 4,
    val rediscoveryMaxPlays: Long = 2L,
    val sessionWeights: List<Float> = listOf(0.55f, 0.30f, 0.15f),
    val skipBeta: Float = 0.25f,
    val dismissBeta: Float = 0.40f,
    val artistCooldownPicks: Int = 3,
    val artistSkipPenaltyPicks: Int = 8,
    val artistCooldownPenalty: Double = 0.60,
    val artistSkipPenalty: Double = 0.45,
    val recencyRestMs: Long = 2 * 86_400_000L,
    val recencyPenalty: Double = 0.35,
    val tempoStepHardLimit: Double = 1.6,
    val tempoStepWeightFlow: Double = 0.18,
    val tempoStepWeightRediscovery: Double = 0.10,
    val tempoStepOverflowPenalty: Double = 0.40,
    val soundWeightFlow: Double = 0.55,
    val recWeightFlow: Double = 0.45,
    val soundWeightRediscovery: Double = 0.40,
    val recWeightRediscovery: Double = 0.40,
    val rediscoveryBonus: Double = 0.25,
    val metadataGenreBonus: Double = 0.10,
    val jitterFlow: Double = 0.04,
    val jitterRediscovery: Double = 0.07,
    val lookaheadMin: Int = 5,
    val lookaheadTarget: Int = 8,
)

/** A song selected by [SmartShuffle] along with its mode badge. */
data class SmartPick(val song: Song, val kind: SmartPickKind)

/** Result of [SmartShuffle.pickNext] including the updated [session] and timing telemetry. */
data class SmartPickResult(
    val picks: List<SmartPick>,
    val session: SmartShuffleSession,
    val usedVectors: Boolean,
    val candidateCount: Int,
    val elapsedNs: Long,
)

/** Immutable Smart Shuffle session state carried across picks, completions, skips, and dismisses. */
data class SmartShuffleSession(
    val mode: SmartShuffleMode = SmartShuffleMode.FLOW,
    val seed: Long = 0L,
    /** Up to 3 most recently completed song unique_ids, newest first. */
    val recentCompleted: List<String> = emptyList(),
    /** Unit-normalized 45-dim session vector, or null when no vectors are available. */
    val sessionVector: FloatArray? = null,
    /** Songs already played/skipped/dismissed in this session so they are not picked again. */
    val sessionExcluded: Set<String> = emptySet(),
    /** Lowercased first-artist names of the last [SmartShuffleConfig.artistCooldownPicks] picks. */
    val recentPickArtists: List<String> = emptyList(),
    /** Lowercased first-artist -> remaining pick slots for skip/dismiss penalty. */
    val penalizedArtists: Map<String, Int> = emptyMap(),
    /** Total number of smart picks emitted so far in this session (1-based on next pick). */
    val pickCount: Int = 0,
    val metadataFallbackLogged: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SmartShuffleSession) return false
        return mode == other.mode &&
            seed == other.seed &&
            recentCompleted == other.recentCompleted &&
            (sessionVector contentEquals other.sessionVector) &&
            sessionExcluded == other.sessionExcluded &&
            recentPickArtists == other.recentPickArtists &&
            penalizedArtists == other.penalizedArtists &&
            pickCount == other.pickCount &&
            metadataFallbackLogged == other.metadataFallbackLogged
    }

    override fun hashCode(): Int {
        var r = mode.hashCode()
        r = 31 * r + seed.hashCode()
        r = 31 * r + recentCompleted.hashCode()
        r = 31 * r + (sessionVector?.contentHashCode() ?: 0)
        r = 31 * r + sessionExcluded.hashCode()
        r = 31 * r + recentPickArtists.hashCode()
        r = 31 * r + penalizedArtists.hashCode()
        r = 31 * r + pickCount
        r = 31 * r + metadataFallbackLogged.hashCode()
        return r
    }
}

/**
 * Pure Smart Shuffle engine: maintains a Rocchio-steered session vector over [RecIndex],
 * prunes candidates to top-K nearest neighbors (+ stratified low-play pool in Rediscovery),
 * and ranks with [Recommender] predictions, artist cooldown, recency, tempo-step, and seeded jitter.
 */
object SmartShuffle {
    fun seedSession(
        song: Song,
        index: RecIndex,
        mode: SmartShuffleMode = SmartShuffleMode.FLOW,
        seed: Long = 0L,
    ): SmartShuffleSession {
        val vec = index.vectorOf(song.unique_id)
        var logged = false
        if (vec == null) {
            PlayLog.log(
                "recs",
                "smart shuffle: no vector for seed ${song.unique_id} (index=${index.size}); using metadata/affinity fallback",
            )
            logged = true
        }
        return SmartShuffleSession(
            mode = mode,
            seed = seed,
            recentCompleted = listOf(song.unique_id),
            sessionVector = vec,
            sessionExcluded = setOf(song.unique_id),
            recentPickArtists = listOf(artistKey(song)),
            metadataFallbackLogged = logged,
        )
    }

    /** Weighted average of [recentUids] using [weights] (0.55/0.30/0.15), L2-normalized. */
    fun computeSessionVector(
        recentUids: List<String>,
        index: RecIndex,
        weights: List<Float> = SmartShuffleConfig().sessionWeights,
    ): FloatArray? {
        if (!index.hasVectors || recentUids.isEmpty()) return null
        val acc = DoubleArray(RecIndex.DIMS)
        val tmp = FloatArray(RecIndex.DIMS)
        var weightSum = 0.0
        val limit = minOf(recentUids.size, weights.size)
        for (i in 0 until limit) {
            if (!index.copyVector(recentUids[i], tmp)) continue
            val w = weights[i].toDouble()
            if (w <= 0.0) continue
            for (d in 0 until RecIndex.DIMS) acc[d] += tmp[d] * w
            weightSum += w
        }
        if (weightSum <= 0.0) return null
        return normalizeVector(acc)
    }

    /** Updates session after a song completed (does nothing when [privateSession] is true). */
    fun onCompleted(
        session: SmartShuffleSession,
        song: Song,
        index: RecIndex,
        privateSession: Boolean = false,
        config: SmartShuffleConfig = SmartShuffleConfig(),
    ): SmartShuffleSession {
        if (privateSession) return session
        val nextRecent = (listOf(song.unique_id) + session.recentCompleted.filter { it != song.unique_id })
            .take(config.sessionWeights.size)
        val nextVec = computeSessionVector(nextRecent, index, config.sessionWeights) ?: session.sessionVector
        return session.copy(
            recentCompleted = nextRecent,
            sessionVector = nextVec,
            sessionExcluded = session.sessionExcluded + song.unique_id,
        )
    }

    /**
     * Rocchio divergence on early skip ([isDismiss] = false, beta = 0.25) or queue dismiss
     * ([isDismiss] = true, beta = 0.40). Excludes [song] and penalizes its artist for 8 picks.
     */
    fun onNegativeFeedback(
        session: SmartShuffleSession,
        song: Song,
        isDismiss: Boolean,
        index: RecIndex,
        privateSession: Boolean = false,
        config: SmartShuffleConfig = SmartShuffleConfig(),
    ): SmartShuffleSession {
        if (privateSession) return session
        val beta = (if (isDismiss) config.dismissBeta else config.skipBeta).toDouble()
        val cur = session.sessionVector
        val songVec = index.vectorOf(song.unique_id)
        val shifted = if (cur != null && songVec != null) {
            val acc = DoubleArray(RecIndex.DIMS) { d -> cur[d].toDouble() - beta * songVec[d].toDouble() }
            normalizeVector(acc) ?: cur
        } else {
            cur
        }
        val artist = artistKey(song)
        val nextPenalties = session.penalizedArtists.toMutableMap()
        if (artist.isNotEmpty()) nextPenalties[artist] = config.artistSkipPenaltyPicks
        return session.copy(
            sessionVector = shifted,
            sessionExcluded = session.sessionExcluded + song.unique_id,
            penalizedArtists = nextPenalties,
        )
    }

    /**
     * Evaluates a stopped song using [Recommender.labelOf] (existing 30 s / 0.4 / 0.8 rules).
     * Returns updated session and whether upcoming smart picks should be re-picked.
     */
    fun applyListenOutcome(
        session: SmartShuffleSession,
        song: Song,
        event: PlayEvent,
        index: RecIndex,
        privateSession: Boolean = false,
        config: SmartShuffleConfig = SmartShuffleConfig(),
    ): Pair<SmartShuffleSession, Boolean> {
        if (privateSession) return session to false
        return when (Recommender.labelOf(event)) {
            1.0 -> onCompleted(session, song, index, privateSession = false, config = config) to false
            0.0 -> onNegativeFeedback(session, song, isDismiss = false, index = index, privateSession = false, config = config) to true
            else -> session.copy(sessionExcluded = session.sessionExcluded + song.unique_id) to false
        }
    }

    /**
     * Picks up to [count] next songs for Smart Shuffle without duplicates, rejected songs,
     * ineligible tracks, or already-excluded songs.
     */
    fun pickNext(
        session: SmartShuffleSession,
        count: Int,
        songs: List<Song>,
        byId: Map<String, Song>,
        index: RecIndex,
        recommender: Recommender,
        rejected: Set<String>,
        exclude: Set<String>,
        lastHeardMs: Map<String, Long>,
        taste: TasteSettings,
        now: Moment,
        anchor: Song? = null,
        config: SmartShuffleConfig = SmartShuffleConfig(),
    ): SmartPickResult {
        val mark = TimeSource.Monotonic.markNow()
        if (count <= 0 || songs.isEmpty()) {
            return SmartPickResult(emptyList(), session, usedVectors = false, candidateCount = 0, elapsedNs = mark.elapsedNow().inWholeNanoseconds)
        }

        val blocked = HashSet<String>(exclude.size + rejected.size + session.sessionExcluded.size + 16).apply {
            addAll(exclude)
            addAll(rejected)
            addAll(session.sessionExcluded)
        }

        val sessionVec = session.sessionVector
        val hasVectorMode = index.hasVectors && sessionVec != null
        var nextSession = session
        if (!hasVectorMode && !session.metadataFallbackLogged) {
            PlayLog.log(
                "recs",
                "smart shuffle: metadata-only fallback (indexSize=${index.size}, hasSessionVec=${sessionVec != null})",
            )
            nextSession = nextSession.copy(metadataFallbackLogged = true)
        }

        val candidates: List<Pair<Song, Float>> = if (hasVectorMode) {
            buildVectorCandidates(sessionVec!!, nextSession.mode, songs, byId, index, blocked, config)
        } else {
            buildMetadataCandidates(nextSession.mode, songs, blocked, nextSession.seed, nextSession.pickCount, config)
        }

        if (candidates.isEmpty()) {
            val ns = mark.elapsedNow().inWholeNanoseconds
            return SmartPickResult(emptyList(), nextSession, usedVectors = hasVectorMode, candidateCount = 0, elapsedNs = ns)
        }

        val pickedUids = HashSet<String>(count * 2)
        val picks = ArrayList<SmartPick>(count)
        var curAnchor = anchor ?: nextSession.recentCompleted.firstOrNull()?.let { byId[it] }
        var curRecentArtists = nextSession.recentPickArtists
        var curPenalties = nextSession.penalizedArtists
        var curPickCount = nextSession.pickCount

        repeat(count) {
            val slot = curPickCount + 1
            val isRediscoverySlot = nextSession.mode == SmartShuffleMode.REDISCOVERY &&
                config.rediscoveryEveryN > 0 &&
                slot % config.rediscoveryEveryN == 0

            val chosen = selectOnePick(
                slot = slot,
                mode = nextSession.mode,
                isRediscoverySlot = isRediscoverySlot,
                candidates = candidates,
                pickedUids = pickedUids,
                curAnchor = curAnchor,
                curRecentArtists = curRecentArtists,
                curPenalties = curPenalties,
                index = index,
                recommender = recommender,
                hasVectorMode = hasVectorMode,
                lastHeardMs = lastHeardMs,
                taste = taste,
                now = now,
                seed = nextSession.seed,
                config = config,
            ) ?: return@repeat

            val tag = if (isRediscoverySlot && chosen.plays <= config.rediscoveryMaxPlays) {
                SmartPickKind.REDISCOVERY
            } else {
                SmartPickKind.FLOW
            }
            picks += SmartPick(chosen, tag)
            pickedUids += chosen.unique_id
            curAnchor = chosen
            curPickCount = slot

            val chosenArtist = artistKey(chosen)
            if (chosenArtist.isNotEmpty()) {
                curRecentArtists = (listOf(chosenArtist) + curRecentArtists).take(config.artistCooldownPicks)
            }
            if (curPenalties.isNotEmpty()) {
                val decremented = HashMap<String, Int>(curPenalties.size)
                for ((a, left) in curPenalties) {
                    if (left > 1) decremented[a] = left - 1
                }
                curPenalties = decremented
            }
        }

        val updatedSession = nextSession.copy(
            recentPickArtists = curRecentArtists,
            penalizedArtists = curPenalties,
            pickCount = curPickCount,
        )
        val elapsedNs = mark.elapsedNow().inWholeNanoseconds
        val elapsedMs = (elapsedNs / 100_000L) / 10.0
        PlayLog.log(
            "recs",
            "smart shuffle: picked ${picks.size} (${updatedSession.mode}, vectors=$hasVectorMode, pool=${candidates.size}) in ${elapsedMs}ms",
        )
        return SmartPickResult(picks, updatedSession, usedVectors = hasVectorMode, candidateCount = candidates.size, elapsedNs = elapsedNs)
    }

    private fun buildVectorCandidates(
        sessionVec: FloatArray,
        mode: SmartShuffleMode,
        songs: List<Song>,
        byId: Map<String, Song>,
        index: RecIndex,
        blocked: Set<String>,
        config: SmartShuffleConfig,
    ): List<Pair<Song, Float>> {
        val top = index.topK(sessionVec, config.candidatePoolK, blocked) { uid ->
            val s = byId[uid] ?: return@topK false
            RecEligibility.isEligible(s)
        }
        val seen = HashSet<String>(top.size + config.rediscoverySampleSize)
        val out = ArrayList<Pair<Song, Float>>(top.size + config.rediscoverySampleSize)
        for (sc in top) {
            val s = byId[sc.uid] ?: continue
            if (seen.add(sc.uid)) out += s to sc.similarity
        }
        if (mode == SmartShuffleMode.REDISCOVERY && config.rediscoverySampleSize > 0) {
            val perBucket = (config.rediscoverySampleSize / 3).coerceAtLeast(1)
            val b0 = ArrayList<Pair<Song, Float>>(perBucket)
            val b1 = ArrayList<Pair<Song, Float>>(perBucket)
            val b2 = ArrayList<Pair<Song, Float>>(perBucket)
            for (s in songs) {
                val uid = s.unique_id
                if (uid in seen || uid in blocked || s.plays > config.rediscoveryMaxPlays) continue
                if (!RecEligibility.isEligible(s)) continue
                val sim = if (uid in index) index.cosineToQuery(uid, sessionVec) else 0f
                val target = when (s.plays) {
                    0L -> b0
                    1L -> b1
                    else -> b2
                }
                if (target.size < perBucket) target += s to sim
                if (b0.size >= perBucket && b1.size >= perBucket && b2.size >= perBucket) break
            }
            for (bucket in listOf(b0, b1, b2)) {
                for (pair in bucket) {
                    if (seen.add(pair.first.unique_id)) out += pair
                }
            }
        }
        return out
    }

    private fun buildMetadataCandidates(
        mode: SmartShuffleMode,
        songs: List<Song>,
        blocked: Set<String>,
        seed: Long,
        pickCount: Int,
        config: SmartShuffleConfig,
    ): List<Pair<Song, Float>> {
        val eligible = ArrayList<Song>()
        for (s in songs) {
            if (s.unique_id !in blocked && RecEligibility.isEligible(s)) eligible += s
        }
        if (eligible.size <= config.metadataFallbackPoolMax) {
            return eligible.map { it to 0f }
        }
        val rnd = Random(seed xor (pickCount.toLong() * 0x517cc1b727220a95L))
        val pool = eligible.toMutableList()
        pool.shuffle(rnd)
        val picked = LinkedHashMap<String, Song>(config.metadataFallbackPoolMax)
        if (mode == SmartShuffleMode.REDISCOVERY) {
            val perBucket = (config.rediscoverySampleSize / 3).coerceAtLeast(1)
            for (playsTarget in 0L..2L) {
                var added = 0
                for (s in pool) {
                    if (s.plays == playsTarget && picked.put(s.unique_id, s) == null) {
                        added++
                        if (added >= perBucket) break
                    }
                }
            }
        }
        for (s in pool) {
            if (picked.size >= config.metadataFallbackPoolMax) break
            picked.putIfAbsent(s.unique_id, s)
        }
        return picked.values.map { it to 0f }
    }

    private fun selectOnePick(
        slot: Int,
        mode: SmartShuffleMode,
        isRediscoverySlot: Boolean,
        candidates: List<Pair<Song, Float>>,
        pickedUids: Set<String>,
        curAnchor: Song?,
        curRecentArtists: List<String>,
        curPenalties: Map<String, Int>,
        index: RecIndex,
        recommender: Recommender,
        hasVectorMode: Boolean,
        lastHeardMs: Map<String, Long>,
        taste: TasteSettings,
        now: Moment,
        seed: Long,
        config: SmartShuffleConfig,
    ): Song? {
        val anchorId = curAnchor?.unique_id
        val anchorRaw = anchorId?.let { index.rawOf(it) }
        val anchorGenre = curAnchor?.genre?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val rng = Random(seed xor (slot.toLong() * 0x517cc1b727220a95L))
        val jitterScale = if (mode == SmartShuffleMode.FLOW) config.jitterFlow else config.jitterRediscovery
        val soundW = if (mode == SmartShuffleMode.FLOW) config.soundWeightFlow else config.soundWeightRediscovery
        val recW = if (mode == SmartShuffleMode.FLOW) config.recWeightFlow else config.recWeightRediscovery
        val stepW = if (mode == SmartShuffleMode.FLOW) config.tempoStepWeightFlow else config.tempoStepWeightRediscovery

        val hasLowPlayCandidate = isRediscoverySlot && candidates.any { (s, _) ->
            s.unique_id !in pickedUids && s.plays <= config.rediscoveryMaxPlays
        }

        var bestSong: Song? = null
        var bestScore = Double.NEGATIVE_INFINITY

        for ((song, rawSim) in candidates) {
            val uid = song.unique_id
            if (uid in pickedUids) continue
            if (hasLowPlayCandidate && song.plays > config.rediscoveryMaxPlays) continue

            val recScore = if (hasVectorMode) {
                recommender.predict(uid, now.hour, after = anchorId)
            } else {
                recommender.predictWithoutSound(uid, now.hour, after = anchorId)
            }

            var score = if (hasVectorMode) {
                val sim01 = ((rawSim.toDouble() + 1.0) * 0.5).coerceIn(0.0, 1.0)
                soundW * sim01 + recW * recScore
            } else {
                val genreMatch = if (anchorGenre != null && song.genre?.trim()?.lowercase() == anchorGenre) {
                    config.metadataGenreBonus
                } else {
                    0.0
                }
                recScore + genreMatch
            }

            if (isRediscoverySlot && song.plays <= config.rediscoveryMaxPlays) {
                score += config.rediscoveryBonus
            }

            if (taste.restRecent) {
                val heardAt = maxOf(lastHeardMs[uid] ?: 0L, song.last_played_at ?: 0L)
                if (heardAt > 0L && now.epochMs - heardAt < config.recencyRestMs) {
                    score -= config.recencyPenalty
                }
            }

            val artist = artistKey(song)
            if (artist.isNotEmpty()) {
                if (artist in curRecentArtists) score -= config.artistCooldownPenalty
                if ((curPenalties[artist] ?: 0) > 0) score -= config.artistSkipPenalty
            }

            if (hasVectorMode && anchorRaw != null) {
                val candRaw = index.rawOf(uid)
                if (candRaw != null) {
                    val stepCost = RecMixes.step(anchorRaw, candRaw)
                    score -= stepCost * stepW
                    if (stepCost > config.tempoStepHardLimit) {
                        score -= config.tempoStepOverflowPenalty * (stepCost - config.tempoStepHardLimit)
                    }
                }
            }

            if (jitterScale > 0.0) {
                score += (rng.nextDouble() - 0.5) * 2.0 * jitterScale
            }

            if (score > bestScore || (score == bestScore && bestSong != null && uid < bestSong.unique_id)) {
                bestScore = score
                bestSong = song
            }
        }
        return bestSong
    }

    private fun artistKey(song: Song): String = firstArtist(song.artist).lowercase()

    private fun normalizeVector(acc: DoubleArray): FloatArray? {
        var normSq = 0.0
        for (d in 0 until RecIndex.DIMS) normSq += acc[d] * acc[d]
        if (normSq <= 1e-12) return null
        val inv = 1.0 / sqrt(normSq)
        return FloatArray(RecIndex.DIMS) { d -> (acc[d] * inv).toFloat() }
    }
}
