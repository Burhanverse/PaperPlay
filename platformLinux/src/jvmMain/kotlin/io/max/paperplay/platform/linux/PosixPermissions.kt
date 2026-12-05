package io.max.paperplay.platform.linux

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.util.EnumSet

/**
 * POSIX filesystem permission helpers for Linux secrets, databases, and runtime directories.
 * Safe no-op on non-POSIX filesystems (for example Windows NTFS).
 */
object PosixPermissions {
    private val DIR_0700: Set<PosixFilePermission> = EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
        PosixFilePermission.OWNER_EXECUTE,
    )

    private val FILE_0600: Set<PosixFilePermission> = EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
    )

    private val GROUP_OR_OTHERS: Set<PosixFilePermission> = EnumSet.of(
        PosixFilePermission.GROUP_READ,
        PosixFilePermission.GROUP_WRITE,
        PosixFilePermission.GROUP_EXECUTE,
        PosixFilePermission.OTHERS_READ,
        PosixFilePermission.OTHERS_WRITE,
        PosixFilePermission.OTHERS_EXECUTE,
    )

    /** Ensures [dir] exists and has mode `0700` on POSIX filesystems. */
    fun ensurePrivateDir(dir: File): File {
        val path = dir.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            dir.parentFile?.let { ensureParentDirs(it) }
            try {
                Files.createDirectory(path, PosixFilePermissions.asFileAttribute(DIR_0700))
                return dir
            } catch (_: UnsupportedOperationException) {
                dir.mkdirs()
                return dir
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                // Created concurrently; tighten below.
            }
        }
        setModeIfPosix(path, DIR_0700)
        return dir
    }

    /** Ensures parent directories exist without relaxing an already-private target directory. */
    private fun ensureParentDirs(dir: File) {
        if (dir.exists()) return
        dir.mkdirs()
    }

    /**
     * Atomically writes [bytes] to [target] with mode `0600` inside a `0700` parent directory.
     */
    fun writePrivateFile(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: File(".")
        ensurePrivateDir(parent)
        val tmp = File(parent, ".${target.name}.${System.nanoTime()}.tmp")
        val tmpPath = tmp.toPath()
        try {
            try {
                Files.newByteChannel(
                    tmpPath,
                    EnumSet.of(
                        java.nio.file.StandardOpenOption.CREATE_NEW,
                        java.nio.file.StandardOpenOption.WRITE,
                    ),
                    PosixFilePermissions.asFileAttribute(FILE_0600),
                ).use { ch ->
                    val buf = java.nio.ByteBuffer.wrap(bytes)
                    while (buf.hasRemaining()) ch.write(buf)
                }
            } catch (_: UnsupportedOperationException) {
                tmp.writeBytes(bytes)
            }
            try {
                Files.move(
                    tmpPath,
                    target.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(
                    tmpPath,
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            }
            setModeIfPosix(target.toPath(), FILE_0600)
        } finally {
            runCatching { Files.deleteIfExists(tmpPath) }
        }
    }

    /** Sets [file] to mode `0600` if it exists on a POSIX filesystem. */
    fun ensurePrivateFile(file: File) {
        val path = file.toPath()
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            setModeIfPosix(path, FILE_0600)
        }
    }

    /**
     * Inspects existing [dirs] and [files] (plus direct/nested contents of [walkPrivateDirs]) and strips
     * any group/other permission bits, resetting them to `0700` (dirs) or `0600` (files).
     * Logs each tightened path via [log].
     */
    fun tightenPathPermissions(
        dirs: List<File> = emptyList(),
        files: List<File> = emptyList(),
        walkPrivateDirs: List<File> = emptyList(),
        log: (String) -> Unit = {},
    ) {
        for (dir in dirs) {
            tightenSingle(dir, isDir = true, log = log)
        }
        for (file in files) {
            tightenSingle(file, isDir = false, log = log)
        }
        for (root in walkPrivateDirs) {
            if (!root.exists()) continue
            root.walkTopDown().forEach { entry ->
                if (!Files.isSymbolicLink(entry.toPath())) {
                    tightenSingle(entry, isDir = entry.isDirectory, log = log)
                }
            }
        }
    }

    private fun tightenSingle(entry: File, isDir: Boolean, log: (String) -> Unit) {
        val path = entry.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isSymbolicLink(path)) return
        val current = readPosixPermissions(path) ?: return
        if (current.any { it in GROUP_OR_OTHERS }) {
            val target = if (isDir) DIR_0700 else FILE_0600
            val oldStr = PosixFilePermissions.toString(current)
            val newStr = PosixFilePermissions.toString(target)
            runCatching {
                Files.setPosixFilePermissions(path, target)
                log("tightened permissions on ${entry.absolutePath} from $oldStr to $newStr")
            }
        }
    }

    fun readPosixPermissions(path: Path): Set<PosixFilePermission>? = runCatching {
        Files.readAttributes(path, PosixFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).permissions()
    }.getOrNull()

    fun modeString(file: File): String? {
        val perms = readPosixPermissions(file.toPath()) ?: return null
        return PosixFilePermissions.toString(perms)
    }

    private fun setModeIfPosix(path: Path, perms: Set<PosixFilePermission>) {
        runCatching {
            if (!Files.isSymbolicLink(path)) {
                Files.setPosixFilePermissions(path, perms)
            }
        }
    }
}
