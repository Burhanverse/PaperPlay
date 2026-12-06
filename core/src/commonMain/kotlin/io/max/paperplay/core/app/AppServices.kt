package io.max.paperplay.core.app

import io.max.paperplay.core.sync.asSyncLibrary
import io.max.paperplay.core.library.allSongsNow
import kotlinx.coroutines.sync.withLock
import io.max.paperplay.core.db.LibraryDatabase
import io.max.paperplay.core.integrations.defaultHttpFetcher
import io.max.paperplay.core.library.LibraryRepo
import io.max.paperplay.core.library.newUuid
import io.max.paperplay.core.telegram.TdClient
import io.max.paperplay.core.telegram.TdConfig
import io.max.paperplay.core.telegram.TdError
import io.max.paperplay.core.telegram.TdRuntime
import io.max.paperplay.core.dupes.asCaller
import io.max.paperplay.core.telegram.request
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlin.time.Clock

/**
 * The one set of app services per process: database, Telegram bot session, scanner and player.
 * No UI code. Create it once, call [connect] when credentials exist, and read the StateFlows.
 */
class AppServices(
    val platform: Platform,
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    /** The chosen place for songs (Keys.SONG_DIR); empty for the app folder. */
    val chosenSongDir: String = platform.settings.get(Keys.SONG_DIR).orEmpty()

    /**
     * Where every Telegram store downloads songs this start (each `*_files` folder sits in it). A chosen SD card or folder that is not
     * there gets 10 s to appear (a card mounts a little after a restart); still missing, songs go to the app folder this start only:
     * the choice is kept and nothing on the card is touched. [songDirMissing] says so.
     */
    val songDir: String = chosenSongDir.takeIf { it.isNotEmpty() && waitForSongDir(it) } ?: platform.dataDir

    /** The chosen place that was not found at this start, or null. */
    val songDirMissing: String? = chosenSongDir.takeIf { it.isNotEmpty() && songDir != it }

    val driver = platform.openDriver("${platform.dataDir}/library.sqlite")
    val db = LibraryDatabase(driver)
    val library = LibraryRepository(LibraryRepo(db, clock), clock, scope)
    val eqRepo = io.max.paperplay.core.eq.EqRepository(db, clock)
    private val autoEqCatalogLazy = lazy {
        io.max.paperplay.core.eq.openAutoEqCatalog(platform.dataDir)
    }
    val autoEqCatalog: io.max.paperplay.core.eq.AutoEqCatalog
        get() = autoEqCatalogLazy.value
    val scanner = Scanner(library, scope)

    /** Looks for newer releases on GitHub; the person's update choices are kept as settings of this device. */
    val updates = io.max.paperplay.core.update.UpdateService(
        defaultHttpFetcher(), platform.updateInstaller,
        io.max.paperplay.core.update.UpdatePrefs({ platform.settings.get(it) }, { k, v -> platform.settings.put(k, v) }),
        platform.updatePlatform,
        io.max.paperplay.core.update.Version.parse(platform.appVersion) ?: io.max.paperplay.core.update.Version(0, 0, 0, io.max.paperplay.core.update.Stage.Dev),
        clock,
    )

    /** Stores a cover another device sent (over the local network or Telegram sync). */
    private fun saveSyncedCover(uid: String, at: Long, bytes: ByteArray, sourceUrl: String?) {
            library.songByUniqueId(uid)?.let { song ->
                // A hand-chosen cover keeps the time it was chosen (so the devices stop offering it to each other); an automatic one only
                // fills a song that has none and is never marked as chosen by hand.
                if (at != 0L && at > song.cover_at) {
                    enricher.setCoverBytes(listOf(song), bytes)
                    driver.execute(null, "UPDATE songs SET cover_at = ? WHERE unique_id = ?", 2) { bindLong(0, at); bindString(1, uid) }
                    library.invalidate()
                } else if (song.cover_path == null || (at == 0L && song.cover_at == 0L && sourceUrl != null && song.cover_url == sourceUrl)) {
                    // An automatic cover fills a song that has none, or replaces ours when both devices now point at the same source.
                    val path = covers.writeCoverFile(uid, bytes) ?: return@let
                    library.replaceSong(song.copy(cover_path = path))
                    library.invalidate()
                }
            }
    }

    private fun handCoverStamp(): String = driver.executeQuery(null, "SELECT COUNT(*), COALESCE(SUM(cover_at), 0) FROM songs WHERE cover_at > 0", { c ->
        app.cash.sqldelight.db.QueryResult.Value(if (c.next().value) "${c.getLong(0)}|${c.getLong(1)}" else "0|0")
    }, 0).value

    /** The covers the person chose by hand that this device still has as files. */
    private fun handCovers(): List<io.max.paperplay.core.sync.CoverRow> {
        val rows = driver.executeQuery(null, "SELECT unique_id, cover_at, cover_path, cover_url FROM songs WHERE cover_at > 0 AND COALESCE(cover_path, '') <> ''", { c ->
            val out = ArrayList<List<Any?>>()
            while (c.next().value) out += listOf(c.getString(0), c.getLong(1), c.getString(2), c.getString(3))
            app.cash.sqldelight.db.QueryResult.Value(out)
        }, 0).value
        return rows.mapNotNull { r ->
            val path = r[2] as? String ?: return@mapNotNull null
            val n = fileLength(path).takeIf { it in 1..io.max.paperplay.core.sync.CoversSection.MAX_BYTES }?.toInt() ?: return@mapNotNull null
            runCatching { io.max.paperplay.core.sync.CoverRow(r[0] as String, r[1] as Long, (r[3] as? String).orEmpty(), readRange(path, 0, n)) }.getOrNull()
        }
    }

    /** Local network sync and connect. Null (off) until [enableLanSync] is called; it does not listen until `start()`. */
    var lanSync: io.max.paperplay.core.sync.LanSync? = null
        private set

    /** Whether this device is a PC, known once local network sync was built; null before. */
    @Volatile private var lanIsDesktop: Boolean? = null

    fun enableLanSync(isDesktop: Boolean): io.max.paperplay.core.sync.LanSync = lanSync ?: io.max.paperplay.core.sync.createLanSync(
        io.max.paperplay.core.sync.LanEnv(
            library, platform.secrets, scope, isDesktop, platform.deviceName, { platform.secrets.get(Keys.BOT_TOKEN) },
            coverBytes = { uid ->
                val song = library.songByUniqueId(uid)
                val path = song?.cover_path
                if (song == null || path == null) null
                else fileLength(path).takeIf { it > 0 }?.let { n -> io.max.paperplay.core.sync.CoverData(song.cover_at, readRange(path, 0, n.toInt()), song.cover_url) }
            },
            saveCover = ::saveSyncedCover,
            // Library rows and the chat index go between the devices too, so both hold the same database.
            data = io.max.paperplay.core.sync.LibraryDataSync(
                driver, library, { indexStore },
                pauseState = { realIndex.pauseState() },
                takePause = { p, at -> realIndex.takePause(p, at) },
                onIndexChanged = { realIndex.syncedIn() },
                startIndexing = ::startIndexing,
                mainChat = { io.max.paperplay.core.filing.parseMainChat(library.pref(io.max.paperplay.core.filing.MAIN_CHAT_KEY)) },
            ),
            appVersion = platform.appVersion,
        ),
    ).also { lanSync = it; lanIsDesktop = isDesktop; bindLan(it); bindIndexToLan(it, isDesktop) }

    /** Starts a read another linked device asked for; false when this device cannot read. */
    private fun startIndexing(o: kotlinx.serialization.json.JsonObject): Boolean {
        if (!account.loggedIn.value) return false
        fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content
        when (str("action")) {
            "refresh" -> scope.launch { runCatching { realIndex.setPaused(false); realIndex.refresh() } }
            "index" -> {
                val id = str("chat")?.toLongOrNull() ?: return false
                val chat = io.max.paperplay.core.account.ChatInfo(id, str("title").orEmpty(), str("channel") == "true")
                scope.launch { runCatching { realIndex.indexChat(chat, false) } }
            }
            else -> return false
        }
        return true
    }

    /**
     * The chat index across linked devices: the PC does the reading while a phone is linked to it (the phone asks it and receives the
     * posts), pause and resume on either device hold on both, and new posts reach the other device within seconds.
     */
    private fun bindIndexToLan(lan: io.max.paperplay.core.sync.LanSync, isDesktop: Boolean) {
        fun leader(): String? = if (isDesktop) null else lan.connected.value.firstOrNull { it.desktop && it.paired && it.syncs }?.id
        realIndex.delegate = { action, chat ->
            val to = leader()
            // Only when the PC says it has started: a dead link, a PC without the account or an older build must not make the button do
            // nothing. This device then reads the chat itself.
            val ok = to != null && (lan.request(to, kotlinx.serialization.json.buildJsonObject {
                put("k", "startindex"); put("action", action)
                if (chat != null) { put("chat", chat.id); put("title", chat.title); put("channel", chat.isChannel) }
            }, 6_000)?.get("ok") as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
            if (to != null) activityLog("Index", if (ok) "The linked PC reads the chats" else "The linked PC did not answer; reading the chats here")
            ok
        }
        scope.launch {
            val told = HashSet<String>()
            lan.connected.collect { l ->
                for (d in l) if (d.syncBlocked && told.add("${d.id} ${d.appVersion}")) {
                    activityLog("Sync", "Not syncing with ${d.name}: it runs ${d.appVersion ?: "an older version"}, this device ${platform.appVersion}")
                }
            }
        }
        realIndex.onPausedChanged = { paused ->
            val at = realIndex.pauseState().second
            scope.launch { lan.sendMessage(null, kotlinx.serialization.json.buildJsonObject { put("t", "indexctl"); put("paused", paused); put("at", at) }) }
        }
        // New posts are announced at most every 5 s; the other device then pulls them.
        val nudge = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        realIndex.onPostsSaved = { nudge.tryEmit(Unit) }
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        scope.launch {
            for (u in heard) {
                delay(30.seconds)
                lan.sendMessage(null, kotlinx.serialization.json.buildJsonObject { put("t", "listennudge") })
            }
        }
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        scope.launch {
            nudge.sample(5_000).collect { lan.sendMessage(null, kotlinx.serialization.json.buildJsonObject { put("t", "indexnudge") }) }
        }
        scope.launch {
            lan.messages.collect { m ->
                if (m.type != "indexctl") return@collect
                val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(m.body) as kotlinx.serialization.json.JsonObject }.getOrNull() ?: return@collect
                fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content
                when {
                    str("paused") != null -> realIndex.takePause(str("paused") == "true", str("at")?.toLongOrNull() ?: clockMs())
                    str("action") != null -> startIndexing(o) // asked by an older build
                }
            }
        }
    }

    /** The device this one controls from its player: null is none (this device plays), else a paired device's id. */
    private val _activeOutput = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val activeOutput: kotlinx.coroutines.flow.StateFlow<String?> = _activeOutput

    /** This device's sound output, (name, kind), filled in by the screen layer: headphones, speakers or phone. */
    @kotlin.concurrent.Volatile
    var outputInfo: () -> Pair<String, String>? = { null }

    /** Plays [uniqueId] here from [positionMs]; false when this device's library does not have the song. */
    private fun playHere(uniqueId: String, positionMs: Long): Boolean {
        val song = library.songByUniqueId(uniqueId) ?: return false
        playback.setQueue(listOf(song), 0)
        scope.launch {
            // The engine takes a moment to load the song; the seek lands once it can.
            repeat(40) {
                if (playback.nowPlayingStatic.value.song?.unique_id == uniqueId && playback.nowPlayingStatic.value.durationMs > 0) {
                    playback.seek(positionMs); return@launch
                }
                kotlinx.coroutines.delay(100)
            }
            playback.seek(positionMs)
        }
        return true
    }

    /**
     * Sends the song playing here to [deviceId] and makes this screen control that device, or back to this device when null.
     * Both devices keep playing on their own. Nothing changes until the other side has answered.
     * False (nothing changed) when the other device did not answer in time or cannot play that song.
     */
    suspend fun switchOutput(deviceId: String?, move: Boolean = false): Boolean {
        val lan = lanSync ?: return false
        val from = _activeOutput.value
        if (deviceId == from && !move) return true
        if (deviceId != null) {
            val np = if (playbackStarted) playback.nowPlaying.value else null
            val uid = np?.song?.unique_id
            if (uid == null) {
                // Nothing plays here: just control that device.
                _activeOutput.value = deviceId
                return true
            }
            if (!sendQueue(lan, deviceId, np.queue, np.index, np.positionMs)) return false
            val answered = kotlinx.coroutines.withTimeoutOrNull(6_000) {
                while (true) {
                    val n = lan.remoteNow.value[deviceId]
                    if (n != null && n.uniqueId == uid && n.fresh(System.currentTimeMillis())) return@withTimeoutOrNull true
                    kotlinx.coroutines.delay(100)
                }
                @Suppress("UNREACHABLE_CODE") false
            } == true
            if (!answered) { lan.sendControl(deviceId, "pause"); return false }
            // "Play on": this device keeps playing, each device plays its own song, and this screen controls the chosen one.
            // "Move": the song and queue go over and this device stops.
            if (move) playback.pause()
            _activeOutput.value = deviceId
            return true
        }
        if (move && from != null) {
            // Move back here: the song the other device plays (and the queue, when it sent one) continues here, and it stops.
            val now = lan.remoteNow.value[from]
            val uid = now?.uniqueId
            if (uid != null && !playHere(uid, now.positionAt(System.currentTimeMillis()))) return false
            lan.sendControl(from, "pause")
        }
        // Back to this device's own player; without "move" the other device keeps playing what it plays.
        _activeOutput.value = null
        return true
    }

    /** Sends [queue] to [deviceId] to play from [index] at [positionMs]; capped so the message stays small. */
    suspend fun sendQueue(lan: io.max.paperplay.core.sync.LanSync, deviceId: String, queue: List<io.max.paperplay.core.library.Song>, index: Int, positionMs: Long): Boolean {
        if (queue.isEmpty()) return false
        val from = (index - 20).coerceAtLeast(0)
        val part = queue.drop(from).take(400)
        return lan.sendControl(deviceId, "queue:${index - from}:$positionMs", part.map { it.unique_id })
    }

    /** Plays [uids] from [index] here, as a queue sent by another device. Songs this library lacks are left out. */
    private fun playHereQueue(uids: List<String>, index: Int, positionMs: Long) {
        val songs = uids.mapNotNull { library.songByUniqueId(it) }
        if (songs.isEmpty()) return
        val want = uids.getOrNull(index)
        val start = songs.indexOfFirst { it.unique_id == want }.coerceAtLeast(0)
        playback.setQueue(songs, start)
        scope.launch {
            repeat(40) {
                val np = playback.nowPlayingStatic.value
                if (np.song?.unique_id == songs[start].unique_id && np.durationMs > 0) { if (positionMs > 0) playback.seek(positionMs); return@launch }
                kotlinx.coroutines.delay(100)
            }
            if (positionMs > 0) playback.seek(positionMs)
        }
    }

    /** Lets a paired device drive playback here, and tells linked devices what is playing and where the sound goes. */
    private fun bindLan(lan: io.max.paperplay.core.sync.LanSync) {
        scope.launch {
            lan.messages.collect { m ->
                if (m.type != "control") return@collect
                // The device that drives this one is not also driven from here: this screen had followed it while paused, kept showing and
                // controlling it after it sent its song over, and each device then showed the other as the one playing.
                if (_activeOutput.value == m.deviceId) _activeOutput.value = null
                val obj = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(m.body) as kotlinx.serialization.json.JsonObject }.getOrNull()
                val action = runCatching { obj?.get("action")?.let { (it as kotlinx.serialization.json.JsonPrimitive).content } }.getOrNull()
                if (action != null && action.startsWith("queue:")) {
                    val parts = action.removePrefix("queue:").split(':')
                    val uids = (obj?.get("uids") as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
                    val idx = parts.getOrNull(0)?.toIntOrNull()
                    val pos = parts.getOrNull(1)?.toLongOrNull()
                    if (idx != null && pos != null) playHereQueue(uids, idx, pos.coerceAtLeast(0))
                    return@collect
                }
                when (val a = io.max.paperplay.core.sync.RemoteAction.parse(action)) {
                    io.max.paperplay.core.sync.RemoteAction.Play -> playback.play()
                    io.max.paperplay.core.sync.RemoteAction.Pause -> playback.pause()
                    io.max.paperplay.core.sync.RemoteAction.Next -> playback.next()
                    io.max.paperplay.core.sync.RemoteAction.Previous -> playback.previous()
                    is io.max.paperplay.core.sync.RemoteAction.Seek -> playback.seek(a.positionMs)
                    is io.max.paperplay.core.sync.RemoteAction.PlaySong -> {
                        playHere(a.uniqueId, a.positionMs)
                    }
                    null -> Unit
                }
            }
        }
        // A playlist edited here reaches the linked devices within seconds, not at the next 10-minute exchange.
        // The exchange that follows one change makes no change itself, so this does not repeat.
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        scope.launch {
            library.playlistSummaries().drop(1).debounce(4_000).collect {
                if (lan.connected.value.any { d -> d.paired }) runCatching { lan.syncNow() }
            }
        }
        scope.launch {
            // The state goes out when the song, the play state or the output changes (checked twice a second), every 5 s while it plays,
            // and every 60 s when nothing plays: enough to keep the link (it drops after 90 s of quiet) without waking both devices'
            // Wi-Fi twelve times a minute all night.
            var sent = emptyMap<String, List<Any?>>()
            var sentAt = emptyMap<String, Long>()
            var followTicks = 0
            while (true) {
                kotlinx.coroutines.delay(500)
                // No linked device and no other output: nothing to send or follow, so sleep longer.
                if (lan.connected.value.isEmpty() && _activeOutput.value == null) { kotlinx.coroutines.delay(2_000); continue }
                val started = playbackStarted
                val np = if (started) playback.nowPlayingStatic.value else null
                val uid = np?.song?.unique_id
                val playing = np?.isPlaying == true
                // A device that was disconnected (by hand or by distance) is no longer the output, or the controls keep aiming at it.
                _activeOutput.value?.let { id -> if (lan.connected.value.none { it.id == id }) _activeOutput.value = null }
                // Nothing plays here (stopped or paused) and a paired device plays: this screen switches to what that device plays,
                // after a moment so a quick pause is not taken for it.
                val leader = if (playing || _activeOutput.value != null) null
                else lan.connected.value.firstOrNull { it.paired && lan.remoteNow.value[it.id]?.playingNow(System.currentTimeMillis()) == true }
                if (leader != null) { followTicks++; if (followTicks >= 3) { _activeOutput.value = leader.id; followTicks = 0 } } else followTicks = 0
                val out = outputInfo()
                val nextId = np?.queue?.getOrNull(np.index + 1)?.unique_id
                val state = listOf(uid, playing, out?.first, nextId)
                val linked = lan.connected.value
                val now = System.currentTimeMillis()
                for (d in linked) {
                    if (sent[d.id] == state && now - (sentAt[d.id] ?: 0L) < (if (playing) 5_000L else 60_000L)) continue
                    val live = if (started) playback.nowPlaying.value else null
                    runCatching {
                        lan.sendNowPlaying(d.id, uid, live?.positionMs ?: 0, playing, np?.song?.title, np?.song?.artist, live?.durationMs ?: 0, out?.first, out?.second, nextId)
                    }
                    sent = sent + (d.id to state); sentAt = sentAt + (d.id to now)
                }
                sent = sent.filterKeys { id -> linked.any { it.id == id } }
            }
        }
    }

    /** Sends audio files to a chat or topic as the bot. */
    val uploader: Uploader by lazy {
        Uploader(scope, { client }, library::pref, {
            // A folder song is not in Telegram yet, so its file may still be sent.
            library.repo.db.allSongsNow().filter { !isLocalSong(it) }.mapTo(HashSet()) { it.file_name to it.size }
        }, botPool, library::setPref, { song -> library.upsertBotSong(song) })
    }

    /** The main bot plus extra bots that share uploads. Each extra bot has its own TDLib session. */
    private val botPoolLazy = lazy {
        io.max.paperplay.core.telegram.BotPool(
            scope, platform.secrets, io.max.paperplay.core.dupes.defaultHttpPoster(),
            { platform.secrets.get(Keys.BOT_TOKEN) }, { client },
            open = { id, token ->
                val apiId = platform.settings.get(Keys.API_ID)?.toIntOrNull()
                val apiHash = platform.settings.get(Keys.API_HASH)
                val key = platform.secrets.get(Keys.TD_KEY)
                if (apiId == null || apiHash.isNullOrEmpty() || key == null) null
                else {
                    val rt = tdRuntime()
                    TdClient(
                        rt,
                        TdConfig(
                            apiId, apiHash, token, "${platform.dataDir}/td_extra_$id", "$songDir/td_extra_files_$id", key,
                            // Extra bots only upload and read posts by id from the server, so they keep no message database in memory.
                            deviceModel = platform.deviceModel, appVersion = platform.appVersion, useMessageDatabase = false,
                        ),
                    )
                }
            },
        )
    }
    val botPool: io.max.paperplay.core.telegram.BotPool get() = botPoolLazy.value

    /** The owner's own account (login, chats, copying). The real one replaces the stand-in. */
    private val accountLazy = lazy<io.max.paperplay.core.account.AccountApi> {
        io.max.paperplay.core.account.UserSession(
            scope, { tdRuntime() },
            platform.dataDir, platform.secrets, platform.settings, library::pref, library::setPref, platform.deviceModel, platform.appVersion,
            songDir = songDir,
        )
    }
    val account: io.max.paperplay.core.account.AccountApi get() = accountLazy.value

    /** Plays indexed songs without adding them to the library; what was not kept is cleared after a while. */
    private val indexPreviewLazy = lazy {
        IndexPreview(
            "${platform.cacheDir.trimEnd('/')}/preview",
            { library.songByUniqueId(it) != null },
            { if (playbackLazy.isInitialized()) playback.nowPlaying.value.song?.unique_id else null },
            { playbackLazy.isInitialized() && playback.nowPlaying.value.let { it.isPlaying && it.song?.remote_id == ACCOUNT_REMOTE } },
            { indexCopier.progress.value != null || recovery.progress.value.running },
            { account.clearDownloads() },
            scope, clock,
        )
    }
    val indexPreview: IndexPreview by indexPreviewLazy

    /** The saved chat index tables (posts of the account's chats), shared by the index and device sync. */
    val indexStore: io.max.paperplay.core.account.IndexStore by lazy { io.max.paperplay.core.account.IndexStore(driver) }

    private val realIndex get() = chatIndex as io.max.paperplay.core.account.ChatIndex

    /** Copies indexed songs into the main chat as a task that outlives the page it was started from. */
    val indexCopier: io.max.paperplay.core.account.IndexCopier by lazy {
        io.max.paperplay.core.account.IndexCopier(chatIndex, scope) { library.pref("copy_rate")?.toIntOrNull() ?: 20 }
    }

    /** The saved index of the account's chats. The real one replaces the stand-in. */
    val chatIndex: io.max.paperplay.core.account.ChatIndexApi by lazy {
        io.max.paperplay.core.account.ChatIndex(
            account, indexStore, library,
            { io.max.paperplay.core.filing.parseMainChat(library.pref(io.max.paperplay.core.filing.MAIN_CHAT_KEY)) }, clock,
            ::isSyncChat,
        ).also { index ->
            // The index goes to other devices through the sync channel (the bot), not to the account's Saved Messages.
            // Which indexed songs the library already has, is better than, or a playlist waits for: worked out in the background a few
            // seconds after the library or the index changed, never while a list is drawn.
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                // Not while a chat is being read: every page would go through the whole post table again. Once the read ends it runs.
                kotlinx.coroutines.flow.combine(index.changes, library.changes, kotlinx.coroutines.flow.flow { index.progress.collect { emit(it != null) } }) { _, _, reading -> reading }
                    .debounce(3_000)
                    .collect { reading ->
                        if (reading) return@collect
                        runCatching { index.updateFlags() }
                        // Songs whose post was deleted in Telegram leave the library once a full read shows them gone.
                        runCatching { index.pruneDeadRows() }
                    }
            }
        }
    }

    /**
     * Offline mode, for this device: lists and queues hold only songs that play without internet ([playsOffline]). Telegram stays
     * connected, because a song downloaded whole is read from the bot's own store, which needs its client.
     */
    val offline = kotlinx.coroutines.flow.MutableStateFlow(platform.settings.get(OFFLINE_KEY) == "true")

    fun setOffline(on: Boolean) {
        platform.settings.put(OFFLINE_KEY, on.toString())
        offline.value = on
    }

    /** Started with "Just play my files": the app opens without a bot, on the songs of the music folders. Kept per device. */
    val filesOnly = kotlinx.coroutines.flow.MutableStateFlow(platform.settings.get(FILES_ONLY_KEY) == "true")

    fun setFilesOnly(on: Boolean) {
        platform.settings.put(FILES_ONLY_KEY, on.toString())
        filesOnly.value = on
    }

    /** Repeats are left out of lists and search (the best copy of each song stays). Kept per device; nothing is deleted. */
    val hideRepeats = kotlinx.coroutines.flow.MutableStateFlow(platform.settings.get(HIDE_REPEATS_KEY) == "true")

    fun setHideRepeats(on: Boolean) {
        platform.settings.put(HIDE_REPEATS_KEY, on.toString())
        hideRepeats.value = on
    }

    /** True when [s] plays with no internet: a file in a music folder, or a song downloaded whole. */
    fun playsOffline(s: io.max.paperplay.core.library.Song) = resolver.isOnDevice(s) || (s.size > 0 && s.cached_bytes >= s.size)

    /** Music folders on this device, with optional sending of new songs to Telegram. */
    val localFolders: LocalFolders by lazy {
        LocalFolders(
            library::pref, library::setPref, uploader,
            { io.max.paperplay.core.filing.parseMainChat(library.pref(io.max.paperplay.core.filing.MAIN_CHAT_KEY)) },
            {
                val id = io.max.paperplay.core.filing.parseMainChat(library.pref(io.max.paperplay.core.filing.MAIN_CHAT_KEY))
                id?.let { library.chat(it)?.title } ?: "Main chat"
            },
            library, { uid, bytes -> covers.writeCoverFile(uid, bytes) },
        )
    }

    /** Brings back songs the bot cannot read (posted by other bots) by posting them again where it can. */
    val recovery: io.max.paperplay.core.account.SongRecovery by lazy {
        val session = account as? io.max.paperplay.core.account.UserSession
        io.max.paperplay.core.account.SongRecovery(
            index = chatIndex, account = account, uploader = uploader,
            mainChat = { io.max.paperplay.core.filing.parseMainChat(library.pref(io.max.paperplay.core.filing.MAIN_CHAT_KEY)) },
            mainTitle = {
                val id = io.max.paperplay.core.filing.parseMainChat(library.pref(io.max.paperplay.core.filing.MAIN_CHAT_KEY))
                id?.let { library.chat(it)?.title } ?: "Main chat"
            },
            download = { post -> session?.downloadPost(post.chatId, post.messageId) },
            release = { id -> session?.releaseFile(id) },
            deletePost = { chat, id -> session?.deleteMessages(chat, listOf(id)) ?: false },
            scope = scope,
            perMinute = { (library.pref("rate_accountCopy")?.toIntOrNull() ?: 20) },
            onFinished = {
                val main = io.max.paperplay.core.filing.parseMainChat(library.pref(io.max.paperplay.core.filing.MAIN_CHAT_KEY))
                library.chat(main ?: 0L)?.let { scanner.rescanChat(it) }
                enricher.kick()
            },
        )
    }

    /** Refreshes imported Spotify playlists and the index in the background, and fetches songs from the index. */
    /** The owner's own Spotify login, for reading whole playlists. */
    val spotify: io.max.paperplay.core.integrations.SpotifyAccount by lazy {
        io.max.paperplay.core.integrations.SpotifyAccount(platform.secrets, io.max.paperplay.core.integrations.defaultHttp())
    }

    val playlistSync: io.max.paperplay.core.integrations.PlaylistAutoSync by lazy {
        io.max.paperplay.core.integrations.PlaylistAutoSync(
            library, io.max.paperplay.core.integrations.ImportStore(library.repo, driver), io.max.paperplay.core.integrations.defaultHttp(),
            account, chatIndex, scope, official = spotify::fetchPlaylist, canRun = platform::canRunBackground,
        )
    }

    /** What the app is doing now, for the notification: scan, then index, then playlist sync. */
    val activity: StateFlow<String?> by lazy {
        combine(scanner.progress, chatIndex.progress, playlistSync.progress) { scan, idx, sync ->
            scan?.text ?: idx?.let { "Indexing ${it.chatTitle}: ${it.found} songs" } ?: sync
        }.stateIn(scope, SharingStarted.Eagerly, null)
    }

    /** Saves the index to Telegram (Saved Messages) and restores it after a login. */
    val indexCloud: io.max.paperplay.core.account.IndexCloud by lazy { io.max.paperplay.core.account.IndexCloud(account, chatIndex, library) }
    val resolver = TrackResolver(
        { client }, TdStreamSource.DEFAULT_WINDOW_SECONDS, { (account as? io.max.paperplay.core.account.UserSession)?.streamClient() }, { id -> botPool.clientOf(id) },
        { listOfNotNull(client) + botPool.readyBots().map { it.second } },
        // The bot that found an account song's post keeps it: later plays, downloads and covers go straight to that bot.
        // Only the account could read it: kept as an account song, so the list shows that no bot can reach it.
        { song, c, rid ->
            val remote = when {
                c === client -> rid
                c === (account as? io.max.paperplay.core.account.UserSession)?.streamClient() -> ACCOUNT_REMOTE
                else -> botPool.readyBots().firstOrNull { it.second === c }?.first?.id?.let { botRemote(it, rid) }
            }
            // A client that is none of these (a bot that just stopped) is not written down as the main bot.
            if (remote != null && remote != song.remote_id) {
                DebugLog.log("song", "\"${song.title}\" now fetched by ${c.who}: ${song.remote_id.take(24)} -> ${remote.take(24)}")
                library.claimRemote(song, remote)
            }
        },
        localFile = { localFolders.fileFor(it) },
    )
    val covers = CoverService(
        platform.dataDir,
        { if (scanner.progress.value == null) client else null },
        library,
        defaultHttpFetcher(),
        scope,
        clock,
        tdFor = { s -> botOwnerOf(s.remote_id)?.let { botPool.clientOf(it) } },
        accountClient = { (account as? io.max.paperplay.core.account.UserSession)?.streamClient() },
        isStreaming = { it in resolver.activeIds() },
    )

    /** Fills title, artist, album and cover from tags inside downloaded files. */
    val embeddedTags = EmbeddedTagFiller(platform.dataDir, library, clock)

    /** Looks songs up on MusicBrainz, Deezer and iTunes and writes the result back. */
    val enricher = MetadataEnricher(covers::writeCoverFile, library, defaultHttpFetcher(), scope, clock).also { e ->
        e.log = { line -> activityLog("Song info", line) }
        // Spotify is asked only with the owner's own sign-in; without it the source is skipped.
        e.spotifySearch = { term -> if (spotify.connected) spotify.searchTracks(term) else null }
    }

    /** Tags songs with moods from lyrics and metadata, one at a time, once lookups are idle. */
    val moodScanner = io.max.paperplay.core.recs.MoodScanner(
        driver, library.repo, io.max.paperplay.core.integrations.defaultHttp(), scope, clock,
        allowed = { io.max.paperplay.core.recs.TasteSettings.parse(library.pref(io.max.paperplay.core.recs.TasteSettings.PREF_KEY)).lookups },
        enrichRunning = { enricher.progress.value != null },
        changed = { library.invalidateSoon() },
    )

    /** How each song sounds, measured from its file on the phone, for recommendations. */
    val audioFeatures = io.max.paperplay.core.recs.AudioFeatureStore(
        driver, scope, clock,
        canRun = {
            val bp = if (playbackStarted) playback.bitPerfectStatus.value else io.max.paperplay.player.BitPerfectStatus.Off
            val usbPlaying = playbackStarted &&
                playback.dacController?.usbExclusiveStatus?.value?.isConnected == true &&
                playback.nowPlayingStatic.value.isPlaying
            io.max.paperplay.core.recs.shouldRunAudioFeatureBackfill(platform.canRunHeavy(), bp, usbPlaying)
        },
        pathOf = { uid ->
        val s = library.songByUniqueId(uid) ?: return@AudioFeatureStore null
        val main = client ?: return@AudioFeatureStore null
        val c = botOwnerOf(s.remote_id)?.let { botPool.clientOf(it) } ?: main
        val file = c.call(request("getRemoteFile") { put("remote_file_id", s.remote_id) })
        val local = file.obj("local")
        local?.str("path")?.takeIf { it.isNotEmpty() && (local["is_downloading_completed"] as? JsonPrimitive)?.booleanOrNull == true && io.max.paperplay.core.backup.Fs.exists(it) }
        },
    )

    /** In-memory L2-normalized recommendation index backed by [audioFeatures]. */
    val recIndex: io.max.paperplay.core.recs.RecIndexHolder by lazy {
        io.max.paperplay.core.recs.RecIndexHolder(audioFeatures, scope)
    }

    /** Every listen with how much was heard, for recommendations. */
    private val heard = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    val playEvents = io.max.paperplay.core.recs.PlayEventLog(driver).also { log ->
        library.onListen = { s, ms, at ->
            heard.trySend(Unit)
            log.record(s.unique_id, at, ms, s.duration_sec * 1000L)
            io.max.paperplay.player.PlayLog.log("recs", "listen \"${s.title}\" heard ${ms / 1000}s of ${s.duration_sec}s")
        }
    }

    /** Deletes duplicate posts and songs: bot, then Bot API, then the owner's account. */
    val deleteQueue: io.max.paperplay.core.dupes.DeleteQueue by lazy {
        val rules = io.max.paperplay.core.dupes.DefaultSongRules
        val caller = object : io.max.paperplay.core.dupes.TdCaller {
            override suspend fun call(request: kotlinx.serialization.json.JsonObject, timeout: kotlin.time.Duration) =
                (client ?: throw io.max.paperplay.core.telegram.TdError(500, "The bot is not connected.")).call(request, timeout)
        }
        val bot = io.max.paperplay.core.dupes.BotApi({ platform.secrets.get(Keys.BOT_TOKEN) }, io.max.paperplay.core.dupes.defaultHttpPoster())
        val acct = (account as? io.max.paperplay.core.account.UserSession)?.let { io.max.paperplay.core.account.UserAccountDeleter(it) }
            ?: object : io.max.paperplay.core.dupes.AccountDeleter {
                override val isLoggedIn = false
                override suspend fun deleteBatch(chatId: Long, ids: List<Long>) = ids
            }
        io.max.paperplay.core.dupes.DeleteQueue(
            scope, caller, bot, acct, io.max.paperplay.core.dupes.LibraryDeleteStore(library.repo, rules),
            rules, { io.max.paperplay.core.filing.parseMainChat(library.pref(io.max.paperplay.core.filing.MAIN_CHAT_KEY)) },
            log = { line -> io.max.paperplay.player.PlayLog.log("delete", line); activityLog("Delete", line) },
            extraCallers = { botPool.readyBots().map { (b, c) -> b.id to c.asCaller() } },
            extraBots = {
                botPool.tokens().mapNotNull { t ->
                    t.substringBefore(':').toLongOrNull()?.let { id -> id to (io.max.paperplay.core.dupes.BotApi({ t }, io.max.paperplay.core.dupes.defaultHttpPoster()) as io.max.paperplay.core.dupes.BotDeleter) }
                }
            },
            onPostsGone = ::postsGone,
            accountOnly = { chat, message -> library.repo.db.songsQueries.song(chat, message).executeAsOneOrNull()?.remote_id == ACCOUNT_REMOTE },
            ownerOf = { chat, message -> library.repo.db.songsQueries.song(chat, message).executeAsOneOrNull()?.let { botOwnerOf(it.remote_id) } },
        )
    }

    /** Where background work writes lines for the Activity log; the screen layer sets it. */
    @kotlin.concurrent.Volatile
    var activityLog: (source: String, line: String) -> Unit = { _, _ -> }

    /** Moves songs between forum topics by reposting them. */
    val topicMover: io.max.paperplay.core.filing.TopicMover by lazy {
        val botApi = io.max.paperplay.core.dupes.BotApi({ platform.secrets.get(Keys.BOT_TOKEN) }, io.max.paperplay.core.dupes.defaultHttpPoster())
        io.max.paperplay.core.filing.TopicMover(
            scope, { client }, library.repo,
            playingNow = { if (playbackStarted) playback.nowPlaying.value.song?.let { it.chat_id to it.message_id } else null },
            moveProblem = { chat -> botApi.moveProblem(chat) },
        )
    }

    /** Files songs from other chats into the main chat's topics: copy when the main bot can see them, else download and upload. */
    val autoFiler: io.max.paperplay.core.filing.AutoFiler by lazy {
        io.max.paperplay.core.filing.AutoFiler(
            scope, { client }, { id -> botPool.clientOf(id) }, { botPool.readyBots().map { it.second } }, library.repo,
            { line -> activityLog("Filing", line) },
            canRun = platform::canRunBackground,
            isSyncChat = ::isSyncChat,
        )
    }

    /** The Telegram sync channel holds sync files only: never indexed, filed into or used as the main chat. */
    fun isSyncChat(chatId: Long): Boolean = io.max.paperplay.core.sync.TgSyncKeys.chat(platform.settings) == chatId

    /** Library sync through the owner's private Telegram channel (account login needed). Off until switched on. */
    val telegramSync: io.max.paperplay.core.sync.TelegramSync by lazy {
        val session = account as? io.max.paperplay.core.account.UserSession
        val chatOf = { io.max.paperplay.core.sync.TgSyncKeys.chat(platform.settings) }
        val viaAccount = io.max.paperplay.core.sync.TdSyncTransport(
            { session?.syncClient() }, chatOf, platform.dataDir,
            session?.clients ?: kotlinx.coroutines.flow.emptyFlow(),
        )
        // Bot mode: the main bot, checking for new files only while the app may work (in front, or charging on Wi-Fi on a phone).
        val viaBot = io.max.paperplay.core.sync.BotSyncTransport({ client }, chatOf, platform.dataDir, platform.settings, active = platform::canRunBackground)
        val transport = io.max.paperplay.core.sync.ModeTransport(viaAccount, viaBot) { io.max.paperplay.core.sync.TgSyncKeys.botMode(platform.settings) }
        val store = io.max.paperplay.core.sync.SnapshotStore(library) { ids ->
            io.max.paperplay.core.filing.parseMainChat(library.pref(io.max.paperplay.core.filing.MAIN_CHAT_KEY))?.let { indexStore.posted(it, ids) }.orEmpty()
        }
        io.max.paperplay.core.sync.TelegramSync(
            transport, store.asSyncLibrary(), platform.settings, platform.secrets, scope,
            { library.pref("device_id") ?: "self" }, platform.deviceName, platform.appVersion, io.max.paperplay.core.db.LibrarySchema.version, clockMs,
            unmetered = { !platform.meteredNetwork() },
            log = { line -> activityLog("Sync", line) },
            leavesBigFilesToPc = { lanIsDesktop == false && lanSync?.connected?.value?.any { it.desktop && it.paired && it.syncs } == true },
            sections = listOf(
                io.max.paperplay.core.sync.ListenSection(library) { library.pref("device_id") },
                io.max.paperplay.core.sync.SoundSection(audioFeatures, library, songIds = {
                    driver.executeQuery(null, "SELECT unique_id FROM songs", { c ->
                        val out = HashSet<String>()
                        while (c.next().value) c.getString(0)?.let(out::add)
                        app.cash.sqldelight.db.QueryResult.Value(out)
                    }, 0).value
                }, onTaken = { recIndex.rebuild() }),
                syncedPrefs,
                io.max.paperplay.core.sync.CoversSection(
                    stamp = { handCoverStamp() }, rows = { handCovers() },
                    localAt = { uid -> library.songByUniqueId(uid)?.cover_at },
                    save = ::saveSyncedCover,
                ),
                io.max.paperplay.core.sync.IndexChatsSection({ indexStore }) { realIndex.syncedIn() },
                *(0 until io.max.paperplay.core.sync.IndexPostsSection.BUCKETS).map { b ->
                    io.max.paperplay.core.sync.IndexPostsSection(b, { indexStore }, { kotlin.time.Clock.System.now().toEpochMilliseconds() }, { realIndex.syncedIn() }, { activityLog("Sync", it) })
                }.toTypedArray(),
            ),
        )
    }

    /** Goes up by one each time Telegram sync brought settings ([io.max.paperplay.core.sync.SyncedPrefs]); the screens read them again. */
    val syncedPrefsApplied = kotlinx.coroutines.flow.MutableStateFlow(0L)

    private val syncedPrefs by lazy {
        io.max.paperplay.core.sync.PrefsSection(library::pref, library::setPref, platform.settings, clockMs) { syncedPrefsApplied.value++ }
    }

    private suspend fun syncAccountClient(): TdClient =
        (account as? io.max.paperplay.core.account.UserSession)?.syncClient()
            ?: throw io.max.paperplay.core.sync.SyncUnavailable(io.max.paperplay.core.sync.SyncUnavailable.Reason.NotLoggedIn, "Log in to your Telegram account first.")

    /** Finds the sync channel another device made (by its name and marker) and uses it here; null when the account has none. */
    suspend fun findSyncChannel(): Long? {
        val id = runCatching { io.max.paperplay.core.sync.TdSyncTransport.find(syncAccountClient()) }
            .onFailure { activityLog("Sync", "Could not look for the sync channel: ${it.message}") }.getOrThrow()
        if (id == null) { activityLog("Sync", "No sync channel found on this account"); return null }
        telegramSync.setChannel(id)
        activityLog("Sync", "Found the sync channel ($id)")
        return id
    }

    /** The main bot's @name (without @), or null when it is not connected. */
    suspend fun mainBotUsername(): String? = runCatching {
        val me = client?.call(request("getMe")) ?: return null
        val names = (me["usernames"] as? kotlinx.serialization.json.JsonObject)?.get("active_usernames") as? kotlinx.serialization.json.JsonArray
        (names?.firstOrNull() as? JsonPrimitive)?.content ?: (me["username"] as? JsonPrimitive)?.content
    }.getOrNull()

    /** Bot mode on or off. The channel stays: in bot mode it is the one the owner made and gave the bot. */
    fun setTelegramSyncBotMode(on: Boolean) {
        platform.settings.put(io.max.paperplay.core.sync.TgSyncKeys.MODE, if (on) "bot" else "account")
        platform.settings.put(io.max.paperplay.core.sync.TgSyncKeys.BOT_HIGH, "")
        platform.settings.put(io.max.paperplay.core.sync.TgSyncKeys.BOT_KNOWN, "")
    }

    /**
     * Bot mode: uses the channel typed or pasted (its id or a post link) after checking that the main bot can read it. Returns null when
     * done, else what is wrong. Never a chat that holds music.
     */
    suspend fun setBotSyncChannel(input: String): String? {
        val id = io.max.paperplay.core.sync.BotSyncTransport.parseChannel(input) ?: return "Paste the channel's id (-100...) or a link to one of its posts"
        val main = io.max.paperplay.core.filing.parseMainChat(library.pref(io.max.paperplay.core.filing.MAIN_CHAT_KEY))
        if (id == main || library.repo.db.miscQueries.chats().executeAsList().any { it.id == id }) return "That chat holds music. Use a new private channel only for sync"
        val bot = client ?: return "The bot is not connected yet"
        val chat = runCatching { io.max.paperplay.core.sync.BotSyncTransport.openChannel(bot, id) }.getOrElse {
            val name = mainBotUsername()?.let { n -> "@$n" } ?: "your main bot"
            return "The bot cannot see that channel yet. Add $name to it as an admin, post any message there, then paste that post's link. (${it.message})"
        }
        val isChannel = (chat["type"] as? kotlinx.serialization.json.JsonObject)?.get("is_channel")?.let { (it as? JsonPrimitive)?.content } == "true"
        if (!isChannel) return "That is not a channel"
        platform.settings.put(io.max.paperplay.core.sync.TgSyncKeys.BOT_HIGH, "")
        platform.settings.put(io.max.paperplay.core.sync.TgSyncKeys.BOT_KNOWN, "")
        telegramSync.setChannel(id)
        activityLog("Sync", "Telegram sync uses the channel $id through the bot")
        return null
    }

    /** Creates the private sync channel on the owner's account and uses it here. */
    suspend fun createSyncChannel(): Long {
        val id = io.max.paperplay.core.sync.TdSyncTransport.create(syncAccountClient())
        telegramSync.setChannel(id)
        activityLog("Sync", "Created the private channel ${io.max.paperplay.core.sync.SYNC_CHANNEL_TITLE} for Telegram sync")
        return id
    }

    /**
     * Starts Telegram sync when it is on: pulls now, publishes a while after each library change, and starts again when the account
     * logs in. Called once at app start.
     */
    fun startTelegramSync() {
        val sync = telegramSync
        // Nothing syncs while the app opens: its first seconds go to showing the library and playing.
        var opened = false
        scope.launch { kotlinx.coroutines.delay(20_000L); opened = true; sync.start(); sync.onLocalChange() }
        // Settings live in prefs, not in the library, so their changes are told here.
        library.onPrefSaved = { key ->
            // Called on the screen's thread: the reads and writes of the change time happen beside it.
            if (opened && key in io.max.paperplay.core.sync.SyncedPrefs.KEYS && sync.enabled) scope.launch(Dispatchers.Default) {
                syncedPrefs.noteChanged(key)
                sync.onLocalChange()
            }
        }
        scope.launch {
            // The first value is the state at start, not a change.
            library.changes.drop(1).collect { if (opened && sync.enabled) sync.onLocalChange() }
        }
        scope.launch {
            account.loggedIn.drop(1).collect { if (it && opened) sync.start() }
        }
    }

    /** Created on first use, so a screen that never plays does not load the audio stack. */
    private val playbackLazy = lazy { PlaybackController(platform.createPlayer(), resolver, library, scope).also { it.isDeleted = ::removeIfDeleted } }
    val playback: PlaybackController get() = playbackLazy.value

    /**
     * A song failed to play: asks the owner's account whether its post still exists and removes it from the library when Telegram says it
     * is gone. No bot can tell (it does not see other bots' posts), and an account that cannot be asked removes nothing. Only channels and
     * supergroups: in any other chat the account and a bot number the same post differently.
     */
    private suspend fun removeIfDeleted(song: io.max.paperplay.core.library.Song): Boolean {
        if (song.chat_id > -1_000_000_000_000L || song.remote_id == NETPLAY_REMOTE || !account.loggedIn.value) return false
        // A post the account may not see (history hidden from new members) looks deleted too, so an older post of the same chat has to be
        // visible in the same answer.
        val older = library.songsInChat(song.chat_id).map { it.message_id }.filter { it < song.message_id }.takeLast(5)
        if (older.isEmpty()) return false
        val alive = account.existingPosts(song.chat_id, older + song.message_id) ?: return false
        if (song.message_id in alive || alive.isEmpty()) return false
        library.removePost(song.chat_id, song.message_id)
        postsGone(song.chat_id, listOf(song.message_id))
        // Listed through another post of the same file, or moved: the song lives on.
        if (library.songByUniqueId(song.unique_id) != null) return false
        activityLog("Library", "Removed \"${song.title}\": its post was deleted in Telegram")
        return true
    }

    /** Network play: listening sessions with other people on the same network. Nothing listens until a session starts. */
    private val netplayLazy = lazy {
        io.max.paperplay.core.sync.netplay.createNetplay(
            io.max.paperplay.core.sync.netplay.NetplayEnv(
                PlaybackNetplayPlayer({ playback }, library, resolver), scope, { lanSync?.deviceName?.value ?: platform.deviceName },
            ),
        )
    }
    val netplay: io.max.paperplay.core.sync.netplay.Netplay get() = netplayLazy.value

    /** True once the player has been created. */
    val playbackStarted: Boolean get() = playbackLazy.isInitialized()

    /** Releases the player if one was created; the desktop engine writes its plugin cache on release. */
    fun releasePlayback() {
        if (!playbackLazy.isInitialized()) return
        runCatching { kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(4_000) { playback.release() } } }
    }

    @Volatile private var client: TdClient? = null
    @Volatile private var runtime: TdRuntime? = null
    private val runtimeLock = Any()

    /** The one TDLib runtime; two at once would receive each other's answers. */
    private fun tdRuntime(): TdRuntime = synchronized(runtimeLock) {
        runtime ?: TdRuntime(platform.native, scope, platform.receiveDispatcher).also { runtime = it }
    }

    /** Posts proven deleted leave the index here and on linked devices, so a sync does not bring their songs back. Only where message ids are the same for all. */
    private fun postsGone(chat: Long, ids: List<Long>) {
        if (chat <= -1_000_000_000_000L) runCatching { indexStore.markGonePosts(ids.map { chat to it }, clockMs()) }
    }

    private val connecting = java.util.concurrent.atomic.AtomicBoolean(false)
    private var connectedBefore = false
    @Volatile private var connectJob: Job? = null
    private val cachePending = HashMap<String, Pair<Long, Boolean>>()

    /** Bytes each song's file grew by since the last report, for the log: what downloads, and why, when nothing seems to play. */
    private val downloadSeen = HashMap<String, Long>()
    private val downloadGrew = HashMap<String, Long>()

    private fun countDownload(uid: String, downloaded: Long) = synchronized(downloadSeen) {
        val before = downloadSeen.put(uid, downloaded) ?: downloaded
        if (downloaded > before) downloadGrew[uid] = (downloadGrew[uid] ?: 0L) + (downloaded - before)
    }

    /** Logs what downloaded in the last minute, largest first, with why as far as can be told. Nothing when under 1 MB. */
    private fun reportDownloads() {
        val grew = synchronized(downloadSeen) { HashMap(downloadGrew).also { downloadGrew.clear() } }
        val total = grew.values.sum()
        if (total < (1L shl 20)) return
        val np = if (playbackStarted) playback.nowPlayingStatic.value else null
        val current = np?.song?.unique_id
        val next = np?.let { n -> n.queue.drop(n.index + 1).take(3).map { it.unique_id }.toSet() }.orEmpty()
        val playing = np?.isPlaying == true
        fun mb(b: Long) = "${b / 100_000 / 10.0} MB"
        val lines = grew.entries.sortedByDescending { it.value }.take(8).joinToString("; ") { (uid, bytes) ->
            val s = library.songByUniqueId(uid)
            val why = when {
                uid == current -> if (playing) "playing" else "current song, paused"
                uid in next -> "next in the queue"
                s?.pinned == true -> "kept on this device"
                s == null -> "not a library song"
                else -> "nothing asked for it (cover search, filing or other)"
            }
            "${s?.title ?: uid} ${mb(bytes)} ($why)"
        }
        io.max.paperplay.player.PlayLog.log("download", "Last minute ${mb(total)} in ${grew.size} files, ${if (playing) "playing" else "nothing playing"}: $lines")
    }
    private val clockMs = clock
    private var lastEvict = 0L
    private var cacheFlushJob: Job? = null
    private val _auth = MutableStateFlow("")
    private val _error = MutableStateFlow<String?>(null)

    /** TDLib's `authorizationState*` name; empty before [connect]. */
    val auth: StateFlow<String> = _auth

    /** True once the bot is logged in. */
    val ready: StateFlow<Boolean> = _auth.map { it == "authorizationStateReady" }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** Last login or scan failure as text; null when none. */
    val error: StateFlow<String?> = combine(_error, scanner.error) { a, b -> a ?: b }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Keeps the bot token in the secret store and the API id and hash in settings. */
    fun saveCredentials(apiId: Int, apiHash: String, botToken: String) {
        platform.settings.put(Keys.API_ID, apiId.toString())
        platform.settings.put(Keys.API_HASH, apiHash)
        platform.secrets.put(Keys.BOT_TOKEN, botToken)
    }

    val hasCredentials: Boolean
        get() = platform.settings.get(Keys.API_ID)?.toIntOrNull() != null &&
            !platform.settings.get(Keys.API_HASH).isNullOrEmpty() && !platform.secrets.get(Keys.BOT_TOKEN).isNullOrEmpty()

    private val namesLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun repairNames() = namesLock.withLock {
        val fixed = repairSplitNames(library.repo.db.allSongsNow())
        if (fixed.isEmpty()) return@withLock
        library.replaceSongs(fixed)
        activityLog("Library", "Fixed the title and artist of ${fixed.size} songs")
    }

    /** Jobs that run beside the connection and are started once, however often connecting is tried. */
    private fun startOnce() {
        // Songs whose names were split badly ("Song - Lofi - Artist", "Song - Artist" read the other way round) get their title and artist
        // right, and are looked up again. Runs now and after every scan, because new uploads arrive split by the file name alone.
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            scanner.progress.collect {
                if (it == null) try { repairNames() } catch (e: CancellationException) { throw e } catch (e: Exception) { appLog("library", "name repair failed: $e") }
            }
        }
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (library.pref("forum_topics_id_fix_v1") != "done") {
                val topics = library.repo.db.miscQueries.topics().executeAsList()
                val songs = library.repo.db.allSongsNow()
                val fixed = repairShiftedForumTopics(topics, songs)
                for ((chatId, list) in fixed) library.replaceTopics(chatId, list)
                library.setPref("forum_topics_id_fix_v1", "done")
                if (fixed.isNotEmpty()) activityLog("Library", "Fixed shifted forum topic ids in ${fixed.size} chat(s)")
            }
        }
    }

    /**
     * Logs the bot in and then reads the library chats. Returns at once; watch [auth], [ready] and [error].
     * Does nothing when already connected.
     */
    fun connect() {
        if (client != null) return
        val apiId = platform.settings.get(Keys.API_ID)?.toIntOrNull()
        val apiHash = platform.settings.get(Keys.API_HASH)
        val token = platform.secrets.get(Keys.BOT_TOKEN)
        if (apiId == null || apiHash.isNullOrEmpty() || token.isNullOrEmpty()) {
            _error.value = "Enter the API id, API hash and bot token first."
            return
        }
        // The setup form and the first screen both ask; only one may build a client.
        if (!connecting.compareAndSet(false, true)) return
        _error.value = null
        if (!connectedBefore) {
            connectedBefore = true
            startOnce()
        }
        connectJob?.cancel()
        connectJob = scope.launch {
            // Songs whose names were split badly ("Song - Lofi - Artist", "Song - Artist" read the other way round) get their title and artist
            // right, and are looked up again. Runs now and after every scan, because new uploads arrive split by the file name alone.
            launch(kotlinx.coroutines.Dispatchers.IO) {
                scanner.progress.collect { if (it == null) repairNames() }
            }
            launch(kotlinx.coroutines.Dispatchers.IO) {
                if (library.pref("forum_topics_id_fix_v1") != "done") {
                    val topics = library.repo.db.miscQueries.topics().executeAsList()
                    val songs = library.repo.db.songsQueries.allSongs().executeAsList()
                    val fixed = repairShiftedForumTopics(topics, songs)
                    for ((chatId, list) in fixed) library.replaceTopics(chatId, list)
                    library.setPref("forum_topics_id_fix_v1", "done")
                    if (fixed.isNotEmpty()) activityLog("Library", "Fixed shifted forum topic ids in ${fixed.size} chat(s)")
                }
            }
            var mine: TdClient? = null
            var createdClient: TdClient? = null
            var ready = false
            try {
                val key = platform.secrets.get(Keys.TD_KEY) ?: (newUuid() + newUuid()).also { platform.secrets.put(Keys.TD_KEY, it) }
                val rt = tdRuntime()
                val c = TdClient(
                    rt,
                    TdConfig(
                        apiId, apiHash, token, "${platform.dataDir}/td", "$songDir/td_files", key,
                        deviceModel = platform.deviceModel, appVersion = platform.appVersion,
                        useMessageDatabase = false,
                    ),
                )
                createdClient = c
                client = c
                mine = c
                scanner.onPostsGone = ::postsGone
                scanner.attach(c)
                launch { c.auth.collect { _auth.value = it } }
                launch { c.authError.collect { _error.value = it } }
                launch {
                    c.updates.collect { u ->
                        if (u.type == "updateFile") u.obj("file")?.let { onFileUpdate(c, it) }
                    }
                }
                c.start()
                while (true) {
                    try {
                        c.ready()
                        break
                    } catch (e: TdError) {
                        // No answer yet (no network): TDLib goes on trying, and the rest starts when it gets there.
                        if (e.code != 408 || client !== c) throw e
                        _error.value = e.message
                    }
                }
                ready = true
                connecting.set(false)
                _error.value = null
                songDirMissing?.let { activityLog("Storage", "The song folder $it was not found at start; songs go to the app folder until it is back") }
                launch { delay(20.seconds); playlistSync.start() }
                botPool.load()
                // A minute after startup (extra bots log in first) the full cleanup, then every 10 minutes only the cheap trim of open sessions, not only when the main bot downloads, or songs played through the account or extra bots pile up.
                launch { kotlinx.coroutines.delay(60_000L); trimOtherStores(full = true); while (true) { kotlinx.coroutines.delay(600_000L); trimOtherStores(full = false) } }
                launch { while (true) { kotlinx.coroutines.delay(60_000L); runCatching { reportDownloads() } } }

                platform.secrets.get("restoredExtraBots")?.let { raw ->
                    val array = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonArray }.getOrNull()
                    if (array != null) {
                        botPool.adopt(array.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content })
                    }
                    platform.secrets.remove("restoredExtraBots")
                }

                // Songs read through the account need its client running before they are played.
                launch {
                    if (!account.loggedIn.value) return@launch
                    // Every library chat, not only those with account songs: covers read thumbnails through the account too.
                    val chats = driver.executeQuery(null, "SELECT DISTINCT chat_id FROM songs", { cur ->
                        val ids = mutableListOf<Long>()
                        while (cur.next().value) cur.getLong(0)?.let { ids += it }
                        app.cash.sqldelight.db.QueryResult.Value(ids)
                    }, 0).value
                    for (id in chats) (account as? io.max.paperplay.core.account.UserSession)?.warmUp(id)
                }
                // After the first login on this install, bring back the saved index and the user's song data once.
                launch {
                    account.loggedIn.first { it }
                    delay(5.seconds)
                    runCatching { indexCloud.restoreOnce() }
                }
                // Covers wait a while, so the first seconds after connecting stay light.
                launch {
                    delay(30.seconds)
                    runCatching { markLargeCoversFull() }
                    covers.start()
                }
                // Catching up and the one-time check run beside the rest, never in the way of connecting, and not in the first 20 seconds.
                launch {
                    delay(20.seconds)
                    try {
                        // Only posts newer than the last read; a full read of a chat is started by hand from Scan library.
                        scanner.catchUp()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        _error.value = e.message ?: e::class.simpleName
                    }
                    enricher.kick()
                    moodScanner.start()
                    if (audioFeatures.supported) recIndex.ensureLoaded()
                    audioFeatures.startBackfill { library.cachedSongs().sortedByDescending { it.plays }.map { it.unique_id } }
                    downloadPins()
                    // Songs added while the app runs are sent too: the folders are looked at again every 2 minutes (names only).
                    while (true) {
                        runCatching { localFolders.syncNow() }
                        kotlinx.coroutines.delay(120_000L)
                    }
                }
            } catch (e: CancellationException) {
                if (createdClient != null && client === createdClient) {
                    client = null
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { createdClient.shutdown() } }
                }
                throw e
            } catch (e: TdError) {
                if (!ready) {
                    // A refused login gives the client up, so corrected details get a new one; the reason stays on screen.
                    kotlin.coroutines.coroutineContext.cancelChildren()
                    mine?.let { c ->
                        if (client === c) client = null
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { c.shutdown() } }
                    }
                    _auth.value = ""
                }
                _error.value = e.message
            } catch (e: Throwable) {
                if (createdClient != null && client === createdClient) {
                    client = null
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { createdClient.shutdown() } }
                }
                _error.value = e.message ?: e::class.simpleName
            } finally {
                if (!ready) connecting.set(false)
            }
        }
    }

    /**
     * Stops background work and closes the library file, so a restore can replace it (Windows will not rename an open
     * file). Use it only before [connect]; once connected, use [shutdown].
     */
    fun close() {
        scope.cancel()
        if (autoEqCatalogLazy.isInitialized()) runCatching { autoEqCatalogLazy.value.close() }
        library.close()
        runCatching { driver.close() }
    }

    /** True once [shutdown] ran; a platform that keeps services across windows builds new ones after this. */
    @Volatile var isShutDown = false
        private set

    /**
     * Stops everything that holds the library file, a socket or TDLib's receive loop, then closes the file, so a restore
     * can replace it while the app runs. Use it instead of [close] once connected. The receive loop is awaited because
     * TDLib aborts when a new runtime receives while the old one still does.
     */
    suspend fun shutdown() {
        isShutDown = true
        try {
            runCatching {
                lanSync?.let { lan ->
                    val on = library.pref("lan_on") // stop() records "off"; the restore keeps this device's own choice
                    lan.stop()
                    if (on != null) library.setPref("lan_on", on)
                }
            }
            if (netplayLazy.isInitialized()) {
                runCatching { netplayLazy.value.endSession() }
                runCatching { netplayLazy.value.leave() }
                runCatching { netplayLazy.value.stopDiscovery() }
            }
            if (playbackStarted) runCatching { kotlinx.coroutines.withTimeoutOrNull(4.seconds) { playback.release() } }
            runCatching { disconnect() }
            if (botPoolLazy.isInitialized()) runCatching { botPoolLazy.value.stopAll() }
            if (accountLazy.isInitialized()) runCatching { (accountLazy.value as? io.max.paperplay.core.account.UserSession)?.closeForBackup() }
        } finally {
            // Work in the middle of a database call ends before the database is closed under it. A caller that is itself part of this scope
            // would wait for itself, so it is not waited for longer than this.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                scope.cancel()
                kotlinx.coroutines.withTimeoutOrNull(3.seconds) { scope.coroutineContext[Job]?.join() }
                runCatching { runtime?.stop() }
            }
            close()
        }
    }

    /** Adds a library chat and reads it. */
    fun addChat(id: Long, title: String) {
        library.addChat(id, title)
        scope.launch {
            library.chat(id)?.let { scanner.scanChat(it) }
            covers.kick()
            enricher.kick()
        }
    }

    /** Asks the bot for one post and says what it got, to find out why a song is missing from the library. */
    suspend fun botCheck(chatId: Long, messageId: Long): String {
        val c = client ?: return "The bot is not connected."
        return try {
            val m = c.call(request("getMessage") { put("chat_id", chatId); put("message_id", messageId) })
            if (songFromMessage(m) != null) "The bot can read this post and sees a song." else "The bot reads this post, but it does not see a song in it."
        } catch (e: TdError) {
            "The bot cannot read this post: ${e.message}"
        }
    }

    /** Deletes the audio TDLib downloaded for streaming. Songs download again when played. False when not connected. */
    suspend fun clearDownloads(): Boolean {
        val c = client ?: return false
        runCatching { account.clearDownloads() }
        // Extra bots keep their own download folders; the eviction below only looks at the main bot's, so clear theirs here.
        for (b in botPool.bots.value) botPool.clientOf(b.id)?.let { bc -> runCatching { bc.call(optimizeRequest(0L), 300.seconds) } }
        // The main bot's store holds pinned songs too, so it is cleared song by song instead of with TDLib's optimizer.
        for (s in library.cachedSongs().filter { !it.pinned }) deleteSongFile(c, s)
        // TDLib's optimizer misses files it no longer lists (or a bot that is not open); sweep what the extra bots' stores still hold.
        runCatching { pruneExtraOrphans() }.onFailure { activityLog("Storage", "Extra bot orphan cleanup failed: ${it.message}") }
        driver.execute(null, "UPDATE songs SET cached_bytes = 0 WHERE pinned = 0", 0)
        library.invalidate()
        return true
    }

    /**
     * Moves the song cache to [dir] (empty: the app folder). Every store's downloaded songs are deleted everywhere but [dir]; songs kept
     * on the device download again into [dir] at the next connect. Library, playlists, favourites and logins stay. Shuts the services
     * down like a restore; the caller builds new ones.
     */
    suspend fun moveSongDir(dir: String) {
        chooseSongDir(dir)
        shutdown()
    }

    /**
     * Saves [dir] as the place for songs and marks every other place's song stores for deletion; the next services built (a new
     * process on Android) delete them before any Telegram store opens. Nothing is deleted while this process's stores may be open.
     */
    fun chooseSongDir(dir: String) {
        val target = dir.ifEmpty { platform.dataDir }
        // Nothing is on disk in the new place yet, so kept songs count as not downloaded and download again there.
        runCatching { driver.execute(null, "UPDATE songs SET cached_bytes = 0", 0) }
        val old = (setOf(songDir, platform.dataDir, chosenSongDir) + oldSongDirs()) - target
        platform.settings.put(OLD_SONG_DIRS, old.filter { it.isNotEmpty() }.joinToString("\n"))
        platform.settings.put(Keys.SONG_DIR, dir)
    }

    private fun oldSongDirs(): List<String> = platform.settings.get(OLD_SONG_DIRS).orEmpty().lines().filter { it.isNotEmpty() }

    init {
        // Song stores of places left behind go before any Telegram store opens. A place that is not there now (a card out) stays on the list.
        val old = oldSongDirs()
        if (old.isNotEmpty()) {
            val left = old.filter { it != songDir && !(java.io.File(it).isDirectory.also { there -> if (there) deleteSongStores(it) }) }
            platform.settings.put(OLD_SONG_DIRS, left.joinToString("\n"))
        }
        // Songs in the music folders join the library with or without Telegram. Every 2 minutes, like the upload check: names and sizes
        // only, and the library is read only when a folder or the library changed.
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(5_000L)
            while (true) {
                if (localFolders.list().isNotEmpty()) runCatching { localFolders.refreshLibrary() }
                kotlinx.coroutines.delay(120_000L)
            }
        }
    }

    /**
     * A cover that came with the Telegram post counts as small, but many posts carry the full cover. Each such cover is measured once
     * (its file header only); 500 px or more on the short side counts as full size, so it leaves "Small cover only" and is not looked
     * up again. Each picture file is read once even when an album shares it.
     */
    private fun markLargeCoversFull() {
        val rows = db.songsQueries.allSongs().executeAsList().filter { !it.cover_path.isNullOrEmpty() && !it.cover_hi_res && it.cover_at == 0L }
        if (rows.isEmpty()) return
        val sizeOf = HashMap<String, Int>()
        var marked = 0
        for (s in rows) {
            val path = s.cover_path!!
            val side = sizeOf.getOrPut(path) {
                runCatching { io.max.paperplay.core.metadata.CoverSources.imageSize(readRange(path, 0, 65_536)) }.getOrNull()
                    ?.let { minOf(it.first, it.second) } ?: 0
            }
            if (side >= 500) { library.updateCover(uniqueId = s.unique_id, coverHiRes = true, notify = false); marked++ }
        }
        if (marked > 0) library.invalidate()
        activityLog("Covers", "Measured ${rows.size} covers marked small: $marked are full size (500 px or more)")
    }

    /** What the account's Telegram database holds, as TDLib reports it; null when the account session is not open. */
    suspend fun accountDatabaseStats(): String? = (account as? io.max.paperplay.core.account.UserSession)?.databaseStatistics()

    /** Unpins every song kept on the device and deletes its download; they stream again when played. Returns how many there were. */
    suspend fun removeAllKept(): Int {
        val kept = db.songsQueries.allSongs().executeAsList().filter { it.pinned }
        if (kept.isEmpty()) return 0
        library.setPinned(kept.map { it.unique_id }, false)
        val main = client
        for (s in kept.filter { it.cached_bytes > 0 }) {
            val c = botOwnerOf(s.remote_id)?.let { botPool.clientOf(it) } ?: main ?: continue
            if (deleteSongFile(c, s)) driver.execute(null, "UPDATE songs SET cached_bytes = 0 WHERE unique_id = ?", 1) { bindString(0, s.unique_id) }
        }
        library.invalidate()
        activityLog("Storage", "Removed ${kept.size} kept songs")
        return kept.size
    }

    /** The cache limit is one total shared by every Telegram store: the main bot, the account and each extra bot. */
    private fun storeShare(): Long = library.cacheLimit() / (2 + botPool.bots.value.size)

    /** The account's own downloads and the extra bots' are outside the song cache, so each is held to its share through TDLib's optimizer. */
    /**
     * [full] (once per start) also opens the account session to trim it, deletes main-bot orphans (one Telegram call per cached
     * song) and old unfinished downloads. The 10-minute rounds only trim sessions already open: no network, no login.
     */
    private suspend fun trimOtherStores(full: Boolean) {
        val share = storeShare()
        fun report(name: String, r: Result<JsonObject?>) = activityLog("Storage", "Trim $name to ${share / (1L shl 20)} MB: " + r.fold(
            { it?.let { s -> "deleted ${s.long("count") ?: 0} files, ${(s.long("size") ?: 0) / (1L shl 20)} MB" } ?: "not connected" },
            { "failed: ${it.message}" }))
        report("account", runCatching { account.trimDownloads(share, open = full) })
        for (b in botPool.bots.value) report("bot ${b.id}", runCatching { botPool.clientOf(b.id)?.call(optimizeRequest(share), 300.seconds) })
        if (!full) return
        runCatching { pruneMainOrphans() }.onFailure { activityLog("Storage", "Main bot orphan cleanup failed: ${it.message}") }
        // TDLib's optimizer skips unfinished downloads, so the account's and extra bots' `temp` files older than a day go here.
        // They download again when played.
        val dirs = listOf("user_td_files") + botPool.bots.value.map { "td_extra_files_${it.id}" }
        val cutoff = clockMs() - 24 * 3_600_000L
        var count = 0
        var bytes = 0L
        for (d in dirs) for (p in listFiles("$songDir/$d/temp")) {
            val f = java.io.File(p)
            if (f.lastModified() > cutoff) continue
            bytes += f.length(); deleteFile(p); count++
        }
        activityLog("Storage", "Unfinished downloads older than a day: deleted $count files, ${bytes / (1L shl 20)} MB")
    }

    /**
     * The main bot's audio that no cached or pinned song points to (songs removed, merged, filed, or reset by an old Clear cache)
     * is deleted from disk. TDLib's optimizer cannot do this without also taking pinned songs. Files touched in the last
     * 30 minutes are left alone, so nothing playing or downloading is touched.
     */
    private suspend fun pruneMainOrphans() {
        val c = client ?: return
        val keep = HashSet<String>()
        for (s in library.cachedSongs()) {
            val msg = c.call(request("getMessage") { put("chat_id", s.chat_id); put("message_id", s.message_id) })
            // One unreadable song would make its file look orphaned, so give up instead of guessing.
            val path = fileOfMessage(msg)?.obj("local")?.str("path") ?: return
            if (path.isNotEmpty()) keep += path.replace('\\', '/')
        }
        val cutoff = clockMs() - 30 * 60_000L
        var count = 0
        var bytes = 0L
        for (dir in listOf("music", "temp")) {
            for (p in listFiles("${platform.dataDir}/td_files/$dir")) {
                val f = java.io.File(p)
                if (p.replace('\\', '/') in keep || f.lastModified() > cutoff) continue
                val size = f.length()
                deleteFile(p)
                count++; bytes += size
            }
        }
        activityLog("Storage", "Main bot: deleted $count files no song uses, ${bytes / (1L shl 20)} MB (kept ${keep.size})")
    }

    /**
     * Each extra bot's audio that no pinned song of that bot points to is deleted from disk, files touched in the last 30 minutes
     * excepted. A bot with pinned songs it cannot read now is skipped, so a kept song is never taken for an orphan.
     */
    private suspend fun pruneExtraOrphans() {
        val pinned = db.songsQueries.allSongs().executeAsList().filter { it.pinned }
        val cutoff = clockMs() - 30 * 60_000L
        for (b in botPool.bots.value) {
            val bc = botPool.clientOf(b.id)
            val mine = pinned.filter { botOwnerOf(it.remote_id) == b.id }
            val keep = HashSet<String>()
            if (mine.isNotEmpty()) {
                if (bc == null) continue
                var ok = true
                for (s in mine) {
                    val msg = runCatching { bc.call(request("getMessage") { put("chat_id", s.chat_id); put("message_id", s.message_id) }) }.getOrNull()
                    val path = msg?.let(::fileOfMessage)?.obj("local")?.str("path")
                    if (path == null) { ok = false; break }
                    if (path.isNotEmpty()) keep += path.replace('\\', '/')
                }
                if (!ok) continue
            }
            var count = 0
            var bytes = 0L
            for (dir in listOf("music", "documents", "temp")) {
                for (p in listFiles("$songDir/td_extra_files_${b.id}/$dir")) {
                    val f = java.io.File(p)
                    if (p.replace('\\', '/') in keep || f.lastModified() > cutoff || f.name == ".nomedia") continue
                    val size = f.length()
                    deleteFile(p)
                    count++; bytes += size
                }
            }
            if (count > 0) activityLog("Storage", "Bot ${b.id}: deleted $count files no kept song uses, ${bytes / (1L shl 20)} MB")
        }
    }

    /** TDLib's storage optimizer for audio and documents (half-finished ones in `temp` included): keeps at most [size] bytes (0 deletes them all). */
    private fun optimizeRequest(size: Long) = request("optimizeStorage") {
        put("size", size)
        put("ttl", -1)
        put("count", -1)
        put("immunity_delay", if (size == 0L) 0 else 600)
        put("file_types", buildJsonArray {
            for (t in listOf("fileTypeAudio", "fileTypeDocument")) add(buildJsonObject { put("@type", t) })
        })
        put("chat_ids", buildJsonArray { })
        put("exclude_chat_ids", buildJsonArray { })
        put("return_deleted_file_statistics", true)
        put("chat_limit", 0)
    }

    /** Pins or unpins songs; pinned songs download in full and are never evicted. */
    fun setPinned(uniqueIds: Collection<String>, pinned: Boolean) {
        library.setPinned(uniqueIds, pinned)
        if (pinned) scope.launch { downloadPins() }
    }

    /** Starts a full download for every pinned song that is not complete yet. Safe to call again. */
    suspend fun downloadPins() {
        val main = client ?: return
        for (s in library.incompletePins().filter { !isLocalSong(it) }) {
            runCatching {
                // A song only an extra bot can read is fetched by that bot.
                val c = botOwnerOf(s.remote_id)?.let { botPool.clientOf(it) } ?: main
                val msg = c.call(request("getMessage") { put("chat_id", s.chat_id); put("message_id", s.message_id) })
                val fileId = fileOfMessage(msg)?.long("id")?.toInt()
                if (fileId != null && fileId != 0) {
                    c.call(request("downloadFile") {
                        put("file_id", fileId); put("priority", 1); put("offset", 0); put("limit", 0); put("synchronous", false)
                    })
                }
            }
        }
    }

    private fun onFileUpdate(c: TdClient, file: kotlinx.serialization.json.JsonObject) {
        resolver.onFileUpdate(c, file)
        val uid = file.obj("remote")?.str("unique_id")?.takeIf { it.isNotEmpty() } ?: return
        val local = file.obj("local") ?: return
        val downloaded = local.long("downloaded_size") ?: return
        val completed = (local["is_downloading_completed"] as? JsonPrimitive)?.booleanOrNull == true
        countDownload(uid, downloaded)
        if (completed) {
            local.str("path")?.takeIf { it.isNotEmpty() }?.let { path ->
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    embeddedTags.apply(uid, path)
                    // A song played from an indexed chat: its own tags and full cover replace the post's names and tiny thumbnail.
                    if (indexPreviewLazy.isInitialized()) {
                        val len = fileLength(path)
                        if (len > 0) indexPreview.fromFile(uid, path, len) { off, n -> readRange(path, off, n) }?.let { playback.refreshQueued(it) }
                    }
                }
                audioFeatures.onDownloaded(uid, path)
            }
        }
        synchronized(cachePending) {
            cachePending[uid] = downloaded to completed
            if (cacheFlushJob?.isActive != true) {
                cacheFlushJob = scope.launch {
                    delay(3.seconds)
                    flushCache(c)
                }
            }
        }
    }

    private suspend fun flushCache(c: TdClient) {
        while (true) {
            val batch = synchronized(cachePending) {
                if (cachePending.isEmpty()) return
                HashMap(cachePending).also { cachePending.clear() }
            }
            for ((k, entry) in batch) {
                runCatching { library.setCachedBytes(k, entry.first, notify = entry.second) }
            }
            // Looking for songs to evict reads the whole cache, so it runs at most once a minute.
            val now = clockMs()
            if (now - lastEvict < 60_000L) continue
            lastEvict = now
            val limit = storeShare()
            val rows = library.cachedSongs().filter { !it.pinned }.sortedBy { it.last_played_at ?: 0L }
            var total = rows.sumOf { it.cached_bytes }
            val protected = resolver.activeIds() + batch.keys
            for (s in rows) {
                if (total <= limit) break
                if (s.unique_id in protected) continue
                if (deleteSongFile(c, s)) {
                    library.setCachedBytes(s.unique_id, 0L, notify = true)
                    total -= s.cached_bytes
                }
            }
        }
    }

    /**
     * Downloads [s] in full with the bot that can read it and runs [use] on the file. The download is deleted afterwards unless
     * the song is pinned or was already cached. Null when no bot is connected or the post holds no song. PC sound matching uses it.
     */
    suspend fun <T> withSongFile(s: io.max.paperplay.core.library.Song, use: suspend (String) -> T): T? {
        if (resolver.isOnDevice(s)) return use(if (isLocalSong(s)) localSongPath(s) else localFolders.fileFor(s)!!)
        val main = client ?: return null
        val c = botOwnerOf(s.remote_id)?.let { botPool.clientOf(it) } ?: main
        val msg = c.call(request("getMessage") { put("chat_id", s.chat_id); put("message_id", s.message_id) })
        val fileId = fileOfMessage(msg)?.long("id")?.toInt()?.takeIf { it != 0 } ?: return null
        val f = c.call(request("downloadFile") {
            put("file_id", fileId); put("priority", 1); put("offset", 0); put("limit", 0); put("synchronous", true)
        }, kotlin.time.Duration.parse("30m"))
        val path = f.obj("local")?.str("path")?.takeIf { it.isNotEmpty() } ?: return null
        try {
            return use(path)
        } finally {
            if (!s.pinned && s.cached_bytes == 0L) runCatching { c.call(request("deleteFile") { put("file_id", fileId) }) }
        }
    }

    /** Deletes the main bot's downloaded file of [s]. False when it could not be found or deleted. */
    private suspend fun deleteSongFile(c: TdClient, s: io.max.paperplay.core.library.Song): Boolean = runCatching {
        val msg = c.call(request("getMessage") { put("chat_id", s.chat_id); put("message_id", s.message_id) })
        val fileId = fileOfMessage(msg)?.long("id")?.toInt()
        if (fileId != null && fileId != 0) {
            c.call(request("deleteFile") { put("file_id", fileId) })
            true
        } else false
    }.getOrDefault(false)

    private val mainSwap = kotlinx.coroutines.sync.Mutex()

    /**
     * Makes extra bot [id] the main bot and the main bot an extra one, without logging either in again: their TDLib folders (session and
     * downloaded songs) trade places, and so do the owner marks on the songs (the main bot's songs carry a plain file id, an extra bot's
     * a `bot:<id>:` prefix), so every song keeps playing through the bot that can read it. Returns a problem in plain words, or null.
     */
    suspend fun makeMainBot(id: Long): String? = mainSwap.withLock {
        val newToken = botPool.tokens().firstOrNull { io.max.paperplay.core.telegram.BotPool.botId(it) == id } ?: return@withLock "That bot is not added on this device"
        val oldToken = platform.secrets.get(Keys.BOT_TOKEN) ?: return@withLock "There is no main bot yet"
        val oldId = io.max.paperplay.core.telegram.BotPool.botId(oldToken) ?: return@withLock "The main bot's token is not readable"
        disconnect()
        botPool.stopAll()
        // Both sessions are closed now. Folders trade places through a temporary name; a missing one simply moves.
        fun swap(a: String, b: String) {
            val tmp = "$a.swap"
            val hasA = io.max.paperplay.core.backup.Fs.exists(a)
            val hasB = io.max.paperplay.core.backup.Fs.exists(b)
            if (hasA) io.max.paperplay.core.backup.Fs.rename(a, tmp)
            if (hasB) io.max.paperplay.core.backup.Fs.rename(b, a)
            if (hasA) io.max.paperplay.core.backup.Fs.rename(tmp, b)
        }
        try {
            swap("${platform.dataDir}/td", "${platform.dataDir}/td_extra_$id")
            swap("$songDir/td_files", "$songDir/td_extra_files_$id")
        } catch (e: Exception) {
            activityLog("Bots", "Could not swap the bots' folders: ${e.message}")
            botPool.swapWithMain(-1, oldToken) // restarts the extra bots unchanged
            connect()
            return@withLock "Could not swap the bots: ${e.message}"
        }
        platform.secrets.put(Keys.BOT_TOKEN, newToken)
        library.batch(soft = false) { swapMainOwner(driver, id, oldId) }
        botPool.swapWithMain(id, oldToken)
        connect()
        scope.launch { repeat(30) { if (runCatching { botPool.loadMainProfile() }.getOrDefault(false)) return@launch; kotlinx.coroutines.delay(2000) } }
        activityLog("Bots", "Bot $id is the main bot now; the previous main bot ($oldId) is an extra bot")
        null
    }

    /** Disconnects and forgets the main bot's credentials, so setup shows again. The account, extra bots, library and prefs stay. */
    suspend fun logOutBot() {
        disconnect()
        platform.settings.put(Keys.API_ID, "")
        platform.settings.put(Keys.API_HASH, "")
        platform.secrets.remove(Keys.BOT_TOKEN)
    }

    /** Logs the account out. Nothing happens when no account is logged in. */
    suspend fun logOutAccount() {
        if (!account.loggedIn.value) return
        account.logOut()
        // The next login may be another account with its own saved index.
        library.setPref("cloud_restored", "0")
    }

    /** Logs the account out if there is one, then forgets the main bot. */
    suspend fun logOutAll() {
        logOutAccount()
        logOutBot()
    }

    /**
     * A clean start: logs the account out (so Telegram ends that session), shuts everything down and deletes all data
     * this device holds. The services are dead afterwards; the caller builds new ones.
     */
    suspend fun eraseEverything() {
        if (account.loggedIn.value) account.logOut()
        shutdown()
        if (songDir != platform.dataDir) deleteSongStores(songDir)
        platform.deleteAllData()
    }

    /** Disconnects; the session stays on disk, so [connect] logs in again without a code. */
    suspend fun disconnect() {
        // Its loops and collectors belong to this login; the next one starts its own.
        connectJob?.cancel()
        connectJob = null
        val c = client ?: return
        client = null
        resolver.retain(emptyList())
        c.shutdown()
        _auth.value = ""
    }
}

/** The song stores under [root]: the main bot's, the account's and each extra bot's download folders. Nothing else there is touched. */
fun songStoreFolders(root: String): List<java.io.File> = java.io.File(root).listFiles().orEmpty()
    .filter { it.isDirectory && (it.name == "td_files" || it.name == "user_td_files" || it.name.startsWith("td_extra_files_")) }

/** Offline mode on this device (Platform.settings): "true" or not set. */
private const val OFFLINE_KEY = "offline_mode"

/** "Just play my files" on this device (Platform.settings): "true" or not set. */
private const val FILES_ONLY_KEY = "files_only"
private const val HIDE_REPEATS_KEY = "hide_repeats"

/** Song store folders of places left behind, one per line, deleted at the next start (Platform.settings). */
private const val OLD_SONG_DIRS = "song_dir_old"

private fun deleteSongStores(root: String) = songStoreFolders(root).forEach { it.deleteRecursively() }

/** True once [dir] exists (or can be made) and takes files; tries for up to 10 s, as an SD card mounts a little after a restart. */
private fun waitForSongDir(dir: String): Boolean {
    val f = java.io.File(dir)
    repeat(20) {
        if ((f.isDirectory || f.mkdirs()) && f.canWrite()) return true
        Thread.sleep(500)
    }
    return false
}
