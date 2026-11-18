package app.munin.core.crypto

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where the Android Keystore actually placed a key. We report this honestly rather
 * than assuming hardware backing: on a device without a Secure Element the master key
 * lands in the TEE, and on an emulator or a Keystore without TEE it may be software.
 * The "hardware-backed" guarantee is only true for [STRONGBOX]/[TEE].
 */
enum class KeySecurityLevel {
    /** Dedicated tamper-resistant Secure Element (CC EAL-grade). Strongest. */
    STRONGBOX,

    /** Trusted Execution Environment — hardware-isolated but not a discrete SE. */
    TEE,

    /** No hardware isolation available (emulator / legacy Keystore). Weakest. */
    SOFTWARE,
}

/**
 * Hardware-backed key management. Keys are generated in and never leave the Android
 * Keystore. Generation prefers StrongBox and gracefully falls back to the TEE when the
 * device has no Secure Element; the level actually obtained is queryable via
 * [securityLevelOf] so callers never over-claim isolation they did not get.
 */
interface KeyVault {
    /** Returns the AES key for [alias], creating a non-exportable one if absent. */
    fun getOrCreateKey(alias: String): SecretKey

    /** The isolation level the Keystore actually granted the key at [alias]. */
    fun securityLevelOf(alias: String): KeySecurityLevel

    /**
     * Deletes the key at [alias] from the Keystore. Used by the crypto-open recovery boundary when the
     * stored key is unusable/invalidated and the vault must be reset. A missing entry is a no-op.
     */
    fun deleteKey(alias: String)
}

@Singleton
class AndroidKeyVault
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : KeyVault {
        private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        private val hasStrongBox: Boolean
            get() =
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                    context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

        override fun getOrCreateKey(alias: String): SecretKey {
            (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

            // Generation fallback ladder — try the strongest backing this device actually supports and
            // step down on each failure, so the long tail (no Secure Element, an OEM Keystore that
            // rejects attestation, a broken/soft Keystore) never turns into an uncaught crash on the
            // one operation the whole vault depends on. StrongBox is gated on the hardware feature so we
            // don't even attempt it where it will certainly fail. The security level actually obtained
            // is reported honestly via securityLevelOf — we degrade, we do not lie about the level.
            val attempts =
                buildList {
                    if (hasStrongBox) add(KeySpecProfile(strongBox = true, attestation = true))
                    add(KeySpecProfile(strongBox = false, attestation = true))
                    // Some OEM/older Keystores throw on setAttestationChallenge — retry without it.
                    add(KeySpecProfile(strongBox = false, attestation = false))
                }
            var last: Exception? = null
            for (profile in attempts) {
                try {
                    return generate(alias, profile)
                } catch (e: StrongBoxUnavailableException) {
                    last = e // feature said yes but the SE refused — fall through to TEE
                } catch (e: ProviderException) {
                    last = e // attestation/provider fault on the long tail — try a weaker profile
                } catch (e: java.security.GeneralSecurityException) {
                    last = e
                }
            }
            // Every hardware/attestation profile failed. Surface a typed failure the crypto-open
            // recovery boundary catches — it never reaches the DI graph as an unhandled crash.
            throw KeyGenerationException(
                "Keystore key generation failed for '$alias' after ${attempts.size} attempts",
                last,
            )
        }

        override fun securityLevelOf(alias: String): KeySecurityLevel {
            val key = getOrCreateKey(alias)
            val factory = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE)
            val info = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
            return info.toSecurityLevel()
        }

        override fun deleteKey(alias: String) {
            if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        }

        private fun generate(
            alias: String,
            profile: KeySpecProfile,
        ): SecretKey {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val builder =
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(AES_KEY_SIZE)
                    // Master key is usable only while the device is unlocked — the vault DEK is
                    // reachable only in an unlocked session (see @VaultSessionScope).
                    .setUnlockedDeviceRequired(true)
                    .setIsStrongBoxBacked(profile.strongBox)
            if (profile.attestation) {
                // Bind an attestation challenge so a later integrity check *could* verify the key was
                // generated in this device's Keystore. Some OEM Keystores throw on this — the ladder
                // retries without it rather than hard-failing the vault open.
                builder.setAttestationChallenge(attestationChallenge())
            }
            generator.init(builder.build())
            return generator.generateKey()
        }

        private fun attestationChallenge(): ByteArray =
            ByteArray(ATTESTATION_CHALLENGE_BYTES).also { SecureRandom().nextBytes(it) }

        private fun KeyInfo.toSecurityLevel(): KeySecurityLevel {
            // API 31+ reports the exact backing; StrongBox vs TEE is distinguishable there.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                return when (securityLevel) {
                    KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeySecurityLevel.STRONGBOX
                    KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> KeySecurityLevel.TEE
                    KeyProperties.SECURITY_LEVEL_SOFTWARE -> KeySecurityLevel.SOFTWARE
                    else -> KeySecurityLevel.SOFTWARE
                }
            }
            // API 29/30 only exposes a hardware/software bit — cannot tell StrongBox from TEE,
            // so we report the honest floor: hardware-isolated is TEE, otherwise SOFTWARE.
            @Suppress("DEPRECATION")
            return if (isInsideSecureHardware) KeySecurityLevel.TEE else KeySecurityLevel.SOFTWARE
        }

        private companion object {
            const val ANDROID_KEYSTORE = "AndroidKeyStore"
            const val AES_KEY_SIZE = 256
            const val ATTESTATION_CHALLENGE_BYTES = 32
        }
    }

/** One rung of the key-generation fallback ladder. */
private data class KeySpecProfile(
    val strongBox: Boolean,
    val attestation: Boolean,
)

/**
 * Thrown when EVERY key-generation profile (StrongBox → TEE → TEE-without-attestation) failed on this
 * device. It is a typed signal for the crypto-open recovery boundary ([PassphraseProvider]) to catch
 * and turn into a controlled vault reset, rather than letting a raw Keystore exception escape into the
 * Hilt provider graph and crash the app on every launch forever.
 */
class KeyGenerationException(message: String, cause: Throwable?) : Exception(message, cause)
