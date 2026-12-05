package io.max.paperplay.core.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.max.paperplay.platform.linux.LinuxPaths
import io.max.paperplay.platform.linux.PosixPermissions
import java.io.File
import java.util.Properties

/** [path] null means in-memory. Creates or upgrades the file by `user_version`. */
fun libraryDriver(path: String? = null): JdbcSqliteDriver {
    val onLinux = path != null && LinuxPaths.isLinux()
    if (onLinux) {
        File(path).parentFile?.let { PosixPermissions.ensurePrivateDir(it) }
    }
    val driver = JdbcSqliteDriver(
        if (path == null) JdbcSqliteDriver.IN_MEMORY else "jdbc:sqlite:$path",
        // Several threads write at once (scan, lookups, sync); they wait for each other up to 30 s instead of failing with "database is locked",
        // and readers never block a writer.
        Properties().apply {
            put("foreign_keys", "true")
            if (path != null) { put("busy_timeout", "30000"); put("journal_mode", "WAL"); put("synchronous", "NORMAL") }
        },
        LibrarySchema,
    )
    if (onLinux) {
        val dbFile = File(path)
        PosixPermissions.ensurePrivateFile(dbFile)
        PosixPermissions.ensurePrivateFile(File("$path-wal"))
        PosixPermissions.ensurePrivateFile(File("$path-shm"))
    }
    return driver
}

/** The same driver typed as [SqlDriver], for callers that do not have the JDBC driver on their classpath. */
fun openLibraryDriver(path: String): app.cash.sqldelight.db.SqlDriver = libraryDriver(path)

/**
 * Rewrites absolute [oldDataDir] prefixes inside a freshly copied `library.sqlite` (`songs.cover_path`
 * and `prefs.profile_photo`) to [newDataDir] when the target file exists under [newDataDir].
 * Never touches the original database.
 */
fun rewriteMigratedPaths(copiedDb: File, oldDataDir: File, newDataDir: File) {
    if (!copiedDb.isFile) return
    val oldFwd = oldDataDir.absolutePath.replace(File.separatorChar, '/').trimEnd('/') + "/"
    val newFwd = newDataDir.absolutePath.replace(File.separatorChar, '/').trimEnd('/') + "/"
    val oldNative = oldDataDir.absolutePath.trimEnd(File.separatorChar) + File.separator
    val newNative = newDataDir.absolutePath.trimEnd(File.separatorChar) + File.separator

    fun remap(raw: String): String? {
        val rel: String
        val mapped = when {
            raw.startsWith(oldFwd) -> {
                rel = raw.removePrefix(oldFwd)
                newFwd + rel
            }
            raw.startsWith(oldNative) -> {
                rel = raw.removePrefix(oldNative)
                newNative + rel
            }
            else -> return null
        }
        val dbDir = copiedDb.parentFile
        val existsAtDest = File(mapped).exists() || (dbDir != null && File(dbDir, rel).exists())
        return mapped.takeIf { existsAtDest }
    }

    java.sql.DriverManager.getConnection("jdbc:sqlite:${copiedDb.absolutePath}").use { conn ->
        conn.autoCommit = false
        try {
            val coverUpdates = mutableListOf<Pair<String, String>>()
            conn.createStatement().use { st ->
                st.executeQuery("SELECT DISTINCT cover_path FROM songs WHERE cover_path IS NOT NULL").use { rs ->
                    while (rs.next()) {
                        val oldPath = rs.getString(1) ?: continue
                        val newPath = remap(oldPath) ?: continue
                        if (newPath != oldPath) coverUpdates += oldPath to newPath
                    }
                }
            }
            if (coverUpdates.isNotEmpty()) {
                conn.prepareStatement("UPDATE songs SET cover_path = ? WHERE cover_path = ?").use { ps ->
                    for ((oldPath, newPath) in coverUpdates) {
                        ps.setString(1, newPath)
                        ps.setString(2, oldPath)
                        ps.addBatch()
                    }
                    ps.executeBatch()
                }
            }
            conn.createStatement().use { st ->
                st.executeQuery("SELECT value FROM prefs WHERE key = 'profile_photo'").use { rs ->
                    if (rs.next()) {
                        val oldPath = rs.getString(1)
                        val newPath = oldPath?.let(::remap)
                        if (newPath != null && newPath != oldPath) {
                            conn.prepareStatement("UPDATE prefs SET value = ? WHERE key = 'profile_photo'").use { ps ->
                                ps.setString(1, newPath)
                                ps.executeUpdate()
                            }
                        }
                    }
                }
            }
            conn.commit()
        } catch (t: Throwable) {
            runCatching { conn.rollback() }
            throw t
        }
    }
}
