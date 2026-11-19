package app.munin.core.crypto

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app-lock gate. When app-lock is enabled, the vault must not hand out the
 * DEK until the user has authenticated (biometric or device credential) **this foreground session**.
 * This holds that single authenticated bit; the biometric layer flips it on a successful, crypto-bound
 * prompt, and the lock lifecycle clears it on background/screen-off so re-entering the app re-prompts.
 *
 * Kept as a tiny, framework-free holder so the *gate logic* is unit-testable with no Android biometric
 * APIs; the actual prompt lives in the Android layer and is the only thing that may call [markAuthenticated].
 * The bit is a [StateFlow] so [VaultGate] can wait for authentication instead of polling.
 */
@Singleton
class AppLockState
    @Inject
    constructor() {
        private val _authenticated = MutableStateFlow(false)

        /** The authenticated bit as a flow; emits on every change. */
        val authenticated: StateFlow<Boolean> = _authenticated.asStateFlow()

        /** True once the user has authenticated this session (or app-lock is not gating — see controller). */
        val isAuthenticated: Boolean get() = _authenticated.value

        /** Record a successful, crypto-bound authentication. Only the biometric layer calls this. */
        fun markAuthenticated() {
            _authenticated.value = true
        }

        /** Clear authentication — called on background/screen-off so the app re-prompts on return. */
        fun clear() {
            _authenticated.value = false
        }
    }
