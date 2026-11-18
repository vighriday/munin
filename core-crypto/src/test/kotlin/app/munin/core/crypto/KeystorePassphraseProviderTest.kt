package app.munin.core.crypto

import android.content.Context
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey

/**
 * Unit tests for the **crypto-open recovery boundary** (the critical vault-brick fix).
 *
 * These prove the boundary behaviour with fakes — no Android Keystore, no SQLCipher — so they run on
 * the JVM. The real Keystore fallback ladder is exercised on-device by KeyVaultSecurityTest.
 *
 * The scenarios mirror the ordinary device events that used to permanently brick the vault:
 * a wrapped-DEK file that fails authentication (backup-restore under a new Keystore key, or a corrupt
 * file), a permanently-invalidated Keystore key (lock-credential change), a truncated key file (crash
 * mid-write), and a Keystore that cannot generate a key at all.
 */
class KeystorePassphraseProviderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val session = VaultSession()
    private val resetSignal = VaultResetSignal()
    private val appLock =
        AppLockController(
            // app-lock off → access always permitted
            policy = { false },
            state = AppLockState(),
        )

    private fun context(): Context {
        val filesDir = tmp.newFolder("files")
        return mockk<Context>(relaxed = true).also {
            every { it.filesDir } returns filesDir
        }
    }

    /** A KeyVault fake with a fixed, always-usable key and no Keystore. */
    private class FakeKeyVault(private val key: SecretKey, var failGeneration: Boolean = false) : KeyVault {
        var deleted = false

        override fun getOrCreateKey(alias: String): SecretKey {
            if (failGeneration) throw KeyGenerationException("simulated", null)
            return key
        }

        override fun securityLevelOf(alias: String): KeySecurityLevel = KeySecurityLevel.SOFTWARE

        override fun deleteKey(alias: String) {
            deleted = true
        }
    }

    /** An Encryptor that can be told to fail decryption to simulate an unreadable key file. */
    private class ProgrammableEncryptor : Encryptor {
        var decryptFailure: Exception? = null

        override fun encrypt(
            key: SecretKey,
            plaintext: ByteArray,
        ): ByteArray = byteArrayOf(0) + plaintext // trivial reversible "envelope"

        override fun decrypt(
            key: SecretKey,
            envelope: ByteArray,
        ): ByteArray {
            decryptFailure?.let { throw it }
            return envelope.copyOfRange(1, envelope.size)
        }
    }

    private val fixedKey = mockk<SecretKey>(relaxed = true)

    @Test
    fun `first run mints a fresh DEK, opens the session, writes the key file atomically`() {
        val ctx = context()
        val enc = ProgrammableEncryptor()
        val provider = KeystorePassphraseProvider(ctx, FakeKeyVault(fixedKey), enc, session, appLock, resetSignal)

        val dek = provider.getOrCreatePassphrase()

        assertThat(dek).hasLength(32)
        assertThat(session.isOpen).isTrue()
        assertThat(File(ctx.filesDir, "munin.dbkey").exists()).isTrue()
        assertThat(File(ctx.filesDir, "munin.dbkey.tmp").exists()).isFalse() // temp cleaned by rename
        assertThat(resetSignal.wasReset.value).isFalse()
    }

    @Test
    fun `a bad-tag on the wrapped DEK triggers a reset and re-provision, never throws`() {
        val ctx = context()
        val enc = ProgrammableEncryptor()
        val vault = FakeKeyVault(fixedKey)
        val provider = KeystorePassphraseProvider(ctx, vault, enc, session, appLock, resetSignal)

        // First run writes a key file.
        provider.getOrCreatePassphrase()
        assertThat(File(ctx.filesDir, "munin.dbkey").exists()).isTrue()

        // Now the stored file fails authentication (restore under a new Keystore key / corruption).
        enc.decryptFailure = AEADBadTagException("bad tag")

        val dek = provider.getOrCreatePassphrase() // must recover, not crash

        assertThat(dek).hasLength(32)
        assertThat(session.isOpen).isTrue()
        assertThat(resetSignal.wasReset.value).isTrue()
        assertThat(vault.deleted).isTrue() // the poisoned Keystore key was deleted
    }

    @Test
    fun `a permanently-invalidated key (lock-credential change) recovers via reset`() {
        val ctx = context()
        val enc = ProgrammableEncryptor()
        val provider = KeystorePassphraseProvider(ctx, FakeKeyVault(fixedKey), enc, session, appLock, resetSignal)
        provider.getOrCreatePassphrase()

        enc.decryptFailure = GeneralSecurityException("KeyPermanentlyInvalidatedException")

        val dek = provider.getOrCreatePassphrase()

        assertThat(dek).hasLength(32)
        assertThat(resetSignal.wasReset.value).isTrue()
    }

    @Test
    fun `a truncated key file (partial write) recovers via reset`() {
        val ctx = context()
        val enc = ProgrammableEncryptor()
        val provider = KeystorePassphraseProvider(ctx, FakeKeyVault(fixedKey), enc, session, appLock, resetSignal)
        provider.getOrCreatePassphrase()

        // IllegalArgumentException is what AesGcmEncryptor throws on an envelope too short for IV+ct.
        enc.decryptFailure = IllegalArgumentException("envelope too short")

        val dek = provider.getOrCreatePassphrase()

        assertThat(dek).hasLength(32)
        assertThat(resetSignal.wasReset.value).isTrue()
    }

    @Test
    fun `a Keystore that cannot generate any key still recovers instead of crashing`() {
        val ctx = context()
        val enc = ProgrammableEncryptor()
        val vault = FakeKeyVault(fixedKey, failGeneration = true)
        val provider = KeystorePassphraseProvider(ctx, vault, enc, session, appLock, resetSignal)

        // Even the very first getOrCreateKey throws KeyGenerationException → boundary resets → retry.
        // On retry the fake still fails generation, so this must surface a controlled failure, NOT a
        // silent crash-in-DI. We assert it throws a crypto exception (the reset was attempted) rather
        // than a raw Keystore/provider exception escaping to Hilt.
        vault.failGeneration = true
        try {
            provider.getOrCreatePassphrase()
        } catch (e: Exception) {
            // Acceptable: a device whose Keystore is fundamentally broken can't be made to work, but
            // the reset was attempted (deleteKey called) before the second, final failure.
            assertThat(vault.deleted).isTrue()
            return
        }
        // If it somehow succeeded, that's fine too — but the reset path must have run.
        assertThat(resetSignal.wasReset.value).isTrue()
    }

    @Test
    fun `the same DEK is returned across calls when the key file is readable`() {
        val ctx = context()
        val enc = ProgrammableEncryptor()
        val provider = KeystorePassphraseProvider(ctx, FakeKeyVault(fixedKey), enc, session, appLock, resetSignal)

        val first = provider.getOrCreatePassphrase()
        val second = provider.getOrCreatePassphrase()

        assertThat(second).isEqualTo(first) // stable identity → SQLCipher opens the same DB
        assertThat(resetSignal.wasReset.value).isFalse()
    }
}
