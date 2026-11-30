package io.max.paperplay.core.recs

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver

/** Local hour (0-23) of [epochMs] in the device's time zone. */
expect fun localHourOf(epochMs: Long): Int

/** Local timezone offset in milliseconds from UTC at [epochMs]. */
expect fun localTimezoneOffsetMs(epochMs: Long): Long

/** One time a song stopped playing: how much of it was heard, at what hour, and what played just before it. */
class PlayEvent(val uid: String, val at: Long, val hour: Int, val heardMs: Long, val durMs: Long, val prev: String?)

/**
 * Every listen, kept in its own table (runtime-created, so the schema shared with the Flutter app stays as it is).
 * The counters on songs only say played or skipped; recommendations also need how early a skip came and which song led to which.
 */
class PlayEventLog(private val driver: SqlDriver) {
    private var last: Pair<String, Long>? = null

    init {
        driver.execute(
            null,
            "CREATE TABLE IF NOT EXISTS play_events (id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL, at INTEGER NOT NULL, " +
                "hour INTEGER NOT NULL, heard_ms INTEGER NOT NULL, dur_ms INTEGER NOT NULL, prev_uid TEXT)",
            0,
        )
        driver.execute(
            null,
            "CREATE INDEX IF NOT EXISTS idx_play_events_at_heard ON play_events(at, heard_ms, uid)",
            0,
        )
    }

    /** Logs that [uid] stopped at [at] after [heardMs] of [durMs]. The song before counts as its lead-in when it ended within 15 minutes. */
    @Synchronized
    fun record(uid: String, at: Long, heardMs: Long, durMs: Long) {
        val prev = last?.takeIf { at - it.second in 0..15 * 60_000L && it.first != uid }?.first
        last = uid to at
        driver.execute(null, "INSERT INTO play_events (uid, at, hour, heard_ms, dur_ms, prev_uid) VALUES (?, ?, ?, ?, ?, ?)", 6) {
            bindString(0, uid); bindLong(1, at); bindLong(2, localHourOf(at).toLong()); bindLong(3, heardMs); bindLong(4, durMs); bindString(5, prev)
        }
    }

    /** "Does not fit" from a mix page: logged as a listen of nothing, which the recommender treats as an instant skip and mixes leave out. */
    fun reject(uid: String, at: Long, durMs: Long) {
        driver.execute(null, "INSERT INTO play_events (uid, at, hour, heard_ms, dur_ms, prev_uid) VALUES (?, ?, ?, 0, ?, NULL)", 4) {
            bindString(0, uid); bindLong(1, at); bindLong(2, localHourOf(at).toLong()); bindLong(3, durMs)
        }
    }

    fun unreject(uid: String) {
        driver.execute(null, "DELETE FROM play_events WHERE uid = ? AND heard_ms = 0", 1) { bindString(0, uid) }
    }

    /**
     * Soft "not now" dismiss from Smart Shuffle: logged with [DISMISS_HEARD_MS] (> 0 so Daily Mixes / autoplay
     * do not permanently exclude it, and < 30 s so the recommender treats it as a strong negative listen that
     * decays naturally over time). Returns the inserted row id for exact undo.
     */
    @Synchronized
    fun dismiss(uid: String, at: Long, durMs: Long): Long {
        driver.execute(null, "INSERT INTO play_events (uid, at, hour, heard_ms, dur_ms, prev_uid) VALUES (?, ?, ?, ?, ?, NULL)", 5) {
            bindString(0, uid); bindLong(1, at); bindLong(2, localHourOf(at).toLong()); bindLong(3, DISMISS_HEARD_MS); bindLong(4, durMs)
        }
        return driver.executeQuery(null, "SELECT last_insert_rowid()", { c ->
            QueryResult.Value(if (c.next().value) c.getLong(0) ?: 0L else 0L)
        }, 0).value
    }

    /** Undoes a previous [dismiss] by its exact row id. */
    @Synchronized
    fun undismiss(eventId: Long) {
        if (eventId <= 0L) return
        driver.execute(null, "DELETE FROM play_events WHERE id = ? AND heard_ms = ?", 2) {
            bindLong(0, eventId); bindLong(1, DISMISS_HEARD_MS)
        }
    }

    companion object {
        const val DISMISS_HEARD_MS = 1L
    }

    /** Forgets every listen (Settings, forget what was learned). */
    fun clear() {
        driver.execute(null, "DELETE FROM play_events", 0)
        last = null
    }

    fun count(): Long = driver.executeQuery(null, "SELECT COUNT(*) FROM play_events", { c ->
        QueryResult.Value(if (c.next().value) c.getLong(0) ?: 0L else 0L)
    }, 0).value

    /** Permanently rejected song ids ("Does not fit" / "Never in mixes", logged with heard_ms = 0), newest first. */
    fun rejectedIds(): List<Pair<String, Long>> = driver.executeQuery(
        null,
        "SELECT uid, MAX(at) FROM play_events WHERE heard_ms = 0 GROUP BY uid ORDER BY MAX(at) DESC",
        { c ->
            val out = ArrayList<Pair<String, Long>>()
            while (c.next().value) {
                val uid = c.getString(0) ?: continue
                val at = c.getLong(1) ?: 0L
                out += uid to at
            }
            QueryResult.Value(out)
        },
        0,
    ).value

    /**
     * Songs with at least [minCount] counted listens (>= [minHeardMs]) since [sinceMs], ordered by play count
     * descending and then most recent listen. Runs as one SQLite aggregate query; private-session listens are
     * never logged so they never count.
     */
    fun onRepeat(
        sinceMs: Long,
        minHeardMs: Long = 30_000L,
        minCount: Int = 2,
        limit: Int = 100,
    ): List<Pair<String, Int>> = driver.executeQuery(
        null,
        "SELECT uid, COUNT(*) AS cnt, MAX(at) AS last_at FROM play_events WHERE at >= ? AND heard_ms >= ? GROUP BY uid HAVING cnt >= ? ORDER BY cnt DESC, last_at DESC LIMIT ?",
        { c ->
            val out = ArrayList<Pair<String, Int>>()
            while (c.next().value) {
                val uid = c.getString(0) ?: continue
                val cnt = (c.getLong(1) ?: 0L).toInt()
                out += uid to cnt
            }
            QueryResult.Value(out)
        },
        4,
    ) {
        bindLong(0, sinceMs)
        bindLong(1, minHeardMs)
        bindLong(2, minCount.toLong())
        bindLong(3, limit.toLong())
    }.value

    /** All events, oldest first. */
    fun all(): List<PlayEvent> = driver.executeQuery(null, "SELECT uid, at, hour, heard_ms, dur_ms, prev_uid FROM play_events ORDER BY at, id", { c ->
        val out = ArrayList<PlayEvent>()
        while (c.next().value) {
            out += PlayEvent(c.getString(0)!!, c.getLong(1)!!, c.getLong(2)!!.toInt(), c.getLong(3)!!, c.getLong(4)!!, c.getString(5))
        }
        QueryResult.Value(out)
    }, 0).value
}
