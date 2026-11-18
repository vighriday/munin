package app.munin.security

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.munin.R
import app.munin.core.common.MuninLogger
import app.munin.core.crypto.AppLockState

/**
 * The Android front door for app-lock. Presents a `BiometricPrompt` that accepts
 * a strong biometric **or** the device credential (PIN/pattern/password), and on success flips
 * [AppLockState] so the DEK unwrap is permitted this session.
 *
 * **CryptoObject-bound.** When the caller supplies a [BiometricPrompt.CryptoObject] built
 * from the user-auth-required [AppLockKey], authentication is cryptographically anchored to the hardware
 * Keystore: the OS will not hand back an initialised cipher unless a genuine, hardware-mediated unlock
 * happened, and this gate refuses the success if that cipher is absent. So a caller cannot "skip" the
 * prompt and still obtain vault plaintext — the DEK gate ([app.munin.core.crypto.AppLockController])
 * refuses until [AppLockState.markAuthenticated] is set, and only a verified crypto-bound success calls
 * it. On a device that cannot supply an auth-bound key (crypto object is null), we fall back to gating
 * on a genuine prompt RESULT — still fail-closed, never UI state alone, just without the crypto anchor.
 *
 * Lives in `:app` (needs the Activity + the androidx.biometric dependency); the *policy* it enforces is
 * the framework-free `:core-crypto` gate, which is unit-tested independently.
 */
class BiometricGate(
    private val state: AppLockState,
    private val logger: MuninLogger,
) {
    /** Whether this device can actually satisfy an app-lock prompt (has biometrics or a device credential). */
    fun canAuthenticate(activity: FragmentActivity): Boolean =
        BiometricManager.from(activity).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    /**
     * Show the unlock prompt. [onResult] receives true iff authentication succeeded (and [AppLockState]
     * has been marked). On failure/cancel the vault stays locked — fail-closed.
     */
    fun prompt(
        activity: FragmentActivity,
        cryptoObject: BiometricPrompt.CryptoObject?,
        onResult: (Boolean) -> Unit,
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val callback =
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    // When a CryptoObject was supplied, require the result to carry a
                    // genuinely-unlocked cipher — proof the OS mediated a real hardware authentication,
                    // not a spoofed callback. If we asked for crypto-binding but got none back, refuse.
                    if (cryptoObject != null && result.cryptoObject?.cipher == null) {
                        logger.w(TAG, "app-lock success lacked the bound cipher — refusing (fail-closed)")
                        onResult(false)
                        return
                    }
                    // A genuine, crypto-bound success is the ONLY path that unlocks the vault.
                    state.markAuthenticated()
                    logger.i(TAG, "app-lock authenticated — vault access permitted this session")
                    onResult(true)
                }

                override fun onAuthenticationError(
                    errorCode: Int,
                    errString: CharSequence,
                ) {
                    logger.w(TAG, "app-lock auth error [$errorCode] — vault stays locked")
                    onResult(false)
                }
            }

        val prompt = BiometricPrompt(activity, executor, callback)
        // A CryptoObject is incompatible with DEVICE_CREDENTIAL below API 30, so when we bind a crypto
        // object we ask for BIOMETRIC_STRONG only (and must therefore offer a negative button). Without
        // one, we keep the biometric-OR-device-credential set so the user always has a way in.
        val infoBuilder =
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(activity.getString(R.string.lock_prompt_title))
                .setSubtitle(activity.getString(R.string.lock_prompt_subtitle))
        val info =
            if (cryptoObject != null) {
                infoBuilder
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .setNegativeButtonText(activity.getString(R.string.lock_prompt_cancel))
                    .build()
            } else {
                infoBuilder.setAllowedAuthenticators(AUTHENTICATORS).build()
            }

        try {
            if (cryptoObject != null) {
                prompt.authenticate(info, cryptoObject)
            } else {
                prompt.authenticate(info)
            }
        } catch (e: Exception) {
            // A malformed prompt config (e.g. crypto object + unsupported authenticator combo on an odd
            // OEM build) must fail closed, not crash the unlock screen.
            logger.w(TAG, "biometric prompt failed to start — vault stays locked: ${e.message}")
            onResult(false)
        }
    }

    private companion object {
        const val TAG = "BiometricGate"

        // Shared with the Settings capability probe so the prompt and the toggle can never disagree
        // about what this device supports (see AppLockSupport.kt).
        const val AUTHENTICATORS = APP_LOCK_AUTHENTICATORS
    }
}
