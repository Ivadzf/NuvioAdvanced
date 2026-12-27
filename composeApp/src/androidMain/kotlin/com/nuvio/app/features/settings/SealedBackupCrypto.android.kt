package com.nuvio.app.features.settings

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

actual object SealedBackupCrypto {
    actual fun randomBytes(size: Int): ByteArray {
        require(size > 0) { "Random byte count must be positive" }
        return ByteArray(size).also { SecureRandom().nextBytes(it) }
    }

    actual fun seal(
        password: ByteArray,
        salt: ByteArray,
        nonce: ByteArray,
        iterations: Int,
        aad: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        val key = deriveKey(password, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            return cipher.doFinal(plaintext)
        } finally {
            key.fill(0)
        }
    }

    actual fun open(
        password: ByteArray,
        salt: ByteArray,
        nonce: ByteArray,
        iterations: Int,
        aad: ByteArray,
        ciphertext: ByteArray,
    ): ByteArray? {
        val key = deriveKey(password, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            return cipher.doFinal(ciphertext)
        } catch (_: AEADBadTagException) {
            return null
        } finally {
            key.fill(0)
        }
    }

    // PBKDF2-HMAC-SHA256 with a 32-byte derived key (single block).
    // Manual implementation because SecretKeyFactory PBKDF2WithHmacSHA256
    // needs API 26 and minSdk is 24.
    private fun deriveKey(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        require(password.isNotEmpty()) { "Password must not be empty" }
        require(iterations > 0) { "PBKDF2 iterations must be positive" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        mac.update(salt)
        mac.update(byteArrayOf(0, 0, 0, 1))
        var u = mac.doFinal()
        val derived = u.copyOf()
        repeat(iterations - 1) {
            mac.reset()
            u = mac.doFinal(u)
            for (index in derived.indices) {
                derived[index] = (derived[index].toInt() xor u[index].toInt()).toByte()
            }
        }
        u.fill(0)
        return derived
    }
}
