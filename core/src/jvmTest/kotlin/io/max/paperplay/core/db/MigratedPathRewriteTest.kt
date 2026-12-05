package io.max.paperplay.core.db

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class MigratedPathRewriteTest {
    @Test
    fun rewritesCoverAndProfilePhotoPrefixesInCopiedDbWithoutTouchingOriginal() {
        val root = Files.createTempDirectory("paperplay-db-rewrite").toFile()
        try {
            val oldDir = File(root, "old/PaperPlay").apply { mkdirs() }
            val newDir = File(root, "new/PaperPlay").apply { mkdirs() }
            val stagingDir = File(newDir, ".migration-staging/data").apply { mkdirs() }

            val oldCover = File(oldDir, "covers/c_123.jpg").apply { parentFile.mkdirs(); writeText("img") }
            val oldPhoto = File(oldDir, "profile/photo-1.jpg").apply { parentFile.mkdirs(); writeText("avatar") }
            File(stagingDir, "covers/c_123.jpg").apply { parentFile.mkdirs(); writeText("img") }
            File(stagingDir, "profile/photo-1.jpg").apply { parentFile.mkdirs(); writeText("avatar") }

            val origDb = File(oldDir, "library.sqlite")
            libraryDriver(origDb.absolutePath).use { driver ->
                driver.execute(
                    null,
                    """INSERT INTO songs(chat_id, message_id, unique_id, remote_id, title, artist, album, duration_sec, size, mime, file_name, date, cover_path)
                       VALUES (1, 1, 'u1', 'r1', 'Title', 'Artist', 'Album', 100, 1000, 'audio/mpeg', 's.mp3', 0, ?)""",
                    1,
                ) { bindString(0, oldCover.absolutePath) }
                driver.execute(
                    null,
                    "INSERT INTO prefs(key, value) VALUES ('profile_photo', ?)",
                    1,
                ) { bindString(0, oldPhoto.absolutePath) }
            }

            val copiedDb = File(stagingDir, "library.sqlite")
            origDb.copyTo(copiedDb, overwrite = true)

            rewriteMigratedPaths(copiedDb, oldDir, newDir)

            // Copied DB points to newDir paths
            java.sql.DriverManager.getConnection("jdbc:sqlite:${copiedDb.absolutePath}").use { c ->
                c.createStatement().use { st ->
                    st.executeQuery("SELECT cover_path FROM songs WHERE unique_id='u1'").use { rs ->
                        rs.next()
                        assertEquals(File(newDir, "covers/c_123.jpg").absolutePath, rs.getString(1))
                    }
                    st.executeQuery("SELECT value FROM prefs WHERE key='profile_photo'").use { rs ->
                        rs.next()
                        assertEquals(File(newDir, "profile/photo-1.jpg").absolutePath, rs.getString(1))
                    }
                }
            }

            // Original DB remains untouched
            java.sql.DriverManager.getConnection("jdbc:sqlite:${origDb.absolutePath}").use { c ->
                c.createStatement().use { st ->
                    st.executeQuery("SELECT cover_path FROM songs WHERE unique_id='u1'").use { rs ->
                        rs.next()
                        assertEquals(oldCover.absolutePath, rs.getString(1))
                    }
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
