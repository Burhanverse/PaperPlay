package io.max.paperplay.core.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

actual object SyncCrypto {
    private val rnd = SecureRandom()

    actual fun deriveKey(passcode: String, salt: ByteArray, iterations: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(passcode.toCharArray(), salt, iterations, 256)).encoded

    private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        updateAAD(aad)
    }

    actual fun seal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray = gcm(Cipher.ENCRYPT_MODE, key, nonce, aad).doFinal(plain)

    actual fun open(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray = gcm(Cipher.DECRYPT_MODE, key, nonce, aad).doFinal(sealed)

    actual fun random(size: Int): ByteArray = ByteArray(size).also { rnd.nextBytes(it) }

    actual fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    actual fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(bytes) } }.toByteArray()

    actual fun gunzip(bytes: ByteArray, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                // A small file that unpacks to more than any snapshot can be is refused, not read into memory.
                if (out.size() > max) throw IllegalArgumentException("too big")
            }
        }
        return out.toByteArray()
    }
}
