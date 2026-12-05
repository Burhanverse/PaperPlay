package io.max.paperplay.platform.linux

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinuxMigrationTest {
    private fun createPaths(root: File): LinuxPaths {
        val home = File(root, "home")
        return LinuxPaths.resolve(
            env = mapOf(
                "HOME" to home.absolutePath,
                "XDG_CONFIG_HOME" to File(root, "cfg").absolutePath,
                "XDG_DATA_HOME" to File(root, "data").absolutePath,
                "XDG_CACHE_HOME" to File(root, "cache").absolutePath,
                "XDG_STATE_HOME" to File(root, "state").absolutePath,
                "XDG_RUNTIME_DIR" to File(root, "run").absolutePath,
            ),
            uid = 1000L,
        )
    }

    private fun sha256(file: File): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    @Test
    fun completeMigrationCopiesVerifiesPreservesOldAndSetsOneTimeNotice() {
        val root = Files.createTempDirectory("paperplay-mig-ok").toFile()
        try {
            val paths = createPaths(root)
            val legacy = paths.legacyDataDir.apply { mkdirs() }
            val legacyThumbs = paths.legacyThumbsDir.apply { mkdirs() }

            val db = File(legacy, "library.sqlite").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5)) }
            val cover = File(legacy, "covers/c_abc.jpg").apply { parentFile.mkdirs(); writeBytes(byteArrayOf(9, 8, 7)) }
            val secret = File(legacy, "secrets/td_key.sec").apply { parentFile.mkdirs(); writeBytes("secret-key".encodeToByteArray()) }
            val tdDb = File(legacy, "td/td.binlog").apply { parentFile.mkdirs(); writeBytes(byteArrayOf(42, 43, 44)) }
            val onboarded = File(legacy, "onboarded").apply { writeText("1") }
            val startupLog = File(legacy, "startup.log").apply { writeText("log line\n") }
            val thumb = File(legacyThumbs, "thumb1.jpg").apply { writeBytes(byteArrayOf(11, 22, 33)) }

            val oldHashes = mapOf(
                db to sha256(db),
                cover to sha256(cover),
                secret to sha256(secret),
                tdDb to sha256(tdDb),
                onboarded to sha256(onboarded),
                startupLog to sha256(startupLog),
                thumb to sha256(thumb),
            )

            val outcome = LinuxMigration.migrate(paths)
            assertTrue(outcome is LinuxMigration.MigrationOutcome.Migrated, "unexpected outcome: $outcome")

            // Verify destinations and contents
            assertContentEquals(oldHashes[db], sha256(File(paths.dataDir, "library.sqlite")))
            assertContentEquals(oldHashes[cover], sha256(File(paths.coversDir, "c_abc.jpg")))
            assertContentEquals(oldHashes[secret], sha256(File(paths.secretsDir, "td_key.sec")))
            assertContentEquals(oldHashes[tdDb], sha256(File(paths.dataDir, "td/td.binlog")))
            assertContentEquals(oldHashes[onboarded], sha256(paths.onboardedMarker))
            assertContentEquals(oldHashes[startupLog], sha256(File(paths.stateDir, "startup.log")))
            assertContentEquals(oldHashes[thumb], sha256(File(paths.thumbsDir, "thumb1.jpg")))

            // Permissions on private files/dirs
            assertEquals("rw-------", PosixPermissions.modeString(File(paths.dataDir, "library.sqlite")))
            assertEquals("rw-------", PosixPermissions.modeString(File(paths.secretsDir, "td_key.sec")))
            assertEquals("rwx------", PosixPermissions.modeString(paths.secretsDir))

            // Legacy files must remain completely untouched
            for ((src, expectedHash) in oldHashes) {
                assertTrue(src.isFile, "old file missing: $src")
                assertContentEquals(expectedHash, sha256(src))
            }

            // One-time notice
            val notice = LinuxMigration.pendingNotice(paths)
            assertNotNull(notice)
            assertTrue(notice.contains(legacy.absolutePath))
            assertTrue(notice.contains("left untouched"))

            LinuxMigration.dismissNotice(paths)
            assertNull(LinuxMigration.pendingNotice(paths))

            // Repeated startup is idempotent and does not re-show notice
            val second = LinuxMigration.migrate(paths)
            assertEquals(LinuxMigration.MigrationOutcome.AlreadyMigrated, second)
            assertNull(LinuxMigration.pendingNotice(paths))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun interruptedMigrationCleansStagingAndRetriesSafely() {
        val root = Files.createTempDirectory("paperplay-mig-retry").toFile()
        try {
            val paths = createPaths(root)
            val legacy = paths.legacyDataDir.apply { mkdirs() }
            File(legacy, "library.sqlite").writeText("real-db")
            File(legacy, "secrets/td_key.sec").apply { parentFile.mkdirs(); writeText("key") }
            File(legacy, "td/td.binlog").apply { parentFile.mkdirs(); writeText("td") }

            // Simulate a previous interrupted staging directory with corrupt partial data and no marker
            val staleStaging = File(paths.dataDir, ".migration-staging/data").apply { mkdirs() }
            File(staleStaging, "library.sqlite").writeText("corrupt-partial")

            // First attempt fails mid-copy due to injected failure
            var failNow = true
            val failed = LinuxMigration.migrate(
                paths = paths,
                copyInterceptor = { src, _ ->
                    if (failNow && src.name == "td.binlog") error("simulated disk error")
                },
            )
            assertTrue(failed is LinuxMigration.MigrationOutcome.Failed)
            assertFalse(File(paths.dataDir, ".migrated-v1").exists())
            assertFalse(File(paths.dataDir, "library.sqlite").exists())
            assertFalse(File(paths.secretsDir, "td_key.sec").exists())

            // Second attempt without failure cleans stale staging and completes cleanly
            failNow = false
            val recovered = LinuxMigration.migrate(paths)
            assertTrue(recovered is LinuxMigration.MigrationOutcome.Migrated)
            assertTrue(File(paths.dataDir, ".migrated-v1").isFile)
            assertEquals("real-db", File(paths.dataDir, "library.sqlite").readText())
            assertEquals("key", File(paths.secretsDir, "td_key.sec").readText())
            assertEquals("td", File(paths.dataDir, "td/td.binlog").readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun tdlibWithoutMatchingKeyFailsAtomicallyWithoutHalfMigratedState() {
        val root = Files.createTempDirectory("paperplay-mig-tdkey").toFile()
        try {
            val paths = createPaths(root)
            val legacy = paths.legacyDataDir.apply { mkdirs() }
            File(legacy, "library.sqlite").writeText("db")
            File(legacy, "td/td.binlog").apply { parentFile.mkdirs(); writeText("td-data") }
            // secrets/ exists (bot configured) but td_key.sec is missing
            File(legacy, "secrets/bot_token.sec").apply { parentFile.mkdirs(); writeText("token") }

            val outcome = LinuxMigration.migrate(paths)
            assertTrue(outcome is LinuxMigration.MigrationOutcome.Failed)
            assertFalse(File(paths.dataDir, "td/td.binlog").exists())
            assertFalse(File(paths.dataDir, "library.sqlite").exists())
            assertFalse(File(paths.dataDir, ".migrated-v1").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun existingXdgTargetWithoutMarkerIsNotOverwritten() {
        val root = Files.createTempDirectory("paperplay-mig-existing").toFile()
        try {
            val paths = createPaths(root)
            val legacy = paths.legacyDataDir.apply { mkdirs() }
            File(legacy, "library.sqlite").writeText("old-db")

            paths.dataDir.mkdirs()
            File(paths.dataDir, "library.sqlite").writeText("new-active-db")

            val outcome = LinuxMigration.migrate(paths)
            assertTrue(outcome is LinuxMigration.MigrationOutcome.SkippedExistingTarget)
            assertEquals("new-active-db", File(paths.dataDir, "library.sqlite").readText())
            assertEquals("old-db", File(legacy, "library.sqlite").readText())
        } finally {
            root.deleteRecursively()
        }
    }
}
