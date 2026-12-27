package com.nuvio.app.features.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SealedBackupTest {
    @Test
    fun sealOpenRoundTrip() {
        val plaintext = """{"format":"nuvio_settings_config","settings":{"live_tv":{"xtream":{"password":"secret"}}}}"""
        val sealed = SealedBackup.seal(
            plaintext = plaintext,
            password = "correct horse battery".encodeToByteArray(),
            includesSensitiveData = true,
            appVersion = "1.0.1",
            exportedAt = "2026-12-26T00:00:00Z",
        )
        assertTrue(SealedBackup.isSealed(sealed))
        assertFalse(sealed.contains("secret"))
        val result = SealedBackup.open(sealed, "correct horse battery".encodeToByteArray())
        val success = assertIs<SealedBackup.OpenResult.Success>(result)
        assertEquals(plaintext, success.plaintext)
        assertTrue(success.includesSensitiveData)
    }

    @Test
    fun wrongPasswordImportsNothing() {
        val sealed = SealedBackup.seal(
            plaintext = "{}",
            password = "right password".encodeToByteArray(),
            includesSensitiveData = false,
            appVersion = "1.0.1",
            exportedAt = "2026-12-26T00:00:00Z",
        )
        val result = SealedBackup.open(sealed, "wrong password".encodeToByteArray())
        assertIs<SealedBackup.OpenResult.WrongPassword>(result)
    }

    @Test
    fun tamperedHeaderFailsAuthentication() {
        val sealed = SealedBackup.seal(
            plaintext = "{}",
            password = "right password".encodeToByteArray(),
            includesSensitiveData = false,
            appVersion = "1.0.1",
            exportedAt = "2026-12-26T00:00:00Z",
        )
        val tampered = sealed.replace(
            "\"includes_sensitive_data\": false",
            "\"includes_sensitive_data\": true",
        )
        assertFalse(tampered == sealed)
        val result = SealedBackup.open(tampered, "right password".encodeToByteArray())
        assertIs<SealedBackup.OpenResult.WrongPassword>(result)
    }

    @Test
    fun plainExportIsNotSealed() {
        assertFalse(SealedBackup.isSealed("""{"format":"nuvio_settings_config"}"""))
        assertIs<SealedBackup.OpenResult.Invalid>(
            SealedBackup.open("""{"format":"nuvio_settings_config"}""", "password".encodeToByteArray()),
        )
    }

    @Test
    fun cryptoRoundTripAndTagFailure() {
        val password = "password".encodeToByteArray()
        val salt = SealedBackupCrypto.randomBytes(16)
        val nonce = SealedBackupCrypto.randomBytes(12)
        val aad = "aad".encodeToByteArray()
        val plaintext = "hello sealed backup".encodeToByteArray()
        val ciphertext = SealedBackupCrypto.seal(password, salt, nonce, 1_000, aad, plaintext)
        assertEquals(
            plaintext.decodeToString(),
            SealedBackupCrypto.open(password, salt, nonce, 1_000, aad, ciphertext)?.decodeToString(),
        )
        val tampered = ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertNull(SealedBackupCrypto.open(password, salt, nonce, 1_000, aad, tampered))
        assertNull(
            SealedBackupCrypto.open(
                "other".encodeToByteArray(), salt, nonce, 1_000, aad, ciphertext,
            ),
        )
    }
}
