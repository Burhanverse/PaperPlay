package io.max.paperplay.core.app

import io.max.paperplay.core.library.EnrichState
import io.max.paperplay.core.library.Song
import io.max.paperplay.core.library.laterStamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * PC only: names songs that no lookup matched by how they sound. Each one is downloaded, fingerprinted with Chromaprint's
 * `fpcalc` and looked up on AcoustID; a sure hit gives the song its real title, artist and album, and the normal lookup then
 * runs again to fill year, genre and cover. Needs an AcoustID key (`ACOUSTID_KEY` or `acoustid.key` in the data folder) and
 * `fpcalc` (in the data folder or on PATH); without either it does nothing. Each song is tried once.
 */
class SoundMatcher(private val services: AppServices, private val dataDir: String) {
    private val lock = Mutex()
    private val http = io.max.paperplay.core.integrations.defaultHttpFetcher() // the bundled runtime has no java.net.http
    private val json = Json { ignoreUnknownKeys = true }
    private fun log(line: String) = services.activityLog("Sound match", line)

    /** Runs a pass whenever song lookups go idle. */
    fun start() {
        services.scope.launch {
            services.ready.first { it } // the bots must be connected to download
            services.enricher.running.collect { busy -> if (!busy) runCatching { pass() }.onFailure { log("Stopped: ${it.message}") } }
        }
    }

    private fun key(): String? = System.getenv("ACOUSTID_KEY")?.trim()?.ifEmpty { null }
        ?: File(dataDir, "acoustid.key").takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null }

    private fun fpcalc(): String? = File(dataDir, "fpcalc.exe").takeIf { it.isFile }?.path
        ?: System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .flatMap { listOf(File(it, "fpcalc.exe"), File(it, "fpcalc")) }.firstOrNull { it.isFile }?.path

    private suspend fun pass() = lock.withLock {
        val key = key() ?: return
        val tool = fpcalc() ?: return
        val tried = services.library.pref(PREF_TRIED).orEmpty().split(',').filter { it.isNotEmpty() }.toMutableSet()
        val todo = services.library.allSongs().first().filter {
            !it.user_edited && it.unique_id !in tried &&
                (it.enrich_state == EnrichState.NO_MATCH || (it.enrich_state != EnrichState.PENDING && it.artist == "Unknown artist"))
        }
        if (todo.isEmpty()) return
        log("Matching ${todo.size} songs by sound")
        var named = 0
        for (s in todo) {
            val hit = try {
                // A list so "no bot could fetch it" (null, tried again next pass) differs from "not recognised" (empty).
                (services.withSongFile(s) { path -> listOfNotNull(fingerprint(tool, path)?.let { (dur, fp) -> lookup(key, dur, fp) }) }
                    ?: continue).firstOrNull()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                log("\"${s.title}\": ${e.message}")
                if (e.message.orEmpty().contains("API key")) return // a wrong key fails every song: stop until it is fixed
                continue // network or Telegram failure: tried again next pass
            }
            tried += s.unique_id
            services.library.setPref(PREF_TRIED, tried.joinToString(","))
            if (hit == null) { log("\"${s.title}\": not recognised"); continue }
            val now = services.library.songByUniqueId(s.unique_id)?.takeIf { !it.user_edited } ?: continue
            services.library.replaceSong(now.copy(
                title = hit.title, artist = hit.artist, album = hit.album ?: now.album,
                metadata_source = "AcoustID", enrich_state = EnrichState.PENDING, tags_at = laterStamp(System.currentTimeMillis(), now.tags_at),
            ))
            named++
            log("\"${s.title}\" is ${hit.artist} - ${hit.title}")
        }
        if (named > 0) services.enricher.kick()
    }

    /** Length in seconds and fingerprint of the first two minutes, or null when fpcalc could not read the file. */
    private suspend fun fingerprint(tool: String, path: String): Pair<Int, String>? = withContext(Dispatchers.IO) {
        val p = ProcessBuilder(tool, "-json", path).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(2, TimeUnit.MINUTES) || p.exitValue() != 0) return@withContext null
        val o = json.parseToJsonElement(out) as? JsonObject ?: return@withContext null
        val dur = (o["duration"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: return@withContext null
        val fp = (o["fingerprint"] as? JsonPrimitive)?.contentOrNull ?: return@withContext null
        dur to fp
    }

    internal class Hit(val title: String, val artist: String, val album: String?)

    /** AcoustID's best recording when it is sure (score 0.85 or more), else null. */
    private suspend fun lookup(key: String, dur: Int, fp: String): Hit? = withContext(Dispatchers.IO) {
        fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)
        val body = "client=${enc(key)}&meta=recordings+releasegroups&duration=$dur&fingerprint=${enc(fp)}"
        kotlinx.coroutines.delay(400) // AcoustID allows three requests a second
        val res = http.send(io.max.paperplay.core.integrations.HttpRequest(
            "https://api.acoustid.org/v2/lookup", "POST",
            mapOf("Content-Type" to "application/x-www-form-urlencoded"), body.encodeToByteArray(),
        ))
        val o = json.parseToJsonElement(res.text) as? JsonObject ?: error("AcoustID sent no answer")
        if (o.s("status") != "ok") error("AcoustID: ${(o["error"] as? JsonObject)?.s("message") ?: res.status}")
        bestHit(o)
    }

    internal companion object {
        const val PREF_TRIED = "sound_matched"

        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.arr(k: String) = (this[k] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

        /** Picks the sure recording with a title and artist from an AcoustID answer; prefers an album over a single. */
        fun bestHit(o: JsonObject): Hit? {
            for (r in o.arr("results").sortedByDescending { (it["score"] as? JsonPrimitive)?.doubleOrNull ?: 0.0 }) {
                if (((r["score"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) < 0.85) break
                // The recording most releases carry is the original, not a remix or a cover of it.
                val rec = r.arr("recordings").filter { it.s("title") != null && it.arr("artists").isNotEmpty() }
                    .maxByOrNull { it.arr("releasegroups").size } ?: continue
                val artist = rec.arr("artists").joinToString("") { (it.s("name") ?: "") + (it.s("joinphrase") ?: "") }.trim()
                val groups = rec.arr("releasegroups").filter { (it["secondarytypes"] as? JsonArray).isNullOrEmpty() }
                val album = (groups.firstOrNull { it.s("type") == "Album" } ?: groups.firstOrNull())?.s("title")
                return Hit(rec.s("title")!!, artist, album)
            }
            return null
        }
    }
}
