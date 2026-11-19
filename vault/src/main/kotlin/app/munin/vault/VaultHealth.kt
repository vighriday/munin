package app.munin.vault

import app.munin.core.crypto.KeyLossReason
import kotlinx.coroutines.flow.StateFlow

/** The result of opening the vault once, before any screen reads from it. */
sealed interface VaultCheck {
    /** The vault opened; screens can read it. */
    data object Ready : VaultCheck

    /** The phone locked during the check; try again once it is unlocked. */
    data object Locked : VaultCheck

    /** The key material can't be read; the user decides on the key-recovery screen. */
    data class KeyLost(
        val reason: KeyLossReason,
    ) : VaultCheck
}

/**
 * The vault's health, as the UI needs it.
 *
 * The app opens the vault once through [check] before it shows any screen, so a lost key surfaces on
 * the key-recovery screen instead of failing whichever screen first queried the database.
 * [freshVaultStarted] tells Home, once, that a fresh vault replaced an unreadable one.
 */
interface VaultHealth {
    suspend fun check(): VaultCheck

    val freshVaultStarted: StateFlow<Boolean>

    fun acknowledgeFreshVault()
}
