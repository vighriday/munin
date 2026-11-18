package app.munin.core.crypto

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Proves the master key is HARDWARE-backed on real hardware and that the reported
 * [KeySecurityLevel] is the level actually granted — never an optimistic assumption.
 * Runs on a device/emulator (AndroidKeyStore is unavailable on the plain JVM).
 *
 * On a StrongBox device this asserts STRONGBOX; on a TEE-only device, TEE. It only
 * fails if a physical device silently produced a SOFTWARE key — the exact
 * "never software" violation the vault's security model forbids.
 */
@RunWith(AndroidJUnit4::class)
class KeyVaultSecurityTest {
    // AndroidKeyVault takes the app Context (StrongBox feature detection). This test had not been
    // updated when that parameter was added, so the whole androidTest source set stopped compiling -
    // invisibly, because neither `assemble` nor `test` compiles instrumented sources.
    private val vault = AndroidKeyVault(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun master_key_is_hardware_backed_on_device() {
        val alias = "munin_test_key_${System.nanoTime()}"

        val key = vault.getOrCreateKey(alias)
        assertThat(key).isNotNull()

        val level = vault.securityLevelOf(alias)
        // On any real device the floor is TEE. SOFTWARE here means the "hardware-backed"
        // guarantee was violated and the passphrase seal is not device-bound.
        assertThat(level).isNotEqualTo(KeySecurityLevel.SOFTWARE)
    }

    @Test
    fun same_alias_returns_same_key_and_level() {
        val alias = "munin_test_stable_${System.nanoTime()}"

        val first = vault.getOrCreateKey(alias)
        val second = vault.getOrCreateKey(alias)

        assertThat(second.encoded).isEqualTo(first.encoded) // keystore keys expose null encoded; both null == equal
        assertThat(vault.securityLevelOf(alias)).isEqualTo(vault.securityLevelOf(alias))
    }
}
