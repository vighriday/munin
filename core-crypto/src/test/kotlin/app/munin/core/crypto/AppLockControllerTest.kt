package app.munin.core.crypto

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Proves the app-lock gate is fail-closed: when app-lock is enabled the vault
 * is unreachable until a genuine authentication marks [AppLockState]. Pure JVM — no Android, no
 * biometric hardware; the framework prompt is tested on-device separately.
 */
class AppLockControllerTest {
    private fun controller(
        appLockEnabled: Boolean,
        state: AppLockState = AppLockState(),
    ): Pair<AppLockController, AppLockState> {
        val c = AppLockController(state, AppLockPolicy { appLockEnabled })
        return c to state
    }

    @Test
    fun `app-lock disabled — access always permitted, no prompt`() {
        val (c, _) = controller(appLockEnabled = false)
        assertThat(c.isVaultAccessPermitted()).isTrue()
        assertThat(c.isUnlockRequired()).isFalse()
    }

    @Test
    fun `app-lock enabled but not authenticated — access denied, prompt required`() {
        val (c, _) = controller(appLockEnabled = true)
        assertThat(c.isVaultAccessPermitted()).isFalse()
        assertThat(c.isUnlockRequired()).isTrue()
    }

    @Test
    fun `app-lock enabled and authenticated — access permitted, no prompt`() {
        val (c, state) = controller(appLockEnabled = true)
        state.markAuthenticated()
        assertThat(c.isVaultAccessPermitted()).isTrue()
        assertThat(c.isUnlockRequired()).isFalse()
    }

    @Test
    fun `clearing auth re-locks — a backgrounded app requires re-authentication`() {
        val (c, state) = controller(appLockEnabled = true)
        state.markAuthenticated()
        state.clear()
        assertThat(c.isVaultAccessPermitted()).isFalse()
        assertThat(c.isUnlockRequired()).isTrue()
    }

    @Test
    fun `state defaults to unauthenticated (fail-closed at startup)`() {
        assertThat(AppLockState().isAuthenticated).isFalse()
    }
}
