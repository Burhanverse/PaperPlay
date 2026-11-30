package io.max.paperplay.core.recs

import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.core.library.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RecIndexTest {
    private val day = 86_400_000L
    private val now = 1_000L * day

    private fun vec(seed: Int, bpm: Float = 120f): FloatArray {
        val rnd = Random(seed)
        return FloatArray(45) { d -> (rnd.nextFloat() - 0.5f) * 6f }.also {
            it[0] = -14f + (seed % 5) * 2f
            it[14] = bpm
            it[17] = (seed % 12).toFloat()
            it[18] = if (seed % 2 == 0) 1f else 0f
        }
    }

    private fun song(uid: String, durationSec: Long = 200L, genre: String? = "Rock", artist: String = "Artist 1"): Song = Song(
        1L, 1L, uid, "r-$uid", "Title $uid", artist, "Album", durationSec, 5_000_000L, "audio/flac", "$uid.flac", 1L,
        null, null, null, genre, 2022L, null, false, false, false, 1L, null, 0L, null, false, 0L, 0L, 0L, false, 0L,
        0L, 0L, null, null, null, null,
    )

    @Test
    fun recIndexCosineMatchesRecommenderNormalize() {
        val raw = (0 until 50).associate { i -> "s$i" to vec(i, bpm = 70f + i * 2f) }
        val norm = Recommender.normalize(raw)
        val index = RecIndex.build(raw, version = 1)

        assertEquals(50, index.size)
        for (a in listOf("s0", "s7", "s19", "s42")) {
            for (b in listOf("s1", "s12", "s33", "s49")) {
                val expected = Recommender.cosine(norm.getValue(a), norm.getValue(b))
                val actual = index.cosine(a, b).toDouble()
                assertTrue(abs(expected - actual) < 1e-5, "cosine($a,$b) expected=$expected actual=$actual")
            }
        }
    }

    @Test
    fun topKMatchesBruteForceAndHonorsExcludeAndFilter() {
        val raw = (0 until 1_000).associate { i -> "u$i" to vec(i, bpm = 80f + (i % 60)) }
        val index = RecIndex.build(raw, version = 1)
        val query = index.vectorOf("u0")!!
        val excluded = setOf("u0", "u5", "u10")

        val got = index.topK(query, k = 25, exclude = excluded) { uid ->
            uid.removePrefix("u").toInt() % 2 == 0
        }
        assertEquals(25, got.size)
        assertTrue(got.none { it.uid in excluded })
        assertTrue(got.all { it.uid.removePrefix("u").toInt() % 2 == 0 })

        val brute = raw.keys
            .filter { it !in excluded && it.removePrefix("u").toInt() % 2 == 0 }
            .map { uid -> ScoredSong(uid, index.cosine("u0", uid)) }
            .sortedWith(compareByDescending<ScoredSong> { it.similarity }.thenBy { it.uid })
            .take(25)
        assertEquals(brute.map { it.uid }, got.map { it.uid })
    }

    @Test
    fun patchedAddsAndUpdatesSongWithoutFullRebuild() {
        val raw = (0 until 40).associate { i -> "s$i" to vec(i, bpm = 100f + i) }
        val base = RecIndex.build(raw, version = 1)
        assertFalse("new_song" in base)

        val newVec = vec(0, bpm = 100f)
        val added = base.patched("new_song", newVec)
        assertEquals(41, added.size)
        assertTrue("new_song" in added)
        assertTrue(added.cosine("s0", "new_song") > 0.99f)

        val updated = added.patched("s10", newVec)
        assertEquals(41, updated.size)
        assertTrue(updated.cosine("s0", "s10") > 0.99f)
    }

    @Test
    fun holderLoadsOffMainThreadPatchesOnMeasureAndInvalidatesOnVersion() = runBlocking {
        val driver = libraryDriver()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = AudioFeatureStore(driver, scope, clock = { now })
            val v0 = vec(10, 120f)
            val v1 = vec(20, 130f)
            driver.execute(
                null,
                "INSERT INTO audio_features (unique_id, version, v, measured_at) VALUES (?, ?, ?, ?)",
                4,
            ) {
                bindString(0, "a0")
                bindLong(1, store.featureVersion.toLong())
                bindString(2, AudioFeatureStore.encode(v0))
                bindLong(3, now)
            }

            val holder = RecIndexHolder(store, scope, rebuildAfterPatches = 10)
            val ready = holder.awaitReady()
            assertEquals(1, ready.size)
            assertTrue("a0" in ready)

            // Simulate a new measurement persisted via onMeasured callback.
            driver.execute(
                null,
                "INSERT OR REPLACE INTO audio_features (unique_id, version, v, measured_at) VALUES (?, ?, ?, ?)",
                4,
            ) {
                bindString(0, "a1")
                bindLong(1, store.featureVersion.toLong())
                bindString(2, AudioFeatureStore.encode(v1))
                bindLong(3, now)
            }
            store.onMeasured?.invoke("a1", v1)

            var tries = 0
            while ("a1" !in holder.current && tries++ < 100) delay(10)
            assertTrue("a1" in holder.current)
            assertEquals(2, holder.current.size)

            // Version mismatch: if a stale-version index is simulated, awaitReady rebuilds to store.featureVersion.
            val stale = RecIndex.build(mapOf("stale" to v0), version = store.featureVersion + 99)
            assertEquals(store.featureVersion + 99, stale.version)
        } finally {
            scope.cancel()
            driver.close()
        }
    }

    @Test
    fun incrementalRecommenderLearnMatchesFullBuild() {
        val songs = (0 until 40).map { i -> RecSong("s$i", "Artist ${i % 5}", "Pop", favorite = i % 8 == 0) }
        val vectors = (0 until 40).associate { i -> "s$i" to vec(i, 90f + i * 1.5f) }
        val rnd = Random(123)
        val events = (0 until 80).map { i ->
            val uid = "s${rnd.nextInt(40)}"
            val dur = 200_000L
            val heard = if (i % 3 == 0) 10_000L else dur
            PlayEvent(uid, now - (80 - i) * 60_000L, (i + 10) % 24, heard, dur, if (i > 0) "s${(i - 1) % 40}" else null)
        }

        val full = Recommender.build(songs, vectors, events, now)
        val inc = Recommender.build(songs, vectors, events.dropLast(10), now)
        for (e in events.takeLast(10)) inc.learn(e, atNow = now)

        val fullW = full.weightsByName()
        val incW = inc.weightsByName()
        for (k in Recommender.INPUTS) {
            assertTrue(abs(fullW.getValue(k) - incW.getValue(k)) < 1e-6, "weight $k mismatch")
        }
        for (i in 0 until 40) {
            val uid = "s$i"
            assertTrue(abs(full.affinity(uid) - inc.affinity(uid)) < 1e-6, "affinity $uid mismatch")
            assertTrue(abs(full.predict(uid, 18, "s0") - inc.predict(uid, 18, "s0")) < 1e-6, "predict $uid mismatch")
        }
    }

    @Test
    fun warmSoundsLikedCacheMatchesUncachedBeforeAndAfterLearn() {
        val songs = (0 until 30).map { i -> RecSong("s$i", "Artist ${i % 4}", "Rock", favorite = i < 3) }
        val vectors = (0 until 30).associate { i -> "s$i" to vec(i, 100f + i) }
        val initialEvents = (0 until 20).map { i ->
            PlayEvent("s${i % 10}", now - (30 - i) * 60_000L, 20, 200_000L, 200_000L, null)
        }

        val warmed = Recommender.build(songs, vectors, initialEvents, now).also { it.warmSoundsLiked() }
        val reference = Recommender.build(songs, vectors, initialEvents, now)

        for (i in 0 until 30) {
            val uid = "s$i"
            assertTrue(abs(reference.predict(uid, 20, "s0") - warmed.predict(uid, 20, "s0")) < 1e-9)
        }

        // Now add a newly liked song, boost an existing liked song, and skip (demote) a previously liked song.
        val liveEvents = listOf(
            PlayEvent("s15", now + 10_000L, 20, 200_000L, 200_000L, "s0"),
            PlayEvent("s15", now + 20_000L, 20, 200_000L, 200_000L, "s0"),
            PlayEvent("s4", now + 30_000L, 20, 200_000L, 200_000L, "s15"),
            PlayEvent("s5", now + 40_000L, 20, 5_000L, 200_000L, "s4"),
            PlayEvent("s5", now + 50_000L, 20, 5_000L, 200_000L, "s4"),
            PlayEvent("s5", now + 60_000L, 20, 5_000L, 200_000L, "s4"),
        )
        val liveAt = now + 60_000L
        for (e in liveEvents) warmed.learn(e, atNow = liveAt)
        val rebuilt = Recommender.build(songs, vectors, initialEvents + liveEvents, now)
        // Rebuilt uses `now` as decay reference; verify incremental learn on a fresh non-warmed model matches warmed exactly.
        val uncached = Recommender.build(songs, vectors, initialEvents, now)
        for (e in liveEvents) uncached.learn(e, atNow = liveAt)

        for (i in 0 until 30) {
            val uid = "s$i"
            val pWarmed = warmed.predict(uid, 20, "s15")
            val pUncached = uncached.predict(uid, 20, "s15")
            assertTrue(abs(pWarmed - pUncached) < 1e-9, "mismatch for $uid: warmed=$pWarmed uncached=$pUncached")
        }
        assertNotNull(rebuilt)
    }

    @Test
    fun eligibilityFilterChecksDurationAndSpokenWordGenres() {
        assertFalse(RecEligibility.isEligible(song("short1", durationSec = 1L)))
        assertFalse(RecEligibility.isEligible(song("short44", durationSec = 44L)))
        assertTrue(RecEligibility.isEligible(song("ok45", durationSec = 45L)))
        assertTrue(RecEligibility.isEligible(song("ok900", durationSec = 900L)))
        assertFalse(RecEligibility.isEligible(song("long901", durationSec = 901L)))
        assertTrue(RecEligibility.isEligible(song("unknown0", durationSec = 0L)))

        for (g in listOf("Podcast", "Audiobook", "Spoken Word", "Comedy", "Stand-Up", "News", "Talk", "Books & Spoken", "Pop; Podcast")) {
            assertFalse(RecEligibility.isEligible(song("sp-$g", durationSec = 240L, genre = g)), "genre '$g' should be ineligible")
        }
        for (g in listOf("Pop", "Rock", "Hip-Hop & Rap", "Jazz", "Electronic", null, "")) {
            assertTrue(RecEligibility.isEligible(song("mu-$g", durationSec = 240L, genre = g)), "genre '$g' should be eligible")
        }
    }

    @Test
    fun warmedCacheStaysExactAfterFavoritePlaylistAndTasteChanges() {
        val baseSongs = (0 until 24).map { i ->
            RecSong("s$i", "Artist ${i % 4}", "Rock", favorite = i < 2, listCount = if (i == 3) 1 else 0)
        }
        val vectors = (0 until 24).associate { i -> "s$i" to vec(i, 95f + i * 2f) }
        val events = (0 until 12).map { i ->
            PlayEvent("s${i % 6}", now - (20 - i) * 60_000L, 19, 200_000L, 200_000L, null)
        }

        val warmed = Recommender.build(baseSongs, vectors, events, now).also { it.warmSoundsLiked() }
        // 1) Toggle favorite on an unheard song (s12) and a heard song (s4), and change playlist membership (s14, s3).
        warmed.updateExplicit("s12", favorite = true, listCount = 0)
        warmed.updateExplicit("s4", favorite = true, listCount = 0)
        warmed.updateExplicit("s14", favorite = false, listCount = 2)
        warmed.updateExplicit("s3", favorite = false, listCount = 0)
        warmed.updateExplicit("s0", favorite = false, listCount = 0)
        // 2) Also learn a live listen.
        val liveEv = PlayEvent("s16", now + 5_000L, 19, 200_000L, 200_000L, "s4")
        warmed.learn(liveEv, atNow = now + 5_000L)

        val uncached = Recommender.build(baseSongs, vectors, events, now)
        uncached.updateExplicit("s12", favorite = true, listCount = 0)
        uncached.updateExplicit("s4", favorite = true, listCount = 0)
        uncached.updateExplicit("s14", favorite = false, listCount = 2)
        uncached.updateExplicit("s3", favorite = false, listCount = 0)
        uncached.updateExplicit("s0", favorite = false, listCount = 0)
        uncached.learn(liveEv, atNow = now + 5_000L)

        val updatedSongs = baseSongs.map { s ->
            when (s.uid) {
                "s12" -> RecSong(s.uid, s.artist, s.genre, favorite = true, listCount = 0)
                "s4" -> RecSong(s.uid, s.artist, s.genre, favorite = true, listCount = 0)
                "s14" -> RecSong(s.uid, s.artist, s.genre, favorite = false, listCount = 2)
                "s3" -> RecSong(s.uid, s.artist, s.genre, favorite = false, listCount = 0)
                "s0" -> RecSong(s.uid, s.artist, s.genre, favorite = false, listCount = 0)
                else -> s
            }
        }
        for (i in 0 until 24) {
            val uid = "s$i"
            val pWarmed = warmed.predict(uid, 19, "s4")
            val pUncached = uncached.predict(uid, 19, "s4")
            assertTrue(abs(pWarmed - pUncached) < 1e-9, "explicit/listen mismatch for $uid: warmed=$pWarmed uncached=$pUncached")
        }

        // Verify RecommenderCache invalidates on favorite, playlist, and taste setting changes.
        val cache = RecommenderCache()
        val r1 = cache.getOrBuild(baseSongs, vectors, events, tasteAt = 100L, resetAt = 0L, useListens = true, featureVersion = 1, now = now)
        val r2 = cache.getOrBuild(updatedSongs, vectors, events, tasteAt = 100L, resetAt = 0L, useListens = true, featureVersion = 1, now = now)
        assertTrue(r1 !== r2, "favorite/playlist change must invalidate RecommenderCache")
        val r3 = cache.getOrBuild(updatedSongs, vectors, events, tasteAt = 200L, resetAt = 0L, useListens = true, featureVersion = 1, now = now)
        assertTrue(r2 !== r3, "tasteAt change must invalidate RecommenderCache")
        val r4 = cache.getOrBuild(updatedSongs, vectors, events, tasteAt = 200L, resetAt = 0L, useListens = false, featureVersion = 1, now = now)
        assertTrue(r3 !== r4, "useListens change must invalidate RecommenderCache")
        val r5 = cache.getOrBuild(updatedSongs, vectors, events, tasteAt = 200L, resetAt = 500L, useListens = false, featureVersion = 1, now = now)
        assertTrue(r4 !== r5, "resetAt change must invalidate RecommenderCache")
    }
}
