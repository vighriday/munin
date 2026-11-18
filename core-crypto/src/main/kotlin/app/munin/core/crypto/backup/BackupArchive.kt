package app.munin.core.crypto.backup

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Raised when an archive cannot be opened: wrong passphrase, tampering, or a corrupt/foreign file. */
class BackupArchiveException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The encrypted backup container. Device loss, factory reset, reinstall, or a biometric
 * re-enrol (which invalidates the Keystore key) previously destroyed every memory permanently — a
 * "durable corpus" with no durability.
 *
 * **Why a passphrase and not the Keystore key.** The vault's DEK is wrapped by a non-exportable
 * Android Keystore key that cannot leave the device and does not survive a reset. A backup sealed with
 * it would be unreadable in exactly the situations a backup exists for. So the archive key is derived
 * from a user passphrase with PBKDF2-HMAC-SHA256, making the file portable and restorable on any
 * device — and readable by nobody without the passphrase. Munin cannot recover a forgotten
 * passphrase; there is no escrow, by design.
 *
 * **Layout** — a cleartext header followed by AES-256-GCM ciphertext:
 * ```
 * magic "MUNINBAK" (8) | version (1) | iterations (4, BE) | salt (16) | iv (12) | ciphertext+tag
 * ```
 * The header must be cleartext (the reader needs the KDF parameters before it can derive a key), so the
 * whole header is bound as GCM **additional authenticated data**. That is what stops a downgrade
 * attack: an attacker who edits the iteration count or swaps the salt produces a tag mismatch and the
 * archive refuses to open, rather than silently decrypting under weakened parameters.
 */
object BackupArchive {
    /**
     * PBKDF2-HMAC-SHA256 iterations. PBKDF2 is used because it is the strongest KDF guaranteed present
     * on every supported Android version (Argon2/scrypt are not), and the count is set high to
     * compensate for its GPU-friendliness. Persisted in the header so an archive written today still
     * opens after this constant is raised.
     */
    const val DEFAULT_ITERATIONS = 210_000

    private const val MAGIC = "MUNINBAK"
    private const val VERSION = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val HEADER_BYTES = 8 + 1 + 4 + SALT_BYTES + IV_BYTES

    /** Seal [plaintext] into a portable, passphrase-encrypted archive. */
    fun seal(
        plaintext: ByteArray,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "a backup passphrase is required" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = header(iterations, salt, iv)

        val key = deriveKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(header) // binds the KDF parameters to the ciphertext
        return header + cipher.doFinal(plaintext)
    }

    /**
     * Open an archive sealed by [seal]. Throws [BackupArchiveException] for a wrong passphrase, a
     * tampered file, or a header that isn't ours — never a raw crypto exception, and never a partial
     * result: GCM verifies the tag before any plaintext is returned.
     */
    fun open(
        archive: ByteArray,
        passphrase: CharArray,
    ): ByteArray {
        if (archive.size <= HEADER_BYTES) throw BackupArchiveException("not a Munin backup (too short)")
        val buffer = ByteBuffer.wrap(archive)

        val magic = ByteArray(MAGIC.length).also(buffer::get)
        if (!magic.contentEquals(MAGIC.toByteArray(Charsets.US_ASCII))) {
            throw BackupArchiveException("not a Munin backup file")
        }
        val version = buffer.get().toInt()
        if (version != VERSION) throw BackupArchiveException("unsupported backup version $version")
        val iterations = buffer.int
        if (iterations <= 0) throw BackupArchiveException("corrupt backup header")
        val salt = ByteArray(SALT_BYTES).also(buffer::get)
        val iv = ByteArray(IV_BYTES).also(buffer::get)

        val header = archive.copyOfRange(0, HEADER_BYTES)
        val ciphertext = archive.copyOfRange(HEADER_BYTES, archive.size)

        val key = deriveKey(passphrase, salt, iterations)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            cipher.doFinal(ciphertext)
        } catch (e: AEADBadTagException) {
            // Indistinguishable by design: a wrong passphrase and a tampered file both land here, and
            // saying which would tell an attacker whether they had guessed the passphrase correctly.
            throw BackupArchiveException("wrong passphrase, or this backup has been altered", e)
        } catch (e: java.security.GeneralSecurityException) {
            throw BackupArchiveException("could not open backup: ${e.message}", e)
        }
    }

    private fun header(
        iterations: Int,
        salt: ByteArray,
        iv: ByteArray,
    ): ByteArray =
        ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC.toByteArray(Charsets.US_ASCII))
            .put(VERSION.toByte())
            .putInt(iterations)
            .put(salt)
            .put(iv)
            .array()

    /**
     * Derive the archive key. The intermediate raw key bytes are zeroed once copied into the
     * [SecretKeySpec]; the spec keeps its own copy that the JCE gives no way to clear, so this bounds
     * the exposure rather than eliminating it — stated plainly instead of implying the key is wiped.
     */
    private fun deriveKey(
        passphrase: CharArray,
        salt: ByteArray,
        iterations: Int,
    ): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        val raw =
            try {
                SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        return try {
            SecretKeySpec(raw, "AES")
        } finally {
            raw.fill(0)
        }
    }

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
}
