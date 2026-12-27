package com.nuvio.app.features.settings

import com.nuvio.app.features.plugins.cryptointerop.CCCryptorCreateWithMode
import com.nuvio.app.features.plugins.cryptointerop.CCCryptorGCMAddAAD
import com.nuvio.app.features.plugins.cryptointerop.CCCryptorGCMDecrypt
import com.nuvio.app.features.plugins.cryptointerop.CCCryptorGCMEncrypt
import com.nuvio.app.features.plugins.cryptointerop.CCCryptorGCMFinal
import com.nuvio.app.features.plugins.cryptointerop.CCCryptorRefVar
import com.nuvio.app.features.plugins.cryptointerop.CCCryptorRelease
import com.nuvio.app.features.plugins.cryptointerop.CCKeyDerivationPBKDF
import com.nuvio.app.features.plugins.cryptointerop.ccNoPadding
import com.nuvio.app.features.plugins.cryptointerop.kCCAlgorithmAES
import com.nuvio.app.features.plugins.cryptointerop.kCCDecrypt
import com.nuvio.app.features.plugins.cryptointerop.kCCEncrypt
import com.nuvio.app.features.plugins.cryptointerop.kCCModeGCM
import com.nuvio.app.features.plugins.cryptointerop.kCCPBKDF2
import com.nuvio.app.features.plugins.cryptointerop.kCCPRFHmacAlgSHA256
import com.nuvio.app.features.plugins.cryptointerop.kCCSuccess
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.refTo
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault
import platform.posix.size_tVar

actual object SealedBackupCrypto {
    @OptIn(ExperimentalForeignApi::class)
    actual fun randomBytes(size: Int): ByteArray {
        require(size > 0) { "Random byte count must be positive" }
        val output = ByteArray(size)
        val status = SecRandomCopyBytes(kSecRandomDefault, size.toULong(), output.refTo(0))
        check(status == errSecSuccess) { "SecRandomCopyBytes failed with status $status" }
        return output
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
            return gcm(
                encrypt = true,
                key = key,
                nonce = nonce,
                aad = aad,
                data = plaintext,
                tag = null,
            ) ?: error("AES-GCM encryption failed")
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
        if (ciphertext.size <= 16) return null
        val key = deriveKey(password, salt, iterations)
        try {
            return gcm(
                encrypt = false,
                key = key,
                nonce = nonce,
                aad = aad,
                data = ciphertext.copyOfRange(0, ciphertext.size - 16),
                tag = ciphertext.copyOfRange(ciphertext.size - 16, ciphertext.size),
            )
        } finally {
            key.fill(0)
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun deriveKey(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        require(password.isNotEmpty()) { "Password must not be empty" }
        require(iterations > 0) { "PBKDF2 iterations must be positive" }
        val derivedKey = ByteArray(32)
        password.usePinned { pinnedPassword ->
            salt.usePinned { pinnedSalt ->
                derivedKey.usePinned { pinnedDerivedKey ->
                    val status = CCKeyDerivationPBKDF(
                        algorithm = kCCPBKDF2,
                        password = pinnedPassword.addressOf(0).reinterpret<ByteVar>(),
                        passwordLen = password.size.toULong(),
                        salt = pinnedSalt.addressOf(0).reinterpret<UByteVar>(),
                        saltLen = salt.size.toULong(),
                        prf = kCCPRFHmacAlgSHA256,
                        rounds = iterations.toUInt(),
                        derivedKey = pinnedDerivedKey.addressOf(0).reinterpret<UByteVar>(),
                        derivedKeyLen = derivedKey.size.toULong(),
                    )
                    check(status == kCCSuccess) { "PBKDF2 failed with status $status" }
                }
            }
        }
        return derivedKey
    }

    // Encrypt returns ciphertext + 16-byte tag; decrypt takes the tag
    // separately and returns null when tag verification fails.
    @OptIn(ExperimentalForeignApi::class)
    private fun gcm(
        encrypt: Boolean,
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        data: ByteArray,
        tag: ByteArray?,
    ): ByteArray? {
        var result: ByteArray? = null
        memScoped {
            val cryptorRefVar = alloc<CCCryptorRefVar>()
            key.usePinned { pinnedKey ->
                nonce.usePinned { pinnedNonce ->
                    val createStatus = CCCryptorCreateWithMode(
                        op = if (encrypt) kCCEncrypt else kCCDecrypt,
                        mode = kCCModeGCM,
                        alg = kCCAlgorithmAES,
                        padding = ccNoPadding,
                        iv = pinnedNonce.addressOf(0),
                        key = pinnedKey.addressOf(0),
                        keyLength = key.size.toULong(),
                        tweak = null,
                        tweakLength = 0UL,
                        numRounds = 0,
                        options = 0u,
                        cryptorRef = cryptorRefVar.ptr,
                    )
                    check(createStatus == kCCSuccess) {
                        "CCCryptorCreateWithMode failed with status $createStatus"
                    }
                    val cryptorRef = cryptorRefVar.value ?: error("Cryptor reference was null")
                    try {
                        if (aad.isNotEmpty()) {
                            val aadStatus = aad.usePinned { pinnedAad ->
                                CCCryptorGCMAddAAD(
                                    cryptorRef = cryptorRef,
                                    aData = pinnedAad.addressOf(0),
                                    aDataLen = aad.size.toULong(),
                                )
                            }
                            check(aadStatus == kCCSuccess) {
                                "CCCryptorGCMAddAAD failed with status $aadStatus"
                            }
                        }
                        val output = ByteArray(data.size)
                        val cryptStatus = data.usePinned { pinnedData ->
                            output.usePinned { pinnedOutput ->
                                val dataPtr = if (data.isNotEmpty()) pinnedData.addressOf(0) else null
                                val outputPtr = if (output.isNotEmpty()) pinnedOutput.addressOf(0) else null
                                if (encrypt) {
                                    CCCryptorGCMEncrypt(
                                        cryptorRef = cryptorRef,
                                        dataIn = dataPtr,
                                        dataInLength = data.size.toULong(),
                                        dataOut = outputPtr,
                                    )
                                } else {
                                    CCCryptorGCMDecrypt(
                                        cryptorRef = cryptorRef,
                                        dataIn = dataPtr,
                                        dataInLength = data.size.toULong(),
                                        dataOut = outputPtr,
                                    )
                                }
                            }
                        }
                        check(cryptStatus == kCCSuccess) {
                            "CCCryptorGCM failed with status $cryptStatus"
                        }
                        if (encrypt) {
                            val tagBytes = ByteArray(16)
                            val tagLengthVar = alloc<size_tVar>()
                            tagLengthVar.value = 16uL
                            val finalStatus = tagBytes.usePinned { pinnedTag ->
                                CCCryptorGCMFinal(
                                    cryptorRef = cryptorRef,
                                    tag = pinnedTag.addressOf(0),
                                    tagLength = tagLengthVar.ptr,
                                )
                            }
                            check(finalStatus == kCCSuccess) {
                                "CCCryptorGCMFinal failed with status $finalStatus"
                            }
                            result = output + tagBytes
                        } else {
                            val expectedTag = requireNotNull(tag)
                            val tagLengthVar = alloc<size_tVar>()
                            tagLengthVar.value = expectedTag.size.toULong()
                            val finalStatus = expectedTag.usePinned { pinnedTag ->
                                CCCryptorGCMFinal(
                                    cryptorRef = cryptorRef,
                                    tag = pinnedTag.addressOf(0),
                                    tagLength = tagLengthVar.ptr,
                                )
                            }
                            if (finalStatus == kCCSuccess) {
                                result = output
                            }
                        }
                    } finally {
                        CCCryptorRelease(cryptorRef)
                    }
                }
            }
        }
        return result
    }
}
