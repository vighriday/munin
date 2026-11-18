package app.munin.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricPrompt
import app.munin.core.common.MuninLogger
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * A dedicated **user-authentication-required** Keystore key that anchors the app-lock biometric prompt
 * to hardware. It is SEPARATE from the DEK-wrap master key on purpose: the DEK-wrap key is
 * `setUnlockedDeviceRequired` (not auth-required) because the always-on background capture service must
 * be able to open the vault without a prompt. Making that key auth-required would break capture. This
 * key exists ONLY to gate the app-lock CryptoObject, so a successful [BiometricPrompt] is provably
 * required — the OS will not initialise a `Cipher` from this key until the user authenticates, so the
 * app-lock unlock is no longer a boolean the UI could flip on its own.
 *
 * The cipher does no real encryption of app data; its VALUE is that constructing an initialised cipher
 * from an auth-required key is only possible after a genuine hardware-mediated authentication. That
 * authentication is what we require before flipping [app.munin.core.crypto.AppLockState].
 */
object AppLockKey {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "munin_app_lock_key"
    private const val TRANSFORMATION =
        "${KeyProperties.KEY_ALGORITHM_AES}/${KeyProperties.BLOCK_MODE_CBC}/${KeyProperties.ENCRYPTION_PADDING_PKCS7}"

    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    /**
     * Build a [BiometricPrompt.CryptoObject] whose cipher is initialised from the auth-required key.
     * Returns null if the device/Keystore cannot support an auth-bound key (the caller then falls back
     * to a real-prompt-result gate, which is still fail-closed — never UI state alone). A
     * [KeyPermanentlyInvalidatedException] (biometrics enrolled/removed) rotates the key and retries.
     *
     * The null path is now **logged loudly**: a transient Keystore fault and a
     * genuinely crypto-incapable device both produce null, and silently running app-lock unanchored
     * forever should at least be observable. We still fall back rather than block, because a device that
     * truly cannot build an auth-required key must remain unlockable — but the log makes a persistent
     * "no crypto anchor" condition visible instead of invisible.
     */
    fun cryptoObject(logger: MuninLogger? = null): BiometricPrompt.CryptoObject? =
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            BiometricPrompt.CryptoObject(cipher)
        } catch (e: KeyPermanentlyInvalidatedException) {
            // Biometric set changed → the key is dead. Rotate and retry once.
            runCatching {
                keyStore.deleteEntry(ALIAS)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
                BiometricPrompt.CryptoObject(cipher)
            }.getOrElse {
                logger?.w(TAG, "app-lock crypto key rotation failed → falling back to prompt-result gate", it)
                null
            }
        } catch (e: Exception) {
            // Device without a usable auth-required key path — caller falls back to a real prompt result.
            // Logged so a persistent (vs one-off) unanchored state is diagnosable, not silent.
            logger?.w(TAG, "app-lock crypto object unavailable → falling back to prompt-result gate", e)
            null
        }

    private const val TAG = "AppLockKey"

    private fun getOrCreateKey(): SecretKey {
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_CBC)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_PKCS7)
                // The whole point: the key is unusable until the user authenticates, so a
                // Cipher.init succeeding INSIDE the BiometricPrompt is cryptographic proof of a genuine,
                // hardware-mediated unlock — not a boolean the UI set.
                .setUserAuthenticationRequired(true)
                .build(),
        )
        return generator.generateKey()
    }
}
