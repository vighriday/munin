package app.munin.core.crypto

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Says whether the vault can be opened right now, and lets a caller wait until it can.
 *
 * The vault opens only when the phone is unlocked (the database key requires it), the app-lock front
 * door permits access, and the key material is not lost. Code that may run before that — a worker the
 * system starts while the phone is locked, the capture pipeline, the audit trail — checks [isOpenable]
 * and defers its work instead of touching the database.
 */
@Singleton
class VaultGate
    @Inject
    constructor(
        private val deviceLock: DeviceLockProbe,
        private val unlockEvents: DeviceUnlockEvents,
        private val appLock: AppLockController,
        private val appLockState: AppLockState,
        private val recovery: VaultRecovery,
    ) {
        fun isOpenable(): Boolean =
            !deviceLock.isDeviceLocked() &&
                appLock.isVaultAccessPermitted() &&
                recovery.state.value !is VaultRecoveryState.KeyLost

        /**
         * Returns once the vault is openable. The app-lock and recovery state flows emit their current
         * value on collection, so an unlock that lands between the first check and the subscription is
         * still seen.
         */
        suspend fun awaitOpenable() {
            if (isOpenable()) return
            merge(
                unlockEvents.events(),
                appLockState.authenticated.map { },
                recovery.state.map { },
            ).first { isOpenable() }
        }
    }
