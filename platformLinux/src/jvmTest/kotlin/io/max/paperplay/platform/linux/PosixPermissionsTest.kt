package io.max.paperplay.platform.linux

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PosixPermissionsTest {
    @Test
    fun createsPrivateDir0700AndPrivateFile0600() {
        val root = Files.createTempDirectory("paperplay-perms").toFile()
        try {
            val secretsDir = File(root, "secrets")
            PosixPermissions.ensurePrivateDir(secretsDir)
            assertEquals("rwx------", PosixPermissions.modeString(secretsDir))

            val secretFile = File(secretsDir, "bot_token.sec")
            val payload = "12345:secret-token".encodeToByteArray()
            PosixPermissions.writePrivateFile(secretFile, payload)

            assertEquals("rw-------", PosixPermissions.modeString(secretFile))
            assertContentEquals(payload, secretFile.readBytes())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun tightensLoosePermissionsAndLogsEachChange() {
        val root = Files.createTempDirectory("paperplay-tighten").toFile()
        try {
            val secretsDir = File(root, "secrets").apply { mkdirs() }
            val secretFile = File(secretsDir, "td_key.sec").apply { writeText("key") }
            val dbFile = File(root, "library.sqlite").apply { writeText("db") }

            Files.setPosixFilePermissions(secretsDir.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))
            Files.setPosixFilePermissions(secretFile.toPath(), PosixFilePermissions.fromString("rw-r--r--"))
            Files.setPosixFilePermissions(dbFile.toPath(), PosixFilePermissions.fromString("rw-r--r--"))

            val logs = mutableListOf<String>()
            PosixPermissions.tightenPathPermissions(
                dirs = listOf(secretsDir),
                files = listOf(dbFile),
                walkPrivateDirs = listOf(secretsDir),
                log = { logs.add(it) },
            )

            assertEquals("rwx------", PosixPermissions.modeString(secretsDir))
            assertEquals("rw-------", PosixPermissions.modeString(secretFile))
            assertEquals("rw-------", PosixPermissions.modeString(dbFile))
            assertTrue(logs.any { it.contains("secrets") && it.contains("rwx------") })
            assertTrue(logs.any { it.contains("td_key.sec") && it.contains("rw-------") })
            assertTrue(logs.any { it.contains("library.sqlite") && it.contains("rw-------") })
        } finally {
            root.deleteRecursively()
        }
    }
}
