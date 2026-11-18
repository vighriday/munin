package app.munin.core.crypto

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides whether vault access is permitted right now under the app-lock policy,
 * and is the single place the DEK unwrap consults. The rule is deliberately simple and fail-closed:
 *
 *  - app-lock **disabled** → access always permitted (the vault is still SQLCipher-encrypted and
 *    auto-locks; app-lock is an *additional* front door the user may opt into).
 *  - app-lock **enabled** → access permitted only once [AppLockState.isAuthenticated] is true (a
 *    successful, `CryptoObject`-bound biometric / device-credential prompt this session).
 *
 * Whether app-lock is enabled comes from an injected [AppLockPolicy] so `:core-crypto` needs no
 * dependency on the settings/datastore layer. Pure and synchronous → the gate is unit-testable with a
 * fake policy + state; no Android, no biometric hardware.
 */
@Singleton
class AppLockController
    @Inject
    constructor(
        private val state: AppLockState,
        private val policy: AppLockPolicy,
    ) {
        /** Whether the DEK may be unwrapped / vault opened right now. Fail-closed when gated + unauth'd. */
        fun isVaultAccessPermitted(): Boolean = !policy.isAppLockEnabled() || state.isAuthenticated

        /** Whether the UI must present an unlock prompt before showing vault content. */
        fun isUnlockRequired(): Boolean = policy.isAppLockEnabled() && !state.isAuthenticated
    }

/**
 * Supplies the current app-lock on/off setting to [AppLockController] without coupling crypto to the
 * datastore. Implemented in the composing layer over `SettingsDataStore`. Synchronous by contract —
 * the caller caches the latest value (a StateFlow read), so the gate stays allocation-free on the hot path.
 */
fun interface AppLockPolicy {
    fun isAppLockEnabled(): Boolean
}
