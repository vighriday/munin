package app.munin.core.crypto

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Supplies the SQLCipher DB Encryption Key (DEK). A random 32-byte DEK is generated
 * once, sealed with a hardware-backed Keystore key (AES-GCM via [Encryptor]), and
 * persisted **wrapped** on disk. The plaintext DEK exists only transiently: it is
 * unwrapped, handed to SQLCipher, mirrored into the [VaultSession] RAM boundary, and
 * the provider's own transient copy is zeroized before this call returns. Nothing here
 * retains the plaintext DEK for the process lifetime.
 *
 * Unwrapping never destroys data on its own. A locked phone throws [VaultLockedException] and changes
 * nothing; unreadable key material throws [VaultKeyLostException] and is reset only after the user
 * confirms a fresh vault through [VaultRecovery].
 */
interface PassphraseProvider {
    /**
     * Returns a freshly-unwrapped DEK copy for the caller to hand to SQLCipher. The
     * caller MUST zeroize the returned array once SQLCipher has copied it. The same DEK
     * is also installed into [VaultSession] so the lock lifecycle can wipe it on
     * background / screen-off / panic.
     *
     * @throws VaultLockedException while the phone is locked.
     * @throws VaultKeyLostException when the key material can't be read and no reset is confirmed.
     */
    fun getOrCreatePassphrase(): ByteArray

    /**
     * The REAL Keystore backing level of the DEK-wrap key, known after the first
     * [getOrCreatePassphrase]. null until then. Lets the God View report the honest hardware level
     * (STRONGBOX/TEE/SOFTWARE) instead of assuming hardware backing.
     */
    val keySecurityLevel: KeySecurityLevel?
}

@Singleton
class KeystorePassphraseProvider
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val keyVault: KeyVault,
        private val encryptor: Encryptor,
        private val session: VaultSession,
        private val appLock: AppLockController,
        private val resetSignal: VaultResetSignal,
        private val deviceLock: DeviceLockProbe,
        private val recovery: VaultRecovery,
    ) : PassphraseProvider {
        @Volatile override var keySecurityLevel: KeySecurityLevel? = null
            private set

        private var securityLevel: KeySecurityLevel?
            get() = keySecurityLevel
            set(value) {
                keySecurityLevel = value
            }

        override fun getOrCreatePassphrase(): ByteArray {
            // App-lock gate: when app-lock is on, the DEK is unreachable until the
            // user has authenticated this session. Fail-closed — a UI that tried to read vault content
            // without a successful biometric prompt gets no plaintext, it gets this exception.
            check(appLock.isVaultAccessPermitted()) {
                "vault is app-locked — authenticate before the DEK can be unwrapped"
            }
            // A locked phone is not a broken key. The DEK-wrap key requires an unlocked device, so any
            // Keystore call now would fail, and before this check that failure was mistaken for lost
            // key material and the whole vault was reset. Refuse without touching the Keystore or a file.
            if (deviceLock.isDeviceLocked()) throw VaultLockedException()
            return try {
                unwrapOrCreate().also { recovery.markOpened() }
            } catch (e: RecoverableCryptoFailure) {
                // The phone may have locked between the check above and the unwrap: still not key loss.
                if (deviceLock.isDeviceLocked()) throw VaultLockedException(e)
                // The crypto-open recovery boundary. The key material became permanently unreadable
                // (invalidated Keystore key, bad-tag from a restored/corrupt key file, unusable Keystore,
                // or a truncated key file). The old data can no longer be decrypted on this phone, but
                // whether to start over is the user's decision: report the loss and stop, unless the user
                // has already confirmed a fresh vault on the key-recovery screen.
                if (!recovery.consumeResetConfirmation()) {
                    recovery.reportKeyLost(e.reason)
                    throw VaultKeyLostException(e.reason, e)
                }
                resetVaultMaterial()
                resetSignal.markReset()
                try {
                    unwrapOrCreate() // fresh key + fresh DEK
                } catch (fresh: RecoverableCryptoFailure) {
                    // Even a brand-new key can't be made (a fundamentally broken Keystore): report it.
                    recovery.reportKeyLost(fresh.reason)
                    throw VaultKeyLostException(fresh.reason, fresh)
                }
            }
        }

        /**
         * Unwrap the DEK (or mint one on first run), installing it into the RAM boundary and returning
         * the caller's own copy for SQLCipher. Failures that mean "the stored key material is
         * unreadable" are re-thrown as [RecoverableCryptoFailure] so the boundary above can recover;
         * anything else propagates (a genuine programming fault should not be silently reset away).
         */
        private fun unwrapOrCreate(): ByteArray {
            val key =
                try {
                    keyVault.getOrCreateKey(KEY_ALIAS)
                } catch (e: KeyGenerationException) {
                    // This device's Keystore cannot produce a usable key with the existing alias —
                    // a reset (which deletes the alias) is the only way forward.
                    throw RecoverableCryptoFailure(KeyLossReason.KEYSTORE_UNUSABLE, "key generation failed", e)
                }
            // Report the REAL backing level instead of assuming hardware. On an
            // emulator/rooted/broken Keystore the key may be SOFTWARE-backed; surfacing it here (and via
            // securityLevel, which the God View reads) keeps the "hardware-backed" claim honest rather
            // than silently accepting software backing. We do NOT hard-fail on SOFTWARE — a degraded
            // device should still work — but the level is recorded, not hidden.
            securityLevel = keyVault.securityLevelOf(KEY_ALIAS)
            val file = File(context.filesDir, PASSPHRASE_FILE)
            val dek =
                if (file.exists()) {
                    try {
                        encryptor.decrypt(key, file.readBytes())
                    } catch (e: AEADBadTagException) {
                        // Wrong key (restored file under a new Keystore key) or corrupt/truncated file.
                        throw RecoverableCryptoFailure(
                            KeyLossReason.WRAPPED_KEY_UNREADABLE,
                            "wrapped DEK failed authentication",
                            e,
                        )
                    } catch (e: GeneralSecurityException) {
                        // KeyPermanentlyInvalidatedException (lock-credential change) and friends.
                        throw RecoverableCryptoFailure(
                            KeyLossReason.KEY_INVALIDATED,
                            "wrapped DEK could not be unwrapped",
                            e,
                        )
                    } catch (e: IllegalArgumentException) {
                        // Envelope too short to hold IV+ciphertext — a partial write from a past crash.
                        throw RecoverableCryptoFailure(
                            KeyLossReason.WRAPPED_KEY_TRUNCATED,
                            "wrapped DEK file is truncated",
                            e,
                        )
                    }
                } else {
                    ByteArray(PASSPHRASE_BYTES)
                        .also { SecureRandom().nextBytes(it) }
                        .also { writeAtomically(file, encryptor.encrypt(key, it)) }
                }
            // Install the DEK into the RAM boundary so the lock lifecycle owns and can
            // zeroize it. Hand the caller its OWN copy for SQLCipher — the caller wipes
            // that copy after the native layer has taken it.
            session.open(dek.copyOf())
            return dek
        }

        /**
         * Delete every piece of poisoned/unreadable vault material so a fresh vault can be created:
         * the wrapped key file, the (now-undecryptable) SQLCipher database and its WAL/SHM sidecars,
         * and the Keystore key entry itself (so [KeyVault.getOrCreateKey] mints a new one). Best-effort
         * per file — a missing file is fine; the goal is that the next [unwrapOrCreate] starts clean.
         */
        private fun resetVaultMaterial() {
            File(context.filesDir, PASSPHRASE_FILE).delete()
            File(context.filesDir, "$PASSPHRASE_FILE$TMP_SUFFIX").delete()
            val dbDir = File(context.filesDir.parentFile, "databases")
            for (suffix in DB_FILE_SUFFIXES) {
                File(dbDir, "$DB_NAME$suffix").delete()
            }
            runCatching { keyVault.deleteKey(KEY_ALIAS) }
        }

        /**
         * Write [bytes] to [target] atomically: fully write + fsync a temp file, then rename it over the
         * target. A crash or ENOSPC mid-write can then only ever leave the temp file half-written — the
         * real key file is either the old valid one or the new valid one, never a truncated poison file
         * that bricks the next launch. Mirrors MediaBlobStore's atomic-write discipline.
         */
        private fun writeAtomically(
            target: File,
            bytes: ByteArray,
        ) {
            val tmp = File(target.parentFile, "${target.name}$TMP_SUFFIX")
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync() // durability barrier before the rename
            }
            if (!tmp.renameTo(target)) {
                // renameTo can fail if the target exists on some filesystems — replace explicitly.
                target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    error("could not atomically install the wrapped DEK file")
                }
            }
        }

        private companion object {
            const val KEY_ALIAS = "munin_db_master_key"
            const val PASSPHRASE_FILE = "munin.dbkey"
            const val TMP_SUFFIX = ".tmp"
            const val PASSPHRASE_BYTES = 32
            const val DB_NAME = "munin.db"
            val DB_FILE_SUFFIXES = listOf("", "-wal", "-shm", "-journal")
        }
    }

/**
 * Internal signal that the stored vault key material is permanently unreadable and the only forward
 * path is a vault reset. Never escapes [KeystorePassphraseProvider] — the recovery boundary catches it
 * and turns it into a [VaultKeyLostException] carrying [reason].
 */
private class RecoverableCryptoFailure(
    val reason: KeyLossReason,
    message: String,
    cause: Throwable,
) : Exception(message, cause)
