package app.munin.core.crypto

import java.util.concurrent.atomic.AtomicBoolean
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
 */
@Singleton
class AppLockState
    @Inject
    constructor() {
        private val authenticated = AtomicBoolean(false)

        /** True once the user has authenticated this session (or app-lock is not gating — see controller). */
        val isAuthenticated: Boolean get() = authenticated.get()

        /** Record a successful, crypto-bound authentication. Only the biometric layer calls this. */
        fun markAuthenticated() {
            authenticated.set(true)
        }

        /** Clear authentication — called on background/screen-off so the app re-prompts on return. */
        fun clear() {
            authenticated.set(false)
        }
    }
