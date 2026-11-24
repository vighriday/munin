package app.munin.core.crypto

/**
 * The vault cannot be opened right now, for a reason that is not a programming fault. Callers that may
 * run before the vault is openable (background workers, the capture pipeline, the audit trail) catch
 * this — usually through [isVaultUnavailable], because storage layers wrap it — and defer or drop their
 * work instead of crashing.
 */
sealed class VaultUnavailableException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * The phone is locked, so the Keystore refuses the database key (it is created with
 * `setUnlockedDeviceRequired(true)`). This is a temporary state, never a broken key: nothing is reset,
 * and the vault opens normally once the user unlocks.
 */
class VaultLockedException(
    cause: Throwable? = null,
) : VaultUnavailableException("the device is locked; the vault opens after unlock", cause)

/** App lock is on and hasn't been satisfied this session, so the database key stays wrapped. */
class VaultAppLockedException : VaultUnavailableException(
    "vault is app-locked — authenticate before the DEK can be unwrapped",
)

/**
 * The stored key material can no longer be read on this phone. The vault is not reset automatically:
 * the user decides, on the key-recovery screen, whether to start a fresh vault.
 */
class VaultKeyLostException(
    val reason: KeyLossReason,
    cause: Throwable,
) : VaultUnavailableException("the vault key can't be read (${reason.name})", cause)

/** Why the stored key material became unreadable. Drives the explanation on the key-recovery screen. */
enum class KeyLossReason {
    /** The Keystore key was invalidated, for example by a change of the phone's screen lock. */
    KEY_INVALIDATED,

    /** The wrapped key file failed authentication: restored from another phone, or corrupted. */
    WRAPPED_KEY_UNREADABLE,

    /** The wrapped key file is too short to hold a key: a write was interrupted. */
    WRAPPED_KEY_TRUNCATED,

    /** This phone's Keystore cannot create a usable key at all. */
    KEYSTORE_UNUSABLE,
}

/** True when this throwable, or any cause in its chain, says the vault can't be opened right now. */
fun Throwable.isVaultUnavailable(): Boolean =
    generateSequence(this) { it.cause }.any { it is VaultUnavailableException }
