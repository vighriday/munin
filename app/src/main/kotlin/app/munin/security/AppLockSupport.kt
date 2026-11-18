package app.munin.security

import android.content.Context
import androidx.biometric.BiometricManager

/**
 * Strong biometric OR device credential — the user always has a way in, and both are hardware-anchored
 * authenticators (no "weak" face unlock, no UI-only bypass). Shared by the prompt ([BiometricGate]) and
 * the capability probe below so they can never drift apart: offering a lock the device cannot satisfy
 * would leave the user unable to open their own vault.
 */
internal const val APP_LOCK_AUTHENTICATORS =
    BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL

/**
 * Whether this device can actually satisfy an app-lock prompt (has a usable biometric or a screen
 * lock). Settings uses this to disable the app-lock toggle, with the reason shown, instead of letting
 * the user arm a lock that can never be opened.
 */
internal fun isAppLockSupported(context: Context): Boolean =
    BiometricManager.from(context).canAuthenticate(APP_LOCK_AUTHENTICATORS) ==
        BiometricManager.BIOMETRIC_SUCCESS
