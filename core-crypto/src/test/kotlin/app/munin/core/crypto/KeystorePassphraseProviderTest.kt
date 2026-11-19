package app.munin.core.crypto

import android.content.Context
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey

/**
 * Unit tests for the **crypto-open recovery boundary**.
 *
 * These prove the boundary behaviour with fakes — no Android Keystore, no SQLCipher — so they run on
 * the JVM. The real Keystore fallback ladder is exercised on-device by KeyVaultSecurityTest.
 *
 * Two rules are pinned here. A locked phone never touches the Keystore and never loses data. Unreadable
 * key material (a restore under a new Keystore key, an invalidated key, a truncated key file, a Keystore
 * that can't make keys) is reported, and the vault is reset only after the user confirms a fresh vault.
 */
class KeystorePassphraseProviderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val session = VaultSession()
    private val resetSignal = VaultResetSignal()
    private val recovery = VaultRecovery()
    private val appLock =
        AppLockController(
            // app-lock off → access always permitted
            policy = { false },
            state = AppLockState(),
        )

    /** A lock probe whose answers are scripted call by call; the last answer repeats. */
    private class ScriptedLock(vararg answers: Boolean) : DeviceLockProbe {
        private val queue = ArrayDeque(answers.toList())

        override fun isDeviceLocked(): Boolean = if (queue.size > 1) queue.removeFirst() else queue.first()
    }

    private lateinit var filesDir: File

    /** A fresh app sandbox per call: `<base>/files` for the key file, `<base>/databases` for the DB. */
    private fun context(): Context {
        filesDir = File(tmp.newFolder(), "files").also { it.mkdirs() }
        return mockk<Context>(relaxed = true).also {
            every { it.filesDir } returns filesDir
        }
    }

    private fun dbFile(): File = File(File(filesDir.parentFile, "databases").also { it.mkdirs() }, "munin.db")

    /** A KeyVault fake with a fixed, always-usable key and no Keystore. */
    private class FakeKeyVault(private val key: SecretKey, var failGeneration: Boolean = false) : KeyVault {
        var deleted = false
        var getOrCreateCalls = 0

        override fun getOrCreateKey(alias: String): SecretKey {
            getOrCreateCalls++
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

    private fun provider(
        ctx: Context,
        vault: KeyVault = FakeKeyVault(fixedKey),
        enc: Encryptor = ProgrammableEncryptor(),
        lock: DeviceLockProbe = ScriptedLock(false),
    ) = KeystorePassphraseProvider(ctx, vault, enc, session, appLock, resetSignal, lock, recovery)

    @Test
    fun `first run mints a fresh DEK, opens the session, writes the key file atomically`() {
        val ctx = context()
        val dek = provider(ctx).getOrCreatePassphrase()

        assertThat(dek).hasLength(32)
        assertThat(session.isOpen).isTrue()
        assertThat(File(ctx.filesDir, "munin.dbkey").exists()).isTrue()
        assertThat(File(ctx.filesDir, "munin.dbkey.tmp").exists()).isFalse() // temp cleaned by rename
        assertThat(resetSignal.wasReset.value).isFalse()
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.Healthy)
    }

    @Test
    fun `the same DEK is returned across calls when the key file is readable`() {
        val provider = provider(context())

        val first = provider.getOrCreatePassphrase()
        val second = provider.getOrCreatePassphrase()

        assertThat(second).isEqualTo(first) // stable identity → SQLCipher opens the same DB
        assertThat(resetSignal.wasReset.value).isFalse()
    }

    @Test
    fun `a locked device throws VaultLockedException without touching the keystore or any file`() {
        val ctx = context()
        provider(ctx).getOrCreatePassphrase() // an existing vault: key file written
        dbFile().writeText("encrypted pages")
        val vault = FakeKeyVault(fixedKey)

        assertThrows(VaultLockedException::class.java) {
            provider(ctx, vault = vault, lock = ScriptedLock(true)).getOrCreatePassphrase()
        }

        assertThat(vault.getOrCreateCalls).isEqualTo(0)
        assertThat(vault.deleted).isFalse()
        assertThat(File(ctx.filesDir, "munin.dbkey").exists()).isTrue()
        assertThat(dbFile().exists()).isTrue()
        assertThat(resetSignal.wasReset.value).isFalse()
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.Healthy)
    }

    @Test
    fun `a lock that lands during the unwrap is reported as locked, not as key loss`() {
        val ctx = context()
        provider(ctx).getOrCreatePassphrase()
        dbFile().writeText("encrypted pages")
        val enc = ProgrammableEncryptor().apply { decryptFailure = GeneralSecurityException("Device locked") }

        // Unlocked at the first check, locked by the time the failure is examined.
        assertThrows(VaultLockedException::class.java) {
            provider(ctx, enc = enc, lock = ScriptedLock(false, true)).getOrCreatePassphrase()
        }

        assertThat(File(ctx.filesDir, "munin.dbkey").exists()).isTrue()
        assertThat(dbFile().exists()).isTrue()
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.Healthy)
    }

    @Test
    fun `an unreadable wrapped key reports key loss and keeps every file`() {
        val ctx = context()
        provider(ctx).getOrCreatePassphrase()
        dbFile().writeText("encrypted pages")
        val vault = FakeKeyVault(fixedKey)
        val enc = ProgrammableEncryptor().apply { decryptFailure = AEADBadTagException("bad tag") }

        val thrown =
            assertThrows(VaultKeyLostException::class.java) {
                provider(ctx, vault = vault, enc = enc).getOrCreatePassphrase()
            }

        assertThat(thrown.reason).isEqualTo(KeyLossReason.WRAPPED_KEY_UNREADABLE)
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.KeyLost(KeyLossReason.WRAPPED_KEY_UNREADABLE))
        assertThat(File(ctx.filesDir, "munin.dbkey").exists()).isTrue()
        assertThat(dbFile().exists()).isTrue()
        assertThat(vault.deleted).isFalse()
        assertThat(resetSignal.wasReset.value).isFalse()
    }

    @Test
    fun `each kind of key loss carries its reason`() {
        val cases =
            listOf(
                GeneralSecurityException("KeyPermanentlyInvalidatedException") to KeyLossReason.KEY_INVALIDATED,
                IllegalArgumentException("envelope too short") to KeyLossReason.WRAPPED_KEY_TRUNCATED,
            )
        for ((failure, reason) in cases) {
            val ctx = context()
            provider(ctx).getOrCreatePassphrase()
            val enc = ProgrammableEncryptor().apply { decryptFailure = failure }

            val thrown =
                assertThrows(VaultKeyLostException::class.java) { provider(ctx, enc = enc).getOrCreatePassphrase() }

            assertThat(thrown.reason).isEqualTo(reason)
        }
    }

    @Test
    fun `a confirmed reset wipes the material once and opens a fresh vault`() {
        val ctx = context()
        provider(ctx).getOrCreatePassphrase()
        dbFile().writeText("encrypted pages")
        val vault = FakeKeyVault(fixedKey)
        val enc = ProgrammableEncryptor().apply { decryptFailure = AEADBadTagException("bad tag") }
        val provider = provider(ctx, vault = vault, enc = enc)
        assertThrows(VaultKeyLostException::class.java) { provider.getOrCreatePassphrase() }

        // The old key file is still unreadable when the confirmed reset runs; the reset writes a new one
        // without reading it.
        recovery.confirmReset()
        val dek = provider.getOrCreatePassphrase()

        assertThat(dek).hasLength(32)
        assertThat(dbFile().exists()).isFalse()
        assertThat(vault.deleted).isTrue()
        assertThat(resetSignal.wasReset.value).isTrue()
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.Healthy)

        // Later opens read the fresh key; nothing is deleted again.
        enc.decryptFailure = null
        vault.deleted = false
        dbFile().writeText("new pages")
        assertThat(provider.getOrCreatePassphrase()).isEqualTo(dek)
        assertThat(vault.deleted).isFalse()
        assertThat(dbFile().exists()).isTrue()
    }

    @Test
    fun `a reset confirmed for a key that reads again is dropped, so a later loss asks again`() {
        val ctx = context()
        provider(ctx).getOrCreatePassphrase()
        dbFile().writeText("encrypted pages")
        val vault = FakeKeyVault(fixedKey)
        val enc = ProgrammableEncryptor().apply { decryptFailure = AEADBadTagException("bad tag") }
        val provider = provider(ctx, vault = vault, enc = enc)
        assertThrows(VaultKeyLostException::class.java) { provider.getOrCreatePassphrase() }
        recovery.confirmReset()

        // The key reads again before the reset ran (a passing Keystore fault): nothing is deleted.
        enc.decryptFailure = null
        provider.getOrCreatePassphrase()
        assertThat(vault.deleted).isFalse()
        assertThat(dbFile().exists()).isTrue()
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.Healthy)

        // A later loss is reported again instead of wiping on the stale confirmation.
        enc.decryptFailure = AEADBadTagException("bad tag")
        assertThrows(VaultKeyLostException::class.java) { provider.getOrCreatePassphrase() }
        assertThat(vault.deleted).isFalse()
        assertThat(dbFile().exists()).isTrue()
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.KeyLost(KeyLossReason.WRAPPED_KEY_UNREADABLE))
    }

    @Test
    fun `a Keystore that cannot generate any key is reported, even after a confirmed reset`() {
        val ctx = context()
        val vault = FakeKeyVault(fixedKey, failGeneration = true)
        val provider = provider(ctx, vault = vault)

        val first = assertThrows(VaultKeyLostException::class.java) { provider.getOrCreatePassphrase() }
        assertThat(first.reason).isEqualTo(KeyLossReason.KEYSTORE_UNUSABLE)
        assertThat(vault.deleted).isFalse()

        recovery.confirmReset()
        val second = assertThrows(VaultKeyLostException::class.java) { provider.getOrCreatePassphrase() }

        assertThat(second.reason).isEqualTo(KeyLossReason.KEYSTORE_UNUSABLE)
        assertThat(vault.deleted).isTrue() // the reset was attempted once
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.KeyLost(KeyLossReason.KEYSTORE_UNUSABLE))
    }

    @Test
    fun `the failure types are recognised through wrapping causes`() {
        val wrapped = IllegalStateException("room open failed", RuntimeException("helper", VaultLockedException()))

        assertThat(wrapped.isVaultUnavailable()).isTrue()
        assertThat(IllegalStateException("unrelated").isVaultUnavailable()).isFalse()
    }
}
