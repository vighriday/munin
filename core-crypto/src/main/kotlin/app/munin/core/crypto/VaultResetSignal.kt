package app.munin.core.crypto

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Records that the vault had to be **reset** because its key material became permanently unreadable —
 * a lock-credential change that invalidated the Keystore key, a backup-restore that copied the wrapped
 * DEK file but not the (non-exportable) Keystore key, a truncated key file from a crash mid-write, or a
 * device whose Keystore cannot generate a usable key at all.
 *
 * When that happens the [PassphraseProvider] recovery boundary deletes the poisoned key material and
 * the (now-undecryptable) database, then re-provisions a fresh empty vault, so the app **opens** instead
 * of crash-looping forever with all memories permanently inaccessible. The trade-off is honest and
 * unavoidable: the old encrypted memories were already unrecoverable (the key that could decrypt them is
 * gone); resetting simply lets the user keep using the app going forward. This holder lets the UI tell
 * the user their memories were lost, rather than pretending nothing happened.
 *
 * It lives in the crypto module (no DB dependency) and is a process-lifetime singleton; the reset is a
 * one-time event per launch, latched until the UI acknowledges it.
 */
@Singleton
class VaultResetSignal
    @Inject
    constructor() {
        private val _wasReset = MutableStateFlow(false)

        /** True once the vault was reset this process. The UI observes this to warn the user. */
        val wasReset: StateFlow<Boolean> = _wasReset.asStateFlow()

        /** Called by the recovery boundary after a reset actually happened. */
        fun markReset() {
            _wasReset.value = true
        }

        /** Called by the UI once it has shown the "memories were reset" notice. */
        fun acknowledge() {
            _wasReset.value = false
        }
    }
