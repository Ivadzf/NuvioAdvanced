package com.nuvio.app.features.settings

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * Password-sealed backup envelope.
 *
 * The plaintext is the existing settings export JSON. It is encrypted with
 * AES-256-GCM under a key derived from the user password with
 * PBKDF2-HMAC-SHA256 (600k iterations, random 16-byte salt, random 12-byte
 * nonce). The header fields that affect interpretation (format, version,
 * iteration count, sensitive-data flag) are bound as GCM additional
 * authenticated data, so tampering with them fails authentication.
 *
 * The password is never stored or logged; callers pass it as bytes and wipe
 * them after use. A wrong password (or a tampered file) fails the GCM tag
 * check and nothing is decrypted, so no partial import can happen.
 */
internal object SealedBackup {
    const val FORMAT = "nuvio_sealed_backup"
    const val VERSION = 1
    const val ITERATIONS = 600_000
    const val MIN_PASSWORD_LENGTH = 8

    private const val MIN_ACCEPTED_ITERATIONS = 100_000
    private const val MAX_ACCEPTED_ITERATIONS = 2_000_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    sealed interface OpenResult {
        class Success(val plaintext: String, val includesSensitiveData: Boolean) : OpenResult
        data object WrongPassword : OpenResult
        data object Invalid : OpenResult
    }

    fun isSealed(content: String): Boolean {
        val root = parseRoot(content) ?: return false
        return root.string("format") == FORMAT
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun seal(
        plaintext: String,
        password: ByteArray,
        includesSensitiveData: Boolean,
        appVersion: String,
        exportedAt: String,
    ): String {
        require(password.isNotEmpty()) { "Password must not be empty" }
        val salt = SealedBackupCrypto.randomBytes(SALT_BYTES)
        val nonce = SealedBackupCrypto.randomBytes(NONCE_BYTES)
        val ciphertext = SealedBackupCrypto.seal(
            password = password,
            salt = salt,
            nonce = nonce,
            iterations = ITERATIONS,
            aad = aad(ITERATIONS, includesSensitiveData),
            plaintext = plaintext.encodeToByteArray(),
        )
        val root = buildJsonObject {
            put("format", FORMAT)
            put("version", VERSION)
            put("app_version", appVersion)
            put("exported_at", exportedAt)
            put("includes_sensitive_data", includesSensitiveData)
            put("kdf", "PBKDF2-HMAC-SHA256")
            put("iterations", ITERATIONS)
            put("cipher", "AES-256-GCM")
            put("salt", Base64.encode(salt))
            put("nonce", Base64.encode(nonce))
            put("ciphertext", Base64.encode(ciphertext))
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun open(content: String, password: ByteArray): OpenResult {
        if (password.isEmpty()) return OpenResult.WrongPassword
        val root = parseRoot(content) ?: return OpenResult.Invalid
        if (root.string("format") != FORMAT) return OpenResult.Invalid
        if ((root.int("version") ?: 0) != VERSION) return OpenResult.Invalid
        if (root.string("kdf") != "PBKDF2-HMAC-SHA256") return OpenResult.Invalid
        if (root.string("cipher") != "AES-256-GCM") return OpenResult.Invalid
        val iterations = root.int("iterations") ?: return OpenResult.Invalid
        if (iterations !in MIN_ACCEPTED_ITERATIONS..MAX_ACCEPTED_ITERATIONS) return OpenResult.Invalid
        val includesSensitiveData = root.boolean("includes_sensitive_data") ?: false
        val salt = root.base64("salt")?.takeIf { it.size in SALT_BYTES..64 } ?: return OpenResult.Invalid
        val nonce = root.base64("nonce")?.takeIf { it.size == NONCE_BYTES } ?: return OpenResult.Invalid
        val ciphertext = root.base64("ciphertext")?.takeIf { it.size > TAG_BYTES } ?: return OpenResult.Invalid
        val plaintext = SealedBackupCrypto.open(
            password = password,
            salt = salt,
            nonce = nonce,
            iterations = iterations,
            aad = aad(iterations, includesSensitiveData),
            ciphertext = ciphertext,
        ) ?: return OpenResult.WrongPassword
        return OpenResult.Success(
            plaintext = plaintext.decodeToString(),
            includesSensitiveData = includesSensitiveData,
        )
    }

    private fun aad(iterations: Int, includesSensitiveData: Boolean): ByteArray =
        "$FORMAT:$VERSION:$iterations:$includesSensitiveData".encodeToByteArray()

    private fun parseRoot(content: String): JsonObject? = runCatching {
        json.parseToJsonElement(content.removePrefix("\uFEFF").trim()) as? JsonObject
    }.getOrNull()

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.boolean(key: String): Boolean? = (get(key) as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.intOrNull

    @OptIn(ExperimentalEncodingApi::class)
    private fun JsonObject.base64(key: String): ByteArray? =
        string(key)?.let { runCatching { Base64.decode(it) }.getOrNull() }
}

/**
 * Platform AES-256-GCM + PBKDF2-HMAC-SHA256. [seal] returns ciphertext with
 * the 16-byte GCM tag appended; [open] returns null when authentication
 * fails (wrong password or tampered data) instead of partial plaintext.
 */
internal expect object SealedBackupCrypto {
    fun randomBytes(size: Int): ByteArray

    fun seal(
        password: ByteArray,
        salt: ByteArray,
        nonce: ByteArray,
        iterations: Int,
        aad: ByteArray,
        plaintext: ByteArray,
    ): ByteArray

    fun open(
        password: ByteArray,
        salt: ByteArray,
        nonce: ByteArray,
        iterations: Int,
        aad: ByteArray,
        ciphertext: ByteArray,
    ): ByteArray?
}
