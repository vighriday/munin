package app.munin.core.crypto

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VaultRecoveryTest {
    private val recovery = VaultRecovery()

    @Test
    fun `starts healthy`() {
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.Healthy)
    }

    @Test
    fun `confirming without a lost key changes nothing`() {
        recovery.confirmReset()

        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.Healthy)
        assertThat(recovery.consumeResetConfirmation()).isFalse()
    }

    @Test
    fun `a confirmed reset is consumed exactly once`() {
        recovery.reportKeyLost(KeyLossReason.WRAPPED_KEY_TRUNCATED)
        recovery.confirmReset()
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.ResetConfirmed)

        assertThat(recovery.consumeResetConfirmation()).isTrue()
        assertThat(recovery.consumeResetConfirmation()).isFalse()
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.Healthy)
    }

    @Test
    fun `an open key clears a reported loss and a pending confirmation`() {
        recovery.reportKeyLost(KeyLossReason.KEY_INVALIDATED)
        recovery.markOpened()
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.Healthy)

        recovery.reportKeyLost(KeyLossReason.KEY_INVALIDATED)
        recovery.confirmReset()
        recovery.markOpened()
        assertThat(recovery.state.value).isEqualTo(VaultRecoveryState.Healthy)
        assertThat(recovery.consumeResetConfirmation()).isFalse()
    }
}
