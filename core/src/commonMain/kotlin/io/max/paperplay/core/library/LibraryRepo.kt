package io.max.paperplay.core.library

import io.max.paperplay.core.db.LibraryDatabase

/**
 * A long list is read through several cursor windows; a delete between two of them shifts the rows and Android's cursor then
 * fails with a null (it crashed the app while songs were being deleted). One transaction keeps the rows still while
 * they are read, and a read that still fails is tried again.
 */
fun <T> LibraryDatabase.stableRead(read: () -> T): T {
    var failure: RuntimeException? = null
    repeat(3) {
        try {
            return transactionWithResult { read() }
        } catch (e: NullPointerException) {
            failure = e
        } catch (e: IllegalStateException) {
            failure = e
        }
    }
    throw failure!!
}

/** The whole library, read safely while other threads delete; never read it with `allSongs().executeAsList()` directly. */
fun LibraryDatabase.allSongsNow(): List<Song> = stableRead { songsQueries.allSongs().executeAsList() }

/** Multi-statement operations of Drift's AppDb, as transactions. Streams (`watch*`) are not ported. */
class LibraryRepo(val db: LibraryDatabase, private val clock: () -> Long) {
    private val songs get() = db.songsQueries
    private val lists get() = db.playlistsQueries
    private val misc get() = db.miscQueries

    fun createPlaylist(name: String, sourceUrl: String? = null): Long = db.transactionWithResult {
        lists.insertPlaylist(name, newUuid(), clock(), sourceUrl)
        lists.lastInsertRowId().executeAsOne()
    }

    fun deletePlaylist(id: Long) {
        val prev = lists.playlist(id).executeAsOneOrNull()?.modified_at ?: 0
        lists.markPlaylistDeleted(laterStamp(clock(), prev), id)
    }

    fun addToPlaylist(id: Long, s: Song) = db.transaction {
        val now = clock()
        lists.reviveEntry(now, id, s.chat_id, s.message_id)
        lists.insertEntry(id, s.chat_id, s.message_id, now)
    }

    /** Puts the live entries of [id] in the order of [songs] (first = top); others keep their place after them. */
    fun setPlaylistOrder(id: Long, songs: List<Song>) = db.transaction {
        songs.forEachIndexed { i, s -> lists.setEntryPosition((i + 1).toLong(), id, s.chat_id, s.message_id) }
    }

    fun removeFromPlaylist(id: Long, s: Song) = lists.removeEntry(clock(), id, s.chat_id, s.message_id)

    /** Settings that [holdPref] took and [flushPrefs] has not written yet. */
    private val heldPrefs = LinkedHashMap<String, String>()
    private val flushLock = Any()

    /** Takes a setting without touching the database: [pref] gives it back at once, [flushPrefs] writes it. For callers that must not wait for another writer. */
    fun holdPref(key: String, value: String) {
        synchronized(heldPrefs) { heldPrefs[key] = value }
        logPref(key, value)
    }

    fun flushPrefs() = synchronized(flushLock) {
        while (true) {
            val (k, v) = synchronized(heldPrefs) { heldPrefs.entries.firstOrNull()?.let { it.key to it.value } } ?: break
            misc.setPref(k, v)
            // Changed meanwhile: it stays and is written again. Removed only after the write, so a reader always finds it in one of the two.
            synchronized(heldPrefs) { if (heldPrefs[k] == v) heldPrefs.remove(k) }
        }
    }

    fun setPref(key: String, value: String) {
        synchronized(heldPrefs) { if (key in heldPrefs) heldPrefs[key] = value }
        misc.setPref(key, value)
        logPref(key, value)
    }

    private fun logPref(key: String, value: String) {
        // Every setting change is an event; secrets are never written and long values are cut.
        val secret = listOf("token", "secret", "password", "hash", "key", "auth").any { key.contains(it, ignoreCase = true) }
        io.max.paperplay.player.PlayLog.log("pref", "$key = " + if (secret) "<hidden>" else value.replace('\n', ' ').take(80) + if (value.length > 80) "... (${value.length} chars)" else "")
    }
    fun pref(key: String): String? = synchronized(heldPrefs) { heldPrefs[key] } ?: misc.pref(key).executeAsOneOrNull()

    fun cacheLimit(): Long = pref("cache_limit")?.toLongOrNull() ?: DEFAULT_CACHE_LIMIT

    /**
     * First thing in a transaction that reads before it writes. On the desktop such a transaction starts as a reader, and when another
     * thread writes before its own first write, SQLite refuses it at once ("database is locked") without waiting. A write that changes
     * nothing takes the lock first, and that one waits its turn.
     */
    fun lockForWrite() = misc.advanceScanned(0, Long.MIN_VALUE)

    fun addListen(origin: String, day: String, key: String, ms: Long, plays: Long) = db.transaction {
        misc.addListenUpdate(ms, plays, origin, day, key)
        misc.insertListen(origin, day, key, ms, plays)
    }

    /** Rows from another device as (origin, day, key, ms, plays); the larger value wins. */
    fun mergeListen(rows: List<List<Any>>, self: String) = db.transaction {
        for (r in rows) {
            val origin = r[0] as String
            if (origin == self) continue
            val ms = (r[3] as Number).toLong()
            val plays = (r[4] as Number).toLong()
            misc.mergeListenUpdate(ms, plays, origin, r[1] as String, r[2] as String)
            misc.insertListen(origin, r[1] as String, r[2] as String, ms, plays)
        }
    }

    fun countPlay(s: Song, finished: Boolean) =
        if (finished) songs.countFinished(s.chat_id, s.message_id) else songs.countSkipped(s.chat_id, s.message_id)

    fun prepareOlderRows() = db.transaction {
        songs.prepareTagsAt()
        songs.prepareFavoriteAt()
        for (p in lists.emptyUuidPlaylists().executeAsList()) lists.setPlaylistUuid(legacyPlaylistUuid(p.id, p.name), p.id)
    }

    fun clearLearnedRows() = db.transaction {
        songs.clearLearnedSongs()
        misc.clearMoodVotes()
    }

    /** Milliseconds listened per day, from [fromDay] on. */
    fun listenPerDay(fromDay: String = "0000-00-00"): Map<String, Long> =
        misc.listenPerDay(fromDay).executeAsList().associate { it.day to (it.ms ?: 0L) }

    /** Milliseconds and play counts per day, from [fromDay] on. */
    fun listenPerDayStats(fromDay: String = "0000-00-00"): Map<String, Pair<Long, Long>> =
        misc.listenPerDayStats(fromDay).executeAsList().associate { it.day to ((it.ms ?: 0L) to (it.plays ?: 0L)) }

    fun listenTotals(fromDay: String = "0000-00-00"): List<ListenTotal> =
        misc.listenTotals(fromDay).executeAsList().map { ListenTotal(it.k, it.ms ?: 0, it.plays ?: 0, it.title, it.artist) }

    /**
     * Saves a song the bot has seen. An existing row only refreshes its remote id and topic; a repeat of a
     * file listed under another post is remembered as a copy. True only when a new song was created.
     */
    /** True when the library lists this post. An extra bot reading at the same time as the main bot leaves the main bot's new songs to it. */
    fun hasPost(chatId: Long, messageId: Long): Boolean = songs.song(chatId, messageId).executeAsOneOrNull() != null

    fun upsertBotSong(s: Song): Boolean = db.transactionWithResult {
        lockForWrite()
        if (songs.song(s.chat_id, s.message_id).executeAsOneOrNull() != null) {
            songs.refreshPost(s.remote_id, s.topic_id, s.chat_id, s.message_id)
            return@transactionWithResult false
        }
        val same = songs.songByUniqueId(s.unique_id).executeAsOneOrNull()
        if (same == null) {
            songs.insertSong(s)
            return@transactionWithResult true
        }
        // A library-only entry (played through the account) whose file has now been posted by a bot: the entry moves to that post.
        if (same.remote_id == io.max.paperplay.core.app.ACCOUNT_REMOTE && s.remote_id != io.max.paperplay.core.app.ACCOUNT_REMOTE) {
            songs.repointPost(s.chat_id, s.message_id, s.remote_id, s.topic_id, same.chat_id, same.message_id)
            moveEntries(same.chat_id, same.message_id, s.chat_id, s.message_id, keepOrder = true)
            return@transactionWithResult false
        }
        misc.insertPostCopy(PostCopy(s.chat_id, s.message_id, s.unique_id, s.file_name, s.size, s.topic_id, s.date))
        false
    }

    /** A post is gone. If it was the listed one and a copy remains, the copy takes its place. */
    fun removePost(chatId: Long, messageId: Long, preferChat: Long? = null) = db.transaction {
        misc.deletePostCopy(chatId, messageId)
        val row = songs.song(chatId, messageId).executeAsOneOrNull() ?: return@transaction
        val copies = misc.postCopiesOf(row.unique_id).executeAsList()
        val copy = copies.firstOrNull { it.chat_id == preferChat } ?: copies.firstOrNull()
        if (copy == null) {
            // Logged with its caller so a song that vanishes from the library can be traced.
            io.max.paperplay.player.PlayLog.log("library", "song removed: ${row.title} ($chatId/$messageId) by " + Throwable().stackTraceToString().lines().map { it.trim().removePrefix("at ") }.filter { it.startsWith("io.max.paperplay") && !it.contains("LibraryRepo.removePost") && !it.contains("\$") }.take(4).joinToString(" < "))
            songs.deleteSong(chatId, messageId)
            return@transaction
        }
        misc.deletePostCopy(copy.chat_id, copy.message_id)
        songs.repointPost(copy.chat_id, copy.message_id, null, copy.topic_id, chatId, messageId)
        moveEntries(chatId, messageId, copy.chat_id, copy.message_id)
    }

    /** Forgets a channel; songs only in it go with it. Returns how many songs went. */
    fun removeChat(chatId: Long, preferChat: Long? = null): Int = db.transactionWithResult {
        misc.deletePostCopiesOfChat(chatId)
        var gone = 0
        for (s in songs.songsInChat(chatId).executeAsList()) {
            if (misc.postCopiesOf(s.unique_id).executeAsList().isEmpty()) gone++
            removePost(chatId, s.message_id, preferChat)
        }
        misc.deleteTopicsOfChat(chatId)
        misc.deleteChat(chatId)
        gone
    }

    /** The file was posted again as [messageId]; its one row carries on under the new post. */
    fun movePostTo(s: Song, messageId: Long, remoteId: String, topicId: Long) = db.transaction {
        misc.deletePostCopy(s.chat_id, messageId)
        songs.repointPost(s.chat_id, messageId, remoteId, topicId, s.chat_id, s.message_id)
        misc.moveMoodVotes(s.chat_id, messageId, s.chat_id, s.message_id)
        moveEntries(s.chat_id, s.message_id, s.chat_id, messageId, keepOrder = true)
    }

    /** Lists [s] under its new post in another chat; the old post becomes a repeat of the file. */
    fun listAtCopy(s: Song, chatId: Long, messageId: Long, remoteId: String, topicId: Long?) = db.transaction {
        misc.deletePostCopy(chatId, messageId)
        misc.insertPostCopy(PostCopy(s.chat_id, s.message_id, s.unique_id, s.file_name, s.size, s.topic_id, s.date))
        songs.repointPost(chatId, messageId, remoteId, topicId, s.chat_id, s.message_id)
        misc.moveMoodVotes(chatId, messageId, s.chat_id, s.message_id)
        moveEntries(s.chat_id, s.message_id, chatId, messageId, keepOrder = true)
    }

    /** Hands [from]'s playlist entries and favorite to [to], before [from] is deleted. */
    fun moveReferences(from: Song, to: Song) = db.transaction {
        lockForWrite()
        moveEntries(from.chat_id, from.message_id, to.chat_id, to.message_id)
        if (from.favorite && !to.favorite) songs.setFavorite(true, clock(), to.chat_id, to.message_id)
    }

    private fun moveEntries(fromChat: Long, fromMessage: Long, toChat: Long, toMessage: Long, keepOrder: Boolean = false) {
        val now = clock()
        for (e in lists.entriesOf(fromChat, fromMessage).executeAsList()) {
            val addedAt = if (keepOrder || e.added_at > now) e.added_at else now
            lists.reviveEntry(addedAt, e.playlist_id, toChat, toMessage)
            lists.insertEntry(e.playlist_id, toChat, toMessage, addedAt)
            lists.setEntryPosition(e.position, e.playlist_id, toChat, toMessage)
            lists.removeEntry(now, e.playlist_id, fromChat, fromMessage)
        }
    }
}
