package io.max.paperplay.core.recs

import io.max.paperplay.core.db.LibraryDatabase
import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.core.library.Song
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MixHoldoutCliTest {
    private val day = 86_400_000L
    private val nowMs = 1_000L * day

    private fun song(i: Int): Song = Song(
        1L, i.toLong(), "u$i", "r$i", "Title $i", "Artist ${i % 15}", "Album $i", 210L, 5_000_000L,
        "audio/flac", "u$i.flac", nowMs - 20 * day, null, null, null, "Electronic", 2022L, null,
        i < 12, false, false, 1L, null, 0L, null, false, 0L, 0L, 0L, false, 0L, 4L, 0L,
        null, null, null, null,
    )

    @Test
    fun evaluatesTempSqliteReadOnlyWithoutModifyingFile() {
        val temp = Files.createTempFile("paperplay-holdout-test-", ".sqlite")
        try {
            val driver = libraryDriver(temp.toAbsolutePath().toString())
            try {
                val db = LibraryDatabase(driver)
                val rnd = Random(42)
                for (i in 0 until 60) db.songsQueries.insertSong(song(i))
                driver.execute(
                    null,
                    "CREATE TABLE IF NOT EXISTS audio_features (unique_id TEXT NOT NULL PRIMARY KEY, version INTEGER NOT NULL, v TEXT, measured_at INTEGER NOT NULL)",
                    0,
                )
                for (i in 0 until 60) {
                    val vec = FloatArray(45) { ((i % 3) - 1f) * 1.5f + (rnd.nextFloat() - 0.5f) * 0.3f }
                    vec[14] = 90f + (i % 3) * 20f
                    driver.execute(null, "INSERT INTO audio_features (unique_id, version, v, measured_at) VALUES (?, 1, ?, ?)", 3) {
                        bindString(0, "u$i"); bindString(1, AudioFeatureStore.encode(vec)); bindLong(2, nowMs)
                    }
                }
                val log = PlayEventLog(driver)
                for (e in 0 until 80) {
                    val idx = rnd.nextInt(60)
                    val finish = idx % 3 == 0 || rnd.nextDouble() < 0.35
                    log.record("u$idx", nowMs - (80 - e) * 3_600_000L, if (finish) 200_000L else 8_000L, 210_000L)
                }
            } finally {
                driver.close()
            }

            val beforeBytes = Files.readAllBytes(temp)
            val report = MixHoldoutCli.evaluateSqliteReadOnly(temp.toAbsolutePath().toString())
            val afterBytes = Files.readAllBytes(temp)
            assertEquals(beforeBytes.size, afterBytes.size, "read-only evaluation must not resize SQLite file")
            assertTrue(beforeBytes.contentEquals(afterBytes), "read-only evaluation must not modify SQLite file")

            val formatted = MixHoldoutCli.formatReport(report)
            assertTrue(formatted.contains("New Daily Mixes"))
            assertTrue(formatted.contains("Old (Legacy)"))
            assertTrue(formatted.contains("Random Baseline"))
            assertEquals(60, report.songCount)
            assertEquals(60, report.vectorCount)
            assertEquals(80, report.eventCount)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
