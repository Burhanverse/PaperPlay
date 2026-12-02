package io.max.paperplay.core.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** The kind of the library snapshot file; other kinds are [SyncSection]s. */
const val SYNC_KIND = "sync"

/** Key derivation, AES-256-GCM, hashing and compression for sync files (JDK and Android crypto; no extra library). */
expect object SyncCrypto {
    /** PBKDF2-HMAC-SHA256, 256 bits. */
    fun deriveKey(passcode: String, salt: ByteArray, iterations: Int): ByteArray
    /** AES-256-GCM with a 128-bit tag; [aad] is authenticated but not encrypted. */
    fun seal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray
    /** Opens what [seal] made. Throws when the key, nonce, [aad] or bytes differ from what was sealed. */
    fun open(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray
    fun random(size: Int): ByteArray
    fun sha256(bytes: ByteArray): ByteArray
    fun gzip(bytes: ByteArray): ByteArray
    fun gunzip(bytes: ByteArray, max: Int): ByteArray
}

/** Raised when a sync file cannot be read; [kind] says why, in words the Sync page can show. */
class SyncFileError(val kind: Kind, message: String) : Exception(message) {
    enum class Kind { Damaged, WrongPasscode, Incomplete }
}

/**
 * The readable part of a sync file. It is the AEAD associated data, so a changed header fails authentication.
 * It never holds the passcode, tokens or anything secret: only versions, ids, times, sizes and the KDF inputs.
 */
data class SyncHeader(
    val format: Int,
    val schema: Long,
    val appVersion: String,
    val deviceId: String,
    val deviceName: String,
    val createdAt: Long,
    val sequence: Long,
    /** SHA-256 of the plain snapshot JSON, hex: same hash, same data. */
    val contentHash: String,
    val kdf: String,
    val iterations: Int,
    val salt: ByteArray,
    val nonce: ByteArray,
    val parts: Int,
    /** What the file holds: [SYNC_KIND] for the library snapshot, or a [SyncSection]'s kind. Left out of the JSON for the snapshot. */
    val kind: String = SYNC_KIND,
) {
    @OptIn(ExperimentalEncodingApi::class)
    fun toJson(): String = buildJsonObject {
        put("format", format); put("schema", schema); put("app", appVersion); put("device", deviceId); put("name", deviceName)
        put("created", createdAt); put("seq", sequence); put("hash", contentHash); put("kdf", kdf); put("iter", iterations)
        put("salt", Base64.encode(salt)); put("nonce", Base64.encode(nonce)); put("parts", parts)
        // Left out for the snapshot, so its header is what builds without other kinds write and read, byte for byte.
        if (kind != SYNC_KIND) put("kind", kind)
    }.toString()

    /**
     * The file means the same here: same sync format and database schema. The app version may differ (owner's decision, 2 Dec): what
     * a snapshot holds is fixed by these two, so a phone on 1.26.0 and a PC on 1.26.1 keep syncing.
     */
    fun matches(format: Int, schema: Long) = this.format == format && this.schema == schema

    override fun equals(other: Any?) = other is SyncHeader && toJson() == other.toJson()
    override fun hashCode() = toJson().hashCode()

    companion object {
        @OptIn(ExperimentalEncodingApi::class)
        fun parse(text: String): SyncHeader {
            val o = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: throw SyncFileError(SyncFileError.Kind.Damaged, "The file header is not readable.")
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull ?: throw SyncFileError(SyncFileError.Kind.Damaged, "The file header lacks $k.")
            fun l(k: String) = (o[k] as? JsonPrimitive)?.longOrNull ?: throw SyncFileError(SyncFileError.Kind.Damaged, "The file header lacks $k.")
            fun i(k: String) = (o[k] as? JsonPrimitive)?.intOrNull ?: throw SyncFileError(SyncFileError.Kind.Damaged, "The file header lacks $k.")
            return SyncHeader(
                i("format"), l("schema"), s("app"), s("device"), s("name"), l("created"), l("seq"), s("hash"), s("kdf"), i("iter"),
                Base64.decode(s("salt")), Base64.decode(s("nonce")), i("parts"),
                (o["kind"] as? JsonPrimitive)?.contentOrNull ?: SYNC_KIND,
            )
        }
    }
}

/** One document of a sync file: the header, which part it is, and its share of the encrypted body. */
class SyncPart(val header: SyncHeader, val index: Int, val bytes: ByteArray)

/**
 * The file each device publishes: `PPSYNC <part>/<parts>\n<header json>\n<encrypted body slice>`. The body is the snapshot JSON,
 * gzipped, then sealed with AES-256-GCM under a key derived from the passcode (PBKDF2-HMAC-SHA256), the header JSON as
 * associated data. A body bigger than [maxPart] bytes is split over several documents with the same header.
 */
object SyncFile {
    const val MAGIC = "PPSYNC"
    const val KDF = "pbkdf2-sha256"
    const val ITERATIONS = 200_000
    /** Telegram takes 2 GB per document; parts stay small so an upload on a weak link can finish. */
    const val MAX_PART = 16 * 1024 * 1024
    /** A snapshot is a few MB (lyrics are capped at 8 MB); a bigger body is refused as damaged. */
    private const val MAX_PLAIN = 256 * 1024 * 1024

    /**
     * `paperplay-<kind>-<device>-<seq>[-<i>of<n>].pps`. The snapshot keeps the name it always had (`paperplay-sync-...`); other kinds
     * get names that builds without them do not match, so those builds pass the files by.
     */
    fun fileName(deviceId: String, sequence: Long, part: Int, parts: Int, kind: String = SYNC_KIND) =
        "paperplay-$kind-$deviceId-$sequence" + (if (parts > 1) "-${part + 1}of$parts" else "") + ".pps"

    fun hashOf(plain: ByteArray): String = SyncCrypto.sha256(plain).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /** Seals [plain] (the snapshot JSON) into its documents. [key] is derived from the passcode and [salt]. */
    fun build(
        plain: ByteArray, key: ByteArray, salt: ByteArray, format: Int, schema: Long, appVersion: String,
        deviceId: String, deviceName: String, createdAt: Long, sequence: Long, maxPart: Int = MAX_PART, iterations: Int = ITERATIONS,
        kind: String = SYNC_KIND,
    ): List<ByteArray> {
        val packed = SyncCrypto.gzip(plain)
        // GCM adds a 16-byte tag; the part count must be known before sealing, since it is in the header.
        val parts = maxOf(1, (packed.size + 16 + maxPart - 1) / maxPart)
        val header = SyncHeader(format, schema, appVersion, deviceId, deviceName, createdAt, sequence, hashOf(plain), KDF, iterations, salt, SyncCrypto.random(12), parts, kind)
        val json = header.toJson()
        val sealed = SyncCrypto.seal(key, header.nonce, json.encodeToByteArray(), packed)
        return (0 until parts).map { i ->
            val slice = sealed.copyOfRange(i * maxPart, minOf(sealed.size, (i + 1) * maxPart))
            "$MAGIC ${i + 1}/$parts\n$json\n".encodeToByteArray() + slice
        }
    }

    /** Reads the header and part number of one document without the passcode. */
    fun readPart(doc: ByteArray): SyncPart {
        val first = doc.indexOf('\n'.code.toByte())
        val second = if (first < 0) -1 else doc.indexOfFrom('\n'.code.toByte(), first + 1)
        if (first < 0 || second < 0) throw SyncFileError(SyncFileError.Kind.Damaged, "Not a sync file.")
        val tag = doc.copyOfRange(0, first).decodeToString().split(' ')
        if (tag.size != 2 || tag[0] != MAGIC) throw SyncFileError(SyncFileError.Kind.Damaged, "Not a sync file.")
        val (i, n) = tag[1].split('/').map { it.toIntOrNull() ?: throw SyncFileError(SyncFileError.Kind.Damaged, "Not a sync file.") }
        val header = SyncHeader.parse(doc.copyOfRange(first + 1, second).decodeToString())
        if (n != header.parts || i !in 1..n) throw SyncFileError(SyncFileError.Kind.Damaged, "The part number does not fit the header.")
        return SyncPart(header, i - 1, doc.copyOfRange(second + 1, doc.size))
    }

    /** Joins the parts of one file and opens it. Throws [SyncFileError] for a missing part, a wrong passcode or changed bytes. */
    fun open(parts: List<SyncPart>, key: ByteArray): ByteArray {
        val header = parts.firstOrNull()?.header ?: throw SyncFileError(SyncFileError.Kind.Incomplete, "No parts.")
        if (parts.any { it.header != header }) throw SyncFileError(SyncFileError.Kind.Damaged, "The parts belong to different files.")
        val byIndex = parts.associateBy { it.index }
        if ((0 until header.parts).any { it !in byIndex }) throw SyncFileError(SyncFileError.Kind.Incomplete, "A part of the file is missing.")
        val sealed = (0 until header.parts).fold(ByteArray(0)) { acc, i -> acc + byIndex.getValue(i).bytes }
        val packed = try {
            SyncCrypto.open(key, header.nonce, header.toJson().encodeToByteArray(), sealed)
        } catch (e: Exception) {
            // GCM cannot tell a wrong key from changed bytes; both end here.
            throw SyncFileError(SyncFileError.Kind.WrongPasscode, "The file could not be opened: wrong passcode, or it was changed.")
        }
        val plain = runCatching { SyncCrypto.gunzip(packed, MAX_PLAIN) }.getOrElse { throw SyncFileError(SyncFileError.Kind.Damaged, "The file is damaged.") }
        if (hashOf(plain) != header.contentHash) throw SyncFileError(SyncFileError.Kind.Damaged, "The file is damaged.")
        return plain
    }

    private fun ByteArray.indexOfFrom(b: Byte, from: Int): Int {
        for (i in from until size) if (this[i] == b) return i
        return -1
    }
}

/** Words that name secrets. No key of a sync file's JSON may contain one (checked before every publish and by a test). */
private val secretWords = listOf("token", "session", "password", "passcode", "secret", "api_hash", "apihash", "phone", "auth")

/** The JSON keys of [json] (at any depth) that look like secrets; empty for a clean file. */
fun secretKeysIn(json: kotlinx.serialization.json.JsonElement): List<String> = when (json) {
    is JsonObject -> json.flatMap { (k, v) ->
        // Playlist and song maps are keyed by ids (they hold digits), which are data, not field names; only word-like keys are checked.
        val bad = if (k.all { it.isLetter() || it == '_' } && secretWords.any { k.lowercase().contains(it) }) listOf(k) else emptyList()
        bad + secretKeysIn(v)
    }
    is kotlinx.serialization.json.JsonArray -> json.flatMap { secretKeysIn(it) }
    else -> emptyList()
}
