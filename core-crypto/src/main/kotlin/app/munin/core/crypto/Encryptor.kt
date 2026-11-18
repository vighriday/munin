package app.munin.core.crypto

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Authenticated encryption. The output envelope is `[IV(12) || ciphertext+tag]`;
 * the random IV is generated per call by the cipher and prepended.
 */
interface Encryptor {
    fun encrypt(
        key: SecretKey,
        plaintext: ByteArray,
    ): ByteArray

    fun decrypt(
        key: SecretKey,
        envelope: ByteArray,
    ): ByteArray
}

@Singleton
class AesGcmEncryptor
    @Inject
    constructor() : Encryptor {
        override fun encrypt(
            key: SecretKey,
            plaintext: ByteArray,
        ): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext)
            return iv + ciphertext
        }

        override fun decrypt(
            key: SecretKey,
            envelope: ByteArray,
        ): ByteArray {
            require(envelope.size > IV_LENGTH) { "envelope too short to contain IV + ciphertext" }
            val iv = envelope.copyOfRange(0, IV_LENGTH)
            val ciphertext = envelope.copyOfRange(IV_LENGTH, envelope.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(ciphertext)
        }

        private companion object {
            const val TRANSFORMATION = "AES/GCM/NoPadding"
            const val IV_LENGTH = 12
            const val GCM_TAG_BITS = 128
        }
    }
