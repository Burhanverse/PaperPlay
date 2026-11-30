package io.max.paperplay.core.recs

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/** A song id paired with its cosine similarity to a query vector. */
data class ScoredSong(val uid: String, val similarity: Float)

/**
 * In-memory, L2-normalized 45-dimensional audio feature matrix built with [Recommender.normalizeWithStats]
 * so Smart Shuffle and similarity queries share one definition of "sounds like" without per-song allocations.
 */
class RecIndex private constructor(
    val version: Int,
    val songIds: Array<String>,
    val idToIndex: Map<String, Int>,
    val matrix: FloatArray,
    val rawVectors: Map<String, FloatArray>,
    private val stats: Recommender.NormStats?,
) {
    val size: Int get() = songIds.size
    val hasVectors: Boolean get() = size > 0

    operator fun contains(uid: String): Boolean = uid in idToIndex

    /** Returns a copy of the unit-normalized 45-dim vector for [uid], or null if missing. */
    fun vectorOf(uid: String): FloatArray? {
        val idx = idToIndex[uid] ?: return null
        val off = idx * DIMS
        return matrix.copyOfRange(off, off + DIMS)
    }

    /** Copies the unit-normalized 45-dim vector for [uid] into [out] (must have size >= [DIMS]). */
    fun copyVector(uid: String, out: FloatArray): Boolean {
        val idx = idToIndex[uid] ?: return false
        matrix.copyInto(out, 0, idx * DIMS, (idx + 1) * DIMS)
        return true
    }

    /** Raw 45-dim feature vector from [AudioFeatureStore] (e.g. for [RecMixes.step] tempo/key/loudness). */
    fun rawOf(uid: String): FloatArray? = rawVectors[uid]

    /** Cosine similarity between two indexed songs in [-1, 1], or 0f when either is missing. */
    fun cosine(uidA: String, uidB: String): Float {
        val ia = idToIndex[uidA] ?: return 0f
        val ib = idToIndex[uidB] ?: return 0f
        return dotAt(ia, ib)
    }

    /** Cosine similarity between [uid] and an already unit-normalized [unitQuery] vector. */
    fun cosineToQuery(uid: String, unitQuery: FloatArray): Float {
        val idx = idToIndex[uid] ?: return 0f
        if (unitQuery.size < DIMS) return 0f
        val off = idx * DIMS
        var dot = 0f
        for (d in 0 until DIMS) dot += matrix[off + d] * unitQuery[d]
        return dot
    }

    private fun dotAt(ia: Int, ib: Int): Float {
        val oa = ia * DIMS
        val ob = ib * DIMS
        var dot = 0f
        for (d in 0 until DIMS) dot += matrix[oa + d] * matrix[ob + d]
        return dot
    }

    /**
     * Returns the top [k] nearest songs to [query] (which is L2-normalized internally), skipping [exclude]
     * and any song for which [filter] returns false before computing dot products.
     */
    fun topK(
        query: FloatArray,
        k: Int,
        exclude: Set<String> = emptySet(),
        filter: ((String) -> Boolean)? = null,
    ): List<ScoredSong> {
        if (k <= 0 || size == 0 || query.size < DIMS) return emptyList()
        var qNormSq = 0.0
        for (d in 0 until DIMS) {
            val v = query[d].toDouble()
            qNormSq += v * v
        }
        if (qNormSq <= 1e-12) return emptyList()
        val qInv = (1.0 / sqrt(qNormSq)).toFloat()
        val unitQ = FloatArray(DIMS) { d -> query[d] * qInv }

        val cap = minOf(k, size)
        val topIdx = IntArray(cap)
        val topSim = FloatArray(cap)
        var filled = 0
        var minVal = Float.MAX_VALUE
        var minPos = 0

        for (i in 0 until size) {
            val uid = songIds[i]
            if (uid in exclude) continue
            if (filter != null && !filter(uid)) continue
            val off = i * DIMS
            var dot = 0f
            for (d in 0 until DIMS) dot += matrix[off + d] * unitQ[d]
            if (filled < cap) {
                topIdx[filled] = i
                topSim[filled] = dot
                if (dot < minVal) {
                    minVal = dot
                    minPos = filled
                }
                filled++
            } else if (dot > minVal) {
                topIdx[minPos] = i
                topSim[minPos] = dot
                minVal = topSim[0]
                minPos = 0
                for (j in 1 until cap) {
                    if (topSim[j] < minVal) {
                        minVal = topSim[j]
                        minPos = j
                    }
                }
            }
        }

        if (filled == 0) return emptyList()
        val out = ArrayList<ScoredSong>(filled)
        for (j in 0 until filled) out += ScoredSong(songIds[topIdx[j]], topSim[j])
        out.sortWith(compareByDescending<ScoredSong> { it.similarity }.thenBy { it.uid })
        return out
    }

    /**
     * Returns an updated [RecIndex] with [uid] added or updated using existing normalization stats,
     * avoiding a full rebuild on every newly analyzed track.
     */
    fun patched(uid: String, raw: FloatArray): RecIndex {
        if (raw.size < DIMS) return this
        val st = stats
        if (st == null || size == 0) {
            return build(rawVectors + (uid to raw.copyOf()), version)
        }
        val normVec = Recommender.normalizeOne(raw, st)
        val unit = toUnitFloatArray(normVec)
        val nextRaw = HashMap(rawVectors).apply { put(uid, raw.copyOf()) }
        val existingIdx = idToIndex[uid]
        if (existingIdx != null) {
            val nextMatrix = matrix.copyOf()
            unit.copyInto(nextMatrix, existingIdx * DIMS)
            return RecIndex(version, songIds, idToIndex, nextMatrix, nextRaw, st)
        }
        val nextIds = Array(size + 1) { if (it < size) songIds[it] else uid }
        val nextMap = HashMap(idToIndex).apply { put(uid, size) }
        val nextMatrix = matrix.copyOf((size + 1) * DIMS)
        unit.copyInto(nextMatrix, size * DIMS)
        return RecIndex(version, nextIds, nextMap, nextMatrix, nextRaw, st)
    }

    companion object {
        const val DIMS = Recommender.DIMS

        fun empty(version: Int = 0): RecIndex =
            RecIndex(version, emptyArray(), emptyMap(), FloatArray(0), emptyMap(), null)

        fun build(rawVectors: Map<String, FloatArray>, version: Int): RecIndex {
            val (stats, normalized) = Recommender.normalizeWithStats(rawVectors)
            if (stats == null || normalized.isEmpty()) return empty(version)
            val ids = normalized.keys.sorted().toTypedArray()
            val idMap = HashMap<String, Int>(ids.size * 2)
            val mat = FloatArray(ids.size * DIMS)
            val keptRaw = HashMap<String, FloatArray>(ids.size * 2)
            for (i in ids.indices) {
                val uid = ids[i]
                idMap[uid] = i
                rawVectors[uid]?.let { keptRaw[uid] = it }
                val unit = toUnitFloatArray(normalized.getValue(uid))
                unit.copyInto(mat, i * DIMS)
            }
            return RecIndex(version, ids, idMap, mat, keptRaw, stats)
        }

        private fun toUnitFloatArray(v: DoubleArray): FloatArray {
            var n2 = 0.0
            for (d in 0 until DIMS) n2 += v[d] * v[d]
            if (n2 <= 1e-12) return FloatArray(DIMS)
            val inv = 1.0 / sqrt(n2)
            return FloatArray(DIMS) { d -> (v[d] * inv).toFloat() }
        }
    }
}

/**
 * Owns the live [RecIndex], loading it off the main thread, patching it as [AudioFeatureStore]
 * measures new songs, and rebuilding when feature versions change or patches accumulate.
 */
class RecIndexHolder(
    private val store: AudioFeatureStore,
    private val scope: CoroutineScope,
    private val rebuildAfterPatches: Int = 50,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val lock = Mutex()
    private val _index = MutableStateFlow(RecIndex.empty(store.featureVersion))
    val index: StateFlow<RecIndex> = _index

    val current: RecIndex get() = _index.value

    @kotlin.concurrent.Volatile
    private var loaded = false
    private var patchCount = 0
    private var loadJob: Job? = null

    init {
        store.onMeasured = { uid, vec ->
            scope.launch(computeDispatcher) {
                onFeatureMeasured(uid, vec)
            }
        }
    }

    /** Triggers an off-main-thread load if not yet loaded or if [AudioFeatureStore.featureVersion] changed. */
    fun ensureLoaded() {
        val ver = store.featureVersion
        if (loaded && _index.value.version == ver) return
        if (loadJob?.isActive == true) return
        loadJob = scope.launch(computeDispatcher) {
            rebuildInternal()
        }
    }

    /** Forces a full off-main-thread rebuild from [AudioFeatureStore.allForCurrentVersion]. */
    fun rebuild() {
        loadJob?.cancel()
        loadJob = scope.launch(computeDispatcher) {
            rebuildInternal()
        }
    }

    /** Awaits an up-to-date [RecIndex] off the main thread. */
    suspend fun awaitReady(): RecIndex {
        val ver = store.featureVersion
        if (loaded && _index.value.version == ver) return _index.value
        val active = loadJob
        if (active != null && active.isActive) {
            active.join()
            if (loaded && _index.value.version == ver) return _index.value
        }
        return rebuildInternal()
    }

    private suspend fun rebuildInternal(): RecIndex = withContext(computeDispatcher) {
        lock.withLock {
            val ver = store.featureVersion
            val raw = store.allForCurrentVersion()
            val built = RecIndex.build(raw, ver)
            _index.value = built
            loaded = true
            patchCount = 0
            built
        }
    }

    private suspend fun onFeatureMeasured(uid: String, vec: FloatArray) {
        val shouldRebuild = lock.withLock {
            val ver = store.featureVersion
            if (!loaded || _index.value.version != ver) {
                true
            } else {
                _index.value = _index.value.patched(uid, vec)
                patchCount++
                patchCount >= rebuildAfterPatches
            }
        }
        if (shouldRebuild) {
            rebuildInternal()
        }
    }
}
