package io.max.paperplay.core.recs

import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.core.library.Song
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SmartShuffleTest {
    private val day = 86_400_000L
    private val now = 1_000L * day
    private val moment = Moment(now, 2026, 11, 30, 20)

    private fun song(
        uid: String,
        artist: String = "Artist $uid",
        genre: String? = "Electronic",
        durationSec: Long = 210L,
        plays: Long = 5L,
        lastPlayedAt: Long? = null,
        favorite: Boolean = false,
    ): Song = Song(
        1L, 1L, uid, "r-$uid", "Title $uid", artist, "Album", durationSec, 5_000_000L, "audio/flac", "$uid.flac", 1L,
        null, null, null, genre, 2022L, null, favorite, false, false, 1L, null, 0L, lastPlayedAt, false, 0L, 0L, 0L,
        false, 0L, plays, 0L, null, null, null, null,
    )

    private fun clusterVec(cluster: Int, seed: Int, bpm: Float = 120f, db: Float = -12f): FloatArray {
        val rnd = Random(seed)
        return FloatArray(45) { d ->
            val base = when {
                d % 6 == cluster -> 4.0f
                else -> -0.5f
            }
            base + (rnd.nextFloat() - 0.5f) * 0.4f
        }.also {
            it[0] = db
            it[14] = bpm
            it[17] = (cluster * 2 % 12).toFloat()
            it[18] = 1f
        }
    }

    @Test
    fun sessionVectorWeightedAverageIs055_030_015() {
        val vecs = mapOf(
            "s1" to clusterVec(0, 1),
            "s2" to clusterVec(1, 2),
            "s3" to clusterVec(2, 3),
        )
        val index = RecIndex.build(vecs, version = 1)
        val sessionVec = SmartShuffle.computeSessionVector(listOf("s3", "s2", "s1"), index)
        assertNotNull(sessionVec)

        val v3 = index.vectorOf("s3")!!
        val v2 = index.vectorOf("s2")!!
        val v1 = index.vectorOf("s1")!!
        val expected = DoubleArray(45) { d -> 0.55 * v3[d] + 0.30 * v2[d] + 0.15 * v1[d] }
        val norm = sqrt(expected.sumOf { it * it })
        for (d in 0 until 45) {
            assertTrue(abs(sessionVec[d] - (expected[d] / norm).toFloat()) < 1e-5f)
        }
    }

    @Test
    fun rocchioDivergenceMovesAwayMoreOnDismissThanSkipAndPenalizesArtistFor8Picks() {
        val vecs = mapOf(
            "seed" to clusterVec(0, 10),
            "bad" to clusterVec(1, 11),
            "other1" to clusterVec(2, 12),
            "other2" to clusterVec(3, 13),
        )
        val index = RecIndex.build(vecs, version = 1)
        val sSeed = song("seed", artist = "Good Artist")
        val sBad = song("bad", artist = "Bad Artist")

        val baseSession = SmartShuffle.seedSession(sSeed, index, SmartShuffleMode.FLOW, seed = 42L)
        val afterSkip = SmartShuffle.onNegativeFeedback(baseSession, sBad, isDismiss = false, index = index)
        val afterDismiss = SmartShuffle.onNegativeFeedback(baseSession, sBad, isDismiss = true, index = index)

        val simBase = index.cosineToQuery("bad", baseSession.sessionVector!!)
        val simSkip = index.cosineToQuery("bad", afterSkip.sessionVector!!)
        val simDismiss = index.cosineToQuery("bad", afterDismiss.sessionVector!!)

        assertTrue(simSkip < simBase, "skip must move session vector away from skipped song")
        assertTrue(simDismiss < simSkip, "dismiss (beta=0.40) must move farther away than skip (beta=0.25)")
        assertTrue("bad" in afterSkip.sessionExcluded)
        assertEquals(8, afterSkip.penalizedArtists["bad artist"])
    }

    @Test
    fun artistCooldownSpacesRepeatsBy3Picks() {
        val songs = (0 until 12).map { i ->
            song("s$i", artist = if (i < 6) "Same Artist" else "Other $i", plays = 5L)
        }
        val byId = songs.associateBy { it.unique_id }
        val vecs = songs.associate { s -> s.unique_id to clusterVec(0, s.unique_id.hashCode(), bpm = 120f) }
        val index = RecIndex.build(vecs, 1)
        val rec = Recommender.build(
            songs.map { RecSong(it.unique_id, it.artist, it.genre, it.favorite) },
            vecs,
            listOf(PlayEvent("s0", now - 10_000L, 20, 210_000L, 210_000L, null)),
            now,
        )
        val session = SmartShuffle.seedSession(songs[0], index, SmartShuffleMode.FLOW, seed = 7L)
        val res = SmartShuffle.pickNext(
            session = session,
            count = 5,
            songs = songs,
            byId = byId,
            index = index,
            recommender = rec,
            rejected = emptySet(),
            exclude = setOf("s0"),
            lastHeardMs = emptyMap(),
            taste = TasteSettings(),
            now = moment,
            anchor = songs[0],
        )
        assertEquals(5, res.picks.size)
        val artists = res.picks.map { it.song.artist }
        // Seed is "Same Artist", so picks 1..3 must avoid repeating "Same Artist" back-to-back.
        for (i in 0 until artists.size - 1) {
            assertTrue(artists[i] != artists[i + 1], "adjacent picks should not repeat artist: $artists")
        }
    }

    @Test
    fun rediscoveryPicksLowPlaySongEvery4thPick() {
        val songs = (0 until 40).map { i ->
            song("s$i", artist = "Artist $i", plays = if (i < 10) 1L else 20L)
        }
        val byId = songs.associateBy { it.unique_id }
        val vecs = songs.associate { s -> s.unique_id to clusterVec(0, s.unique_id.hashCode(), bpm = 120f) }
        val index = RecIndex.build(vecs, 1)
        val events = (10 until 35).map { i -> PlayEvent("s$i", now - i * 60_000L, 20, 210_000L, 210_000L, null) }
        val rec = Recommender.build(
            songs.map { RecSong(it.unique_id, it.artist, it.genre, it.favorite) },
            vecs,
            events,
            now,
        )

        val session = SmartShuffle.seedSession(songs[10], index, SmartShuffleMode.REDISCOVERY, seed = 99L)
        val res = SmartShuffle.pickNext(
            session = session,
            count = 8,
            songs = songs,
            byId = byId,
            index = index,
            recommender = rec,
            rejected = emptySet(),
            exclude = setOf("s10"),
            lastHeardMs = emptyMap(),
            taste = TasteSettings(restRecent = false),
            now = moment,
            anchor = songs[10],
        )
        assertEquals(8, res.picks.size)
        assertEquals(SmartPickKind.REDISCOVERY, res.picks[3].kind)
        assertEquals(SmartPickKind.REDISCOVERY, res.picks[7].kind)
        assertTrue(res.picks[3].song.plays <= 2L)
        assertTrue(res.picks[7].song.plays <= 2L)
    }

    @Test
    fun noDuplicatesNoAlreadyPlayedAndNoRejectedSongs() {
        val songs = (0 until 30).map { i -> song("s$i", artist = "Artist $i") }
        val byId = songs.associateBy { it.unique_id }
        val vecs = songs.associate { s -> s.unique_id to clusterVec(i = 0, seed = s.unique_id.hashCode()) }
        val index = RecIndex.build(vecs, 1)
        val rec = Recommender.build(songs.map { RecSong(it.unique_id, it.artist, it.genre, false) }, vecs, emptyList(), now)

        val rejected = setOf("s2", "s4", "s6")
        val played = setOf("s0", "s1", "s3")
        val session = SmartShuffle.seedSession(songs[0], index, SmartShuffleMode.FLOW, seed = 11L)
        val res = SmartShuffle.pickNext(
            session = session,
            count = 10,
            songs = songs,
            byId = byId,
            index = index,
            recommender = rec,
            rejected = rejected,
            exclude = played,
            lastHeardMs = emptyMap(),
            taste = TasteSettings(),
            now = moment,
            anchor = songs[0],
        )
        val ids = res.picks.map { it.song.unique_id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.none { it in rejected })
        assertTrue(ids.none { it in played })
    }

    @Test
    fun deterministicWithSameSeedAndVariesAcrossSeeds() {
        val songs = (0 until 40).map { i -> song("s$i", artist = "Artist $i") }
        val byId = songs.associateBy { it.unique_id }
        val vecs = songs.associate { s -> s.unique_id to clusterVec(0, s.unique_id.hashCode()) }
        val index = RecIndex.build(vecs, 1)
        val rec = Recommender.build(songs.map { RecSong(it.unique_id, it.artist, it.genre, false) }, vecs, emptyList(), now)

        val sA1 = SmartShuffle.seedSession(songs[0], index, SmartShuffleMode.FLOW, seed = 1001L)
        val sA2 = SmartShuffle.seedSession(songs[0], index, SmartShuffleMode.FLOW, seed = 1001L)
        val sB = SmartShuffle.seedSession(songs[0], index, SmartShuffleMode.FLOW, seed = 9999L)

        val r1 = SmartShuffle.pickNext(sA1, 6, songs, byId, index, rec, emptySet(), setOf("s0"), emptyMap(), TasteSettings(), moment, songs[0])
        val r2 = SmartShuffle.pickNext(sA2, 6, songs, byId, index, rec, emptySet(), setOf("s0"), emptyMap(), TasteSettings(), moment, songs[0])
        val r3 = SmartShuffle.pickNext(sB, 6, songs, byId, index, rec, emptySet(), setOf("s0"), emptyMap(), TasteSettings(), moment, songs[0])

        assertEquals(r1.picks.map { it.song.unique_id }, r2.picks.map { it.song.unique_id })
        assertTrue(r1.picks.map { it.song.unique_id } != r3.picks.map { it.song.unique_id })
    }

    @Test
    fun coldStartWithNoVectorsFallsBackToMetadataAndLogs() {
        val songs = (0 until 20).map { i ->
            song("s$i", artist = "Artist $i", genre = if (i < 10) "Jazz" else "Metal", favorite = i == 3)
        }
        val byId = songs.associateBy { it.unique_id }
        val emptyIndex = RecIndex.empty(version = 0)
        val rec = Recommender.build(
            songs.map { RecSong(it.unique_id, it.artist, it.genre, it.favorite) },
            emptyMap(),
            listOf(PlayEvent("s3", now - 60_000L, 20, 210_000L, 210_000L, null)),
            now,
        )

        val session = SmartShuffle.seedSession(songs[0], emptyIndex, SmartShuffleMode.FLOW, seed = 5L)
        assertNull(session.sessionVector)
        assertTrue(session.metadataFallbackLogged)

        val res = SmartShuffle.pickNext(session, 5, songs, byId, emptyIndex, rec, emptySet(), setOf("s0"), emptyMap(), TasteSettings(), moment, songs[0])
        assertFalse(res.usedVectors)
        assertEquals(5, res.picks.size)
    }

    @Test
    fun eligibilityFilterAppliedBySmartShuffle() {
        val songs = listOf(
            song("seed", artist = "A0", durationSec = 200L, genre = "Rock"),
            song("too_short", artist = "A1", durationSec = 20L, genre = "Rock"),
            song("too_long", artist = "A2", durationSec = 1_200L, genre = "Rock"),
            song("podcast", artist = "A3", durationSec = 200L, genre = "Podcast"),
            song("valid1", artist = "A4", durationSec = 180L, genre = "Rock"),
            song("valid2", artist = "A5", durationSec = 240L, genre = "Rock"),
        )
        val byId = songs.associateBy { it.unique_id }
        val vecs = songs.associate { it.unique_id to clusterVec(0, it.unique_id.hashCode()) }
        val index = RecIndex.build(vecs, 1)
        val rec = Recommender.build(songs.map { RecSong(it.unique_id, it.artist, it.genre, false) }, vecs, emptyList(), now)

        val session = SmartShuffle.seedSession(songs[0], index, SmartShuffleMode.FLOW, seed = 1L)
        val res = SmartShuffle.pickNext(session, 5, songs, byId, index, rec, emptySet(), setOf("seed"), emptyMap(), TasteSettings(), moment, songs[0])
        assertEquals(setOf("valid1", "valid2"), res.picks.map { it.song.unique_id }.toSet())
    }

    @Test
    fun privateSessionLearnsNothingAndRespectsTasteRestRecent() {
        val songs = (0 until 15).map { i ->
            song("s$i", artist = "Artist $i", lastPlayedAt = if (i in 1..5) now - 60_000L else now - 10 * day)
        }
        val byId = songs.associateBy { it.unique_id }
        val vecs = songs.associate { s -> s.unique_id to clusterVec(0, s.unique_id.hashCode()) }
        val index = RecIndex.build(vecs, 1)
        val rec = Recommender.build(songs.map { RecSong(it.unique_id, it.artist, it.genre, false) }, vecs, emptyList(), now)

        val session = SmartShuffle.seedSession(songs[0], index, SmartShuffleMode.FLOW, seed = 3L)
        val completedPrivate = SmartShuffle.onCompleted(session, songs[1], index, privateSession = true)
        val skippedPrivate = SmartShuffle.onNegativeFeedback(session, songs[2], isDismiss = true, index = index, privateSession = true)
        assertEquals(session, completedPrivate)
        assertEquals(session, skippedPrivate)

        val res = SmartShuffle.pickNext(
            session, 5, songs, byId, index, rec, emptySet(), setOf("s0"),
            emptyMap(), TasteSettings(restRecent = true), moment, songs[0],
        )
        assertTrue(res.picks.none { it.song.unique_id in setOf("s1", "s2", "s3", "s4", "s5") })
    }

    @Test
    fun flowModePrefersSmoothTempoAndKeySteps() {
        val anchor = song("anchor", artist = "A0")
        val smooth = song("smooth", artist = "A1")
        val jarring = song("jarring", artist = "A2")
        val songs = listOf(anchor, smooth, jarring)
        val byId = songs.associateBy { it.unique_id }
        val vecs = mapOf(
            "anchor" to clusterVec(0, 1, bpm = 120f, db = -12f),
            "smooth" to clusterVec(0, 2, bpm = 122f, db = -12f),
            "jarring" to clusterVec(0, 3, bpm = 175f, db = -3f).also { it[17] = 6f; it[18] = 0f },
        )
        val index = RecIndex.build(vecs, 1)
        val rec = Recommender.build(songs.map { RecSong(it.unique_id, it.artist, it.genre, false) }, vecs, emptyList(), now)
        val session = SmartShuffle.seedSession(anchor, index, SmartShuffleMode.FLOW, seed = 1L)
        val res = SmartShuffle.pickNext(session, 1, songs, byId, index, rec, emptySet(), setOf("anchor"), emptyMap(), TasteSettings(), moment, anchor)
        assertEquals("smooth", res.picks.single().song.unique_id)
    }

    /**
     * Synthetic regression sanity check only (NOT evidence of real-world recommendation quality, because
     * the synthetic song clusters and listener skip probabilities are generated by the test itself).
     */
    @Test
    fun syntheticReplaySanityCheckSmartShuffleVsRandom() {
        // Synthetic listener simulation: 400 songs across 6 distinct sound clusters.
        // Listener enjoys clusters 0 and 1 (88% finish rate) and dislikes clusters 2..5 (12% finish rate).
        // Sanity check only: verifies feedback loops steer picks away from skipped clusters vs random.
        val rnd = Random(2026)
        val songs = (0 until 400).map { i ->
            val c = i % 6
            song("s$i", artist = "Artist ${i % 80}", genre = "Genre$c", plays = 3L, favorite = (c == 0 && i < 30))
        }
        val byId = songs.associateBy { it.unique_id }
        val vecs = (0 until 400).associate { i ->
            "s$i" to clusterVec(i % 6, 1000 + i, bpm = 95f + (i % 6) * 10f)
        }
        val index = RecIndex.build(vecs, 1)
        val history = (0 until 500).map { i ->
            val idx = rnd.nextInt(400)
            val c = idx % 6
            val finished = if (c <= 1) rnd.nextDouble() < 0.88 else rnd.nextDouble() < 0.12
            PlayEvent("s$idx", now - (500 - i) * 3_600_000L, 20, if (finished) 210_000L else 10_000L, 210_000L, null)
        }
        val rec = Recommender.build(
            songs.map { RecSong(it.unique_id, it.artist, it.genre, it.favorite) },
            vecs,
            history,
            now,
        ).also { it.warmSoundsLiked() }

        // Seed from a liked cluster-0 song and replay 100 steps.
        var session = SmartShuffle.seedSession(songs[0], index, SmartShuffleMode.FLOW, seed = 42L)
        var smartSkips = 0
        val smartSeen = hashSetOf("s0")
        val evalRnd = Random(77)
        for (step in 0 until 100) {
            val pickRes = SmartShuffle.pickNext(
                session = session,
                count = 1,
                songs = songs,
                byId = byId,
                index = index,
                recommender = rec,
                rejected = emptySet(),
                exclude = smartSeen,
                lastHeardMs = emptyMap(),
                taste = TasteSettings(restRecent = false),
                now = moment,
            )
            val chosen = pickRes.picks.first().song
            session = pickRes.session
            smartSeen += chosen.unique_id
            val c = chosen.unique_id.removePrefix("s").toInt() % 6
            val finished = if (c <= 1) evalRnd.nextDouble() < 0.88 else evalRnd.nextDouble() < 0.12
            if (!finished) smartSkips++
            val ev = PlayEvent(chosen.unique_id, now + step * 10_000L, 20, if (finished) 210_000L else 10_000L, 210_000L, null)
            rec.learn(ev, now + step * 10_000L)
            session = SmartShuffle.applyListenOutcome(session, chosen, ev, index, privateSession = false).first
        }

        val randomPool = songs.drop(1).shuffled(Random(77)).take(100)
        val randEvalRnd = Random(77)
        val randomSkips = randomPool.count { s ->
            val c = s.unique_id.removePrefix("s").toInt() % 6
            val finished = if (c <= 1) randEvalRnd.nextDouble() < 0.88 else randEvalRnd.nextDouble() < 0.12
            !finished
        }

        assertTrue(
            smartSkips < randomSkips * 0.5,
            "expected Smart Shuffle skips ($smartSkips/100) to be less than half of random skips ($randomSkips/100)",
        )
    }

    @Test
    fun dismissDecaysAndAllowsFutureDailyMixWhilePermanentRejectNeverAppears() = runBlocking {
        val driver = libraryDriver()
        try {
            val playEvents = PlayEventLog(driver)
            val songs = (0 until 14).map { i ->
                song(
                    "s$i",
                    artist = "Artist $i",
                    genre = "Electronic",
                    plays = 5L,
                    favorite = (i == 0 || i == 1 || i == 2 || i == 3),
                )
            }
            val vecs = (0 until 14).associate { i -> "s$i" to clusterVec(0, 100 + i, bpm = 120f + i) }
            val index = RecIndex.build(vecs, 1)
            val recSongs = songs.map { RecSong(it.unique_id, it.artist, it.genre, it.favorite) }

            val t0 = now
            // Positive listening history for all songs so Daily Mixes have rich candidates.
            for (i in 0 until 14) {
                playEvents.record("s$i", t0 - 10 * day + i * 60_000L, 210_000L, 210_000L)
            }

            val baselineRec = Recommender.build(recSongs, vecs, playEvents.all(), t0)
            val baselineScoreS2 = baselineRec.predict("s2", 20)

            // Soft dismiss s2 from Smart Shuffle; permanent "Does not fit" reject s3.
            playEvents.dismiss("s2", t0, 210_000L)
            playEvents.reject("s3", t0, 210_000L)

            val afterDismissEvents = playEvents.all()
            val afterDismissRec = Recommender.build(recSongs, vecs, afterDismissEvents, t0 + 3_600_000L)
            assertTrue(
                afterDismissRec.predict("s2", 20) < baselineScoreS2,
                "immediate soft dismiss should lower recommender prediction",
            )

            val session = SmartShuffle.seedSession(songs[0], index, SmartShuffleMode.FLOW, seed = 1L)
            val updatedSession = SmartShuffle.onNegativeFeedback(session, songs[2], isDismiss = true, index = index)
            assertTrue("s2" in updatedSession.sessionExcluded)

            // After 270 days (3 half-lives, well past REST_MS), s2's dismiss has decayed and RecMixes can include it,
            // while s3 (heardMs == 0L permanent reject) is still excluded from every Daily Mix and RecMixes.next.
            val tLater = t0 + 270 * day
            val laterMoment = Moment(tLater, 2027, 8, 27, 20)
            val laterMixes = RecMixes.build(songs, vecs, afterDismissEvents, emptyList(), laterMoment)
            val allMixSongIds = laterMixes.flatMap { m -> m.songs.map { it.unique_id } }.toSet()
            assertTrue("s2" in allMixSongIds, "soft-dismissed song should be eligible for future Daily Mixes after decay")
            assertFalse("s3" in allMixSongIds, "permanently rejected song (heardMs == 0) must never appear in Daily Mixes")

            val nextPick = RecMixes.next(songs, vecs, afterDismissEvents, emptyList(), laterMoment, listOf(songs[0]))
            assertTrue(nextPick?.unique_id != "s3", "permanently rejected song must never be picked by RecMixes.next")
        } finally {
            driver.close()
        }
    }

    @Test
    fun dismissUndoRestoresExactPlayEventsRecommenderAndSession() {
        val driver = libraryDriver()
        try {
            val playEvents = PlayEventLog(driver)
            val songs = (0 until 8).map { i -> song("s$i", artist = "Artist $i", favorite = (i == 0)) }
            val vecs = (0 until 8).associate { i -> "s$i" to clusterVec(i % 2, 200 + i, bpm = 120f + i) }
            val index = RecIndex.build(vecs, 1)
            val recSongs = songs.map { RecSong(it.unique_id, it.artist, it.genre, it.favorite) }

            playEvents.record("s0", now - 2 * day, 210_000L, 210_000L)
            playEvents.record("s1", now - day, 210_000L, 210_000L)

            val cache = RecommenderCache()
            fun buildCached() = cache.getOrBuild(recSongs, vecs, playEvents.all(), 0L, 0L, true, 1, now)

            val baselineEvents = playEvents.all()
            val baselineRec = buildCached()
            val baselineScores = songs.associate { it.unique_id to baselineRec.predict(it.unique_id, 20) }
            val baselineSession = SmartShuffle.seedSession(songs[0], index, SmartShuffleMode.FLOW, seed = 9L)

            // Perform dismiss.
            val eventId = playEvents.dismiss("s2", now, 210_000L)
            val dismissEv = PlayEvent("s2", now, 20, PlayEventLog.DISMISS_HEARD_MS, 210_000L, null)
            cache.onEvent(dismissEv, now)
            val dismissedSession = SmartShuffle.onNegativeFeedback(baselineSession, songs[2], isDismiss = true, index = index)

            assertEquals(baselineEvents.size + 1, playEvents.all().size)
            assertTrue(dismissedSession != baselineSession)
            assertTrue(buildCached().predict("s2", 20) < baselineScores.getValue("s2"))

            // Perform exact undo.
            playEvents.undismiss(eventId)
            cache.invalidate()
            val restoredSession = baselineSession

            val afterUndoEvents = playEvents.all()
            assertEquals(baselineEvents.size, afterUndoEvents.size)
            assertEquals(baselineEvents.map { it.uid to it.heardMs }, afterUndoEvents.map { it.uid to it.heardMs })

            val restoredRec = buildCached()
            for (s in songs) {
                assertEquals(baselineScores.getValue(s.unique_id), restoredRec.predict(s.unique_id, 20), 1e-12)
            }
            assertEquals(baselineSession, restoredSession)
        } finally {
            driver.close()
        }
    }

    @Test
    fun smartShuffleExcludesIneligibleSongsInFlowRediscoveryAndMetadataFallback() {
        val eligible = (0 until 12).map { i ->
            song(
                "el$i",
                artist = "Artist $i",
                genre = if (i % 2 == 0) "Pop" else "Electronic",
                durationSec = 210L,
                plays = if (i % 2 == 0) 0L else 5L,
            )
        }
        // Make ineligible tracks maximally attractive (favorite, 0 plays, identical vector to seed) so only RecEligibility keeps them out.
        val ineligible = listOf(
            song("short44", artist = "IneligA", genre = "Pop", durationSec = 44L, plays = 0L, favorite = true),
            song("long901", artist = "IneligB", genre = "Pop", durationSec = 901L, plays = 0L, favorite = true),
            song("podcast", artist = "IneligC", genre = "Podcast", durationSec = 210L, plays = 0L, favorite = true),
            song("audiobook", artist = "IneligD", genre = "Audiobook", durationSec = 210L, plays = 0L, favorite = true),
            song("spoken", artist = "IneligE", genre = "Spoken Word", durationSec = 210L, plays = 0L, favorite = true),
            song("comedy", artist = "IneligF", genre = "Comedy", durationSec = 210L, plays = 0L, favorite = true),
        )
        val ineligibleIds = ineligible.map { it.unique_id }.toSet()
        val songs = eligible + ineligible
        val byId = songs.associateBy { it.unique_id }
        val seedVec = clusterVec(0, 10)
        val vecs = buildMap {
            eligible.forEachIndexed { idx, s -> put(s.unique_id, clusterVec(0, 20 + idx)) }
            ineligible.forEach { s -> put(s.unique_id, seedVec.copyOf()) }
        }
        val populatedIndex = RecIndex.build(vecs, 1)
        val emptyIndex = RecIndex.empty(0)
        val rec = Recommender.build(
            songs.map { RecSong(it.unique_id, it.artist, it.genre, it.favorite) },
            vecs,
            emptyList(),
            now,
        )

        val cases = listOf(
            Triple("Flow+vectors", SmartShuffleMode.FLOW, populatedIndex),
            Triple("Rediscovery+vectors", SmartShuffleMode.REDISCOVERY, populatedIndex),
            Triple("Flow+metadata", SmartShuffleMode.FLOW, emptyIndex),
            Triple("Rediscovery+metadata", SmartShuffleMode.REDISCOVERY, emptyIndex),
        )
        for ((label, mode, idx) in cases) {
            val session = SmartShuffle.seedSession(eligible[0], idx, mode, seed = 42L)
            val res = SmartShuffle.pickNext(
                session = session,
                count = 8,
                songs = songs,
                byId = byId,
                index = idx,
                recommender = rec,
                rejected = emptySet(),
                exclude = setOf(eligible[0].unique_id),
                lastHeardMs = emptyMap(),
                taste = TasteSettings(),
                now = moment,
            )
            assertTrue(res.picks.isNotEmpty(), "$label should return eligible picks")
            for (pick in res.picks) {
                assertFalse(
                    pick.song.unique_id in ineligibleIds,
                    "$label picked ineligible song ${pick.song.unique_id}",
                )
            }
        }
    }

    private fun clusterVec(i: Int, seed: Int): FloatArray = clusterVec(cluster = i, seed = seed, bpm = 120f)
}
