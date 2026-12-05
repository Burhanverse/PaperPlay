package io.max.paperplay.platform.linux

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Safe, non-destructive migration from legacy Linux paths (`~/PaperPlay` and `~/.paperplay/thumbs`)
 * into XDG Base Directories.
 *
 * Guarantees:
 * - Never moves or deletes files in the legacy folders.
 * - Stages copies under `.migration-staging`, verifies byte size + SHA-256 of every file, and
 *   only promotes + writes `.migrated-v1` when the full copy is consistent.
 * - Keeps TDLib databases (`td/`, `user_td/`) and their encryption keys (`td_key.sec`,
 *   `user_session_key.sec`) coupled so one is never migrated without the other.
 */
object LinuxMigration {
    sealed class MigrationOutcome {
        data object NothingToMigrate : MigrationOutcome()
        data object AlreadyMigrated : MigrationOutcome()
        data class Migrated(val migratedSources: List<File>, val filesCopied: Int) : MigrationOutcome()
        data class SkippedExistingTarget(val reason: String) : MigrationOutcome()
        data class Failed(val reason: String, val cause: Throwable? = null) : MigrationOutcome()
    }

    private const val DATA_MARKER = ".migrated-v1"
    private const val THUMBS_MARKER = ".migrated-v1"
    private const val STAGING_DIR = ".migration-staging"
    private const val NOTICE_FILE = "migration-notice.txt"
    private const val NOTICE_SHOWN_FILE = "migration-notice.shown"

    private val IGNORED_ROOT_ENTRIES = setOf("app.lock", "app.port", "vlc-plugins", ".migration-staging")
    private val CONFIG_FILES = setOf("onboarded")
    private val STATE_FILES = setOf("startup.log", "playback-log.txt", "playback-log-older.txt")

    fun migrate(
        paths: LinuxPaths,
        onDatabaseCopied: ((copiedDb: File, oldDataDir: File, newDataDir: File) -> Unit)? = null,
        copyInterceptor: ((source: File, staged: File) -> Unit)? = null,
        log: (String) -> Unit = {},
    ): MigrationOutcome {
        val migratedSources = mutableListOf<File>()
        var totalCopied = 0

        val dataMarker = File(paths.dataDir, DATA_MARKER)
        val legacyData = paths.legacyDataDir
        var dataAlreadyMigrated = dataMarker.isFile

        if (!dataAlreadyMigrated && shouldConsiderLegacyData(legacyData, paths.dataDir)) {
            if (hasExistingTargetData(paths.dataDir)) {
                val reason = "target XDG dataDir ${paths.dataDir.absolutePath} already has data without a migration marker"
                log("migration skipped: $reason")
                return MigrationOutcome.SkippedExistingTarget(reason)
            }
            val dataResult = migrateLegacyDataDir(
                legacyData = legacyData,
                paths = paths,
                onDatabaseCopied = onDatabaseCopied,
                copyInterceptor = copyInterceptor,
                log = log,
            )
            when (dataResult) {
                is MigrationOutcome.Migrated -> {
                    migratedSources += legacyData
                    totalCopied += dataResult.filesCopied
                }
                is MigrationOutcome.Failed -> return dataResult
                else -> {}
            }
        }

        val thumbsMarker = File(paths.thumbsDir, THUMBS_MARKER)
        val legacyThumbs = paths.legacyThumbsDir
        val thumbsAlreadyMigrated = thumbsMarker.isFile
        if (!thumbsAlreadyMigrated && legacyThumbs.isDirectory && hasAnyRegularFiles(legacyThumbs)) {
            val thumbsResult = migrateLegacyThumbsDir(legacyThumbs, paths.thumbsDir, copyInterceptor, log)
            when (thumbsResult) {
                is MigrationOutcome.Migrated -> {
                    migratedSources += legacyThumbs
                    totalCopied += thumbsResult.filesCopied
                }
                is MigrationOutcome.Failed -> return thumbsResult
                else -> {}
            }
        }

        if (migratedSources.isNotEmpty()) {
            writePendingNotice(paths, migratedSources)
            return MigrationOutcome.Migrated(migratedSources, totalCopied)
        }
        if (dataAlreadyMigrated || thumbsAlreadyMigrated) {
            return MigrationOutcome.AlreadyMigrated
        }
        return MigrationOutcome.NothingToMigrate
    }

    fun pendingNotice(paths: LinuxPaths): String? {
        if (File(paths.configDir, NOTICE_SHOWN_FILE).isFile) return null
        val file = File(paths.configDir, NOTICE_FILE)
        return file.takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
    }

    fun dismissNotice(paths: LinuxPaths) {
        PosixPermissions.ensurePrivateDir(paths.configDir)
        PosixPermissions.writePrivateFile(File(paths.configDir, NOTICE_SHOWN_FILE), "1\n".encodeToByteArray())
        File(paths.configDir, NOTICE_FILE).delete()
    }

    private fun shouldConsiderLegacyData(legacyData: File, newDataDir: File): Boolean {
        if (!legacyData.isDirectory) return false
        if (runCatching { legacyData.canonicalFile == newDataDir.canonicalFile }.getOrDefault(false)) return false
        val entries = legacyData.listFiles().orEmpty().filter { it.name !in IGNORED_ROOT_ENTRIES }
        return entries.any { entry ->
            if (entry.isFile) true else hasAnyRegularFiles(entry)
        }
    }

    private fun hasExistingTargetData(dataDir: File): Boolean {
        if (File(dataDir, "library.sqlite").exists()) return true
        val secretsDir = File(dataDir, "secrets")
        if (secretsDir.isDirectory && secretsDir.listFiles().orEmpty().any { it.isFile && it.name.endsWith(".sec") }) return true
        return false
    }

    private fun hasAnyRegularFiles(root: File): Boolean {
        if (!root.isDirectory) return false
        return root.walkTopDown().any { it.isFile }
    }

    private enum class TargetBucket { DATA, CONFIG, STATE }

    private data class PlannedFile(
        val source: File,
        val relPath: String,
        val bucket: TargetBucket,
        val isPrivateFile: Boolean,
    )

    private fun migrateLegacyDataDir(
        legacyData: File,
        paths: LinuxPaths,
        onDatabaseCopied: ((copiedDb: File, oldDataDir: File, newDataDir: File) -> Unit)?,
        copyInterceptor: ((source: File, staged: File) -> Unit)?,
        log: (String) -> Unit,
    ): MigrationOutcome {
        val staging = File(paths.dataDir, STAGING_DIR)
        // Always discard any leftover incomplete staging from an interrupted earlier attempt.
        runCatching { if (staging.exists()) staging.deleteRecursively() }

        return try {
            PosixPermissions.ensurePrivateDir(paths.dataDir)
            PosixPermissions.ensurePrivateDir(staging)

            val planned = mutableListOf<PlannedFile>()
            val topEntries = legacyData.listFiles().orEmpty().filter { it.name !in IGNORED_ROOT_ENTRIES }
            for (entry in topEntries) {
                if (entry.isFile) {
                    val bucket = when (entry.name) {
                        in CONFIG_FILES -> TargetBucket.CONFIG
                        in STATE_FILES -> TargetBucket.STATE
                        else -> TargetBucket.DATA
                    }
                    planned += PlannedFile(
                        source = entry,
                        relPath = entry.name,
                        bucket = bucket,
                        isPrivateFile = entry.name.startsWith("library.sqlite"),
                    )
                } else if (entry.isDirectory) {
                    val isPrivateTree = entry.name == "secrets" ||
                        entry.name == "td" ||
                        entry.name == "user_td" ||
                        entry.name.startsWith("td_extra_")
                    entry.walkTopDown().forEach { f ->
                        if (f.isFile && !Files.isSymbolicLink(f.toPath())) {
                            val rel = f.relativeTo(legacyData).path.replace(File.separatorChar, '/')
                            planned += PlannedFile(
                                source = f,
                                relPath = rel,
                                bucket = TargetBucket.DATA,
                                isPrivateFile = isPrivateTree,
                            )
                        }
                    }
                }
            }

            // TDLib database and its encryption key must migrate together or not at all.
            verifyTdKeyCoupling(legacyData, planned)

            for (item in planned) {
                val bucketDir = File(staging, item.bucket.name.lowercase())
                val stagedFile = File(bucketDir, item.relPath)
                stagedFile.parentFile?.let { parent ->
                    if (item.isPrivateFile) PosixPermissions.ensurePrivateDir(parent) else parent.mkdirs()
                }
                copyInterceptor?.invoke(item.source, stagedFile)
                copyAndVerifyFile(item.source, stagedFile, privateFile = item.isPrivateFile)
            }

            val stagedDb = File(staging, "data/library.sqlite")
            if (stagedDb.isFile && onDatabaseCopied != null) {
                onDatabaseCopied(stagedDb, legacyData, paths.dataDir)
                PosixPermissions.ensurePrivateFile(stagedDb)
            }

            // Promote verified files into final XDG destinations.
            for (item in planned) {
                val stagedFile = File(File(staging, item.bucket.name.lowercase()), item.relPath)
                val destRoot = when (item.bucket) {
                    TargetBucket.DATA -> paths.dataDir
                    TargetBucket.CONFIG -> paths.configDir
                    TargetBucket.STATE -> paths.stateDir
                }
                val destFile = File(destRoot, item.relPath)
                destFile.parentFile?.let { parent ->
                    if (item.isPrivateFile || destRoot == paths.configDir || destRoot == paths.stateDir) {
                        PosixPermissions.ensurePrivateDir(parent)
                    } else {
                        parent.mkdirs()
                    }
                }
                moveVerified(stagedFile, destFile, privateFile = item.isPrivateFile)
            }

            val markerBody = "source=${legacyData.absolutePath}\ncopied=${planned.size}\n"
            PosixPermissions.writePrivateFile(File(paths.dataDir, DATA_MARKER), markerBody.encodeToByteArray())
            runCatching { staging.deleteRecursively() }
            log("migrated ${planned.size} files from ${legacyData.absolutePath} to ${paths.dataDir.absolutePath}")
            MigrationOutcome.Migrated(listOf(legacyData), planned.size)
        } catch (t: Throwable) {
            log("migration failed (legacy data untouched): ${t::class.simpleName}: ${t.message}")
            MigrationOutcome.Failed("Failed to migrate ${legacyData.absolutePath}: ${t.message}", t)
        }
    }

    private fun verifyTdKeyCoupling(legacyData: File, planned: List<PlannedFile>) {
        val plannedPaths = planned.map { it.relPath }.toSet()
        val hasTd = plannedPaths.any { it == "td" || it.startsWith("td/") }
        val tdKeyFile = File(legacyData, "secrets/td_key.sec")
        if (hasTd && tdKeyFile.exists() && "secrets/td_key.sec" !in plannedPaths) {
            error("td/ exists with secrets/td_key.sec but key was not staged")
        }
        val hasUserTd = plannedPaths.any { it == "user_td" || it.startsWith("user_td/") }
        val userKeyFile = File(legacyData, "secrets/user_session_key.sec")
        if (hasUserTd && userKeyFile.exists() && "secrets/user_session_key.sec" !in plannedPaths) {
            error("user_td/ exists with secrets/user_session_key.sec but key was not staged")
        }
        if (hasTd && !tdKeyFile.exists() && File(legacyData, "secrets").isDirectory) {
            // If secrets/ exists alongside td/ (meaning the app was set up) but td_key.sec is missing/unreadable,
            // refuse to migrate a partial TDLib state without its key.
            if (File(legacyData, "secrets").listFiles().orEmpty().isNotEmpty()) {
                error("td/ exists in ${legacyData.absolutePath} alongside secrets/, but secrets/td_key.sec is missing")
            }
        }
    }

    private fun migrateLegacyThumbsDir(
        legacyThumbs: File,
        newThumbsDir: File,
        copyInterceptor: ((source: File, staged: File) -> Unit)?,
        log: (String) -> Unit,
    ): MigrationOutcome {
        return try {
            newThumbsDir.mkdirs()
            val files = legacyThumbs.walkTopDown().filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }.toList()
            for (src in files) {
                val rel = src.relativeTo(legacyThumbs).path
                val dest = File(newThumbsDir, rel)
                dest.parentFile?.mkdirs()
                val tmp = File(dest.parentFile, ".${dest.name}.migtmp")
                copyInterceptor?.invoke(src, tmp)
                copyAndVerifyFile(src, tmp, privateFile = false)
                moveVerified(tmp, dest, privateFile = false)
            }
            File(newThumbsDir, THUMBS_MARKER).writeText("source=${legacyThumbs.absolutePath}\ncopied=${files.size}\n")
            log("migrated ${files.size} thumbnails from ${legacyThumbs.absolutePath} to ${newThumbsDir.absolutePath}")
            MigrationOutcome.Migrated(listOf(legacyThumbs), files.size)
        } catch (t: Throwable) {
            log("thumbnail migration failed (legacy thumbs untouched): ${t::class.simpleName}: ${t.message}")
            MigrationOutcome.Failed("Failed to migrate ${legacyThumbs.absolutePath}: ${t.message}", t)
        }
    }

    private fun copyAndVerifyFile(source: File, staged: File, privateFile: Boolean) {
        if (!source.canRead()) error("Cannot read source file ${source.absolutePath}")
        val expectedLength = source.length()
        val expectedHash = sha256(source)

        if (privateFile) {
            PosixPermissions.writePrivateFile(staged, source.readBytes())
        } else {
            source.inputStream().use { input ->
                staged.outputStream().use { output -> input.copyTo(output) }
            }
        }

        if (!staged.isFile || staged.length() != expectedLength) {
            error("Size mismatch for ${source.name}: expected $expectedLength, got ${staged.length()}")
        }
        val actualHash = sha256(staged)
        if (!expectedHash.contentEquals(actualHash)) {
            error("SHA-256 verification failed for ${source.name}")
        }
    }

    private fun moveVerified(staged: File, dest: File, privateFile: Boolean) {
        try {
            Files.move(staged.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(staged.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        if (privateFile) {
            PosixPermissions.ensurePrivateFile(dest)
        }
    }

    private fun writePendingNotice(paths: LinuxPaths, sources: List<File>) {
        if (File(paths.configDir, NOTICE_SHOWN_FILE).isFile) return
        val listed = sources.joinToString(", ") { it.absolutePath }
        val message = "Your PaperPlay data was copied to the new Linux folders (${paths.dataDir.absolutePath}). " +
            "Your old folder ($listed) was left untouched and can be deleted once you confirm everything works."
        PosixPermissions.ensurePrivateDir(paths.configDir)
        PosixPermissions.writePrivateFile(File(paths.configDir, NOTICE_FILE), message.encodeToByteArray())
    }

    private fun sha256(file: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest()
    }
}
