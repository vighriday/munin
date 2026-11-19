package app.munin.core.crypto

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** Where the vault stands after its last attempt to read the key material. */
sealed interface VaultRecoveryState {
    /** The key opened, or nothing has gone wrong yet. */
    data object Healthy : VaultRecoveryState

    /** The key can't be read; the user must choose on the key-recovery screen. */
    data class KeyLost(
        val reason: KeyLossReason,
    ) : VaultRecoveryState

    /** The user chose to start a fresh vault; the next open resets the key material once. */
    data object ResetConfirmed : VaultRecoveryState
}

/**
 * Holds the key-loss decision. The passphrase provider reports a lost key here instead of resetting on
 * its own; the key-recovery screen observes [state] and records the user's choice with [confirmReset].
 * A reset happens only after that explicit confirmation, exactly once.
 */
@Singleton
class VaultRecovery
    @Inject
    constructor() {
        private val _state = MutableStateFlow<VaultRecoveryState>(VaultRecoveryState.Healthy)

        val state: StateFlow<VaultRecoveryState> = _state.asStateFlow()

        /** Called by the passphrase provider when the stored key material can't be read. */
        fun reportKeyLost(reason: KeyLossReason) {
            _state.value = VaultRecoveryState.KeyLost(reason)
        }

        /** The user confirmed a fresh, empty vault. Only meaningful while the key is lost. */
        fun confirmReset() {
            _state.update { current ->
                if (current is VaultRecoveryState.KeyLost) VaultRecoveryState.ResetConfirmed else current
            }
        }

        /** Takes the confirmation, if there is one, so the reset runs once; the state returns to healthy. */
        internal fun consumeResetConfirmation(): Boolean =
            _state.compareAndSet(VaultRecoveryState.ResetConfirmed, VaultRecoveryState.Healthy)

        /**
         * The key material opened. A loss reported earlier was a passing fault and no longer holds, and a
         * reset confirmed for it no longer applies: dropping the confirmation means a later loss is
         * reported to the user again, instead of wiping the vault on a stale answer.
         */
        internal fun markOpened() {
            _state.value = VaultRecoveryState.Healthy
        }
    }
