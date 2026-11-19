package app.munin.core.crypto

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class VaultGateTest {
    private var locked = false
    private var appLockOn = false
    private val unlocks = MutableSharedFlow<Unit>()
    private val appLockState = AppLockState()
    private val recovery = VaultRecovery()

    private val gate =
        VaultGate(
            deviceLock = { locked },
            unlockEvents = { unlocks },
            appLock = AppLockController(state = appLockState, policy = { appLockOn }),
            appLockState = appLockState,
            recovery = recovery,
        )

    @Test
    fun `openable when unlocked, app-lock permits and the key is healthy`() {
        assertThat(gate.isOpenable()).isTrue()
    }

    @Test
    fun `not openable while the device is locked`() {
        locked = true

        assertThat(gate.isOpenable()).isFalse()
    }

    @Test
    fun `not openable while app-locked and unauthenticated`() {
        appLockOn = true

        assertThat(gate.isOpenable()).isFalse()
    }

    @Test
    fun `not openable while the key is lost, openable again once a reset is confirmed`() {
        recovery.reportKeyLost(KeyLossReason.KEY_INVALIDATED)
        assertThat(gate.isOpenable()).isFalse()

        recovery.confirmReset()

        assertThat(gate.isOpenable()).isTrue()
    }

    @Test
    fun `awaitOpenable resumes after an unlock event`() =
        runTest {
            locked = true
            val waiting = async { gate.awaitOpenable() }
            runCurrent()
            assertThat(waiting.isCompleted).isFalse()

            locked = false
            unlocks.emit(Unit)
            runCurrent()

            assertThat(waiting.isCompleted).isTrue()
        }

    @Test
    fun `awaitOpenable resumes after app-lock authentication`() =
        runTest {
            appLockOn = true
            val waiting = async { gate.awaitOpenable() }
            runCurrent()
            assertThat(waiting.isCompleted).isFalse()

            appLockState.markAuthenticated()
            runCurrent()

            assertThat(waiting.isCompleted).isTrue()
        }

    @Test
    fun `awaitOpenable returns at once when already openable`() =
        runTest {
            gate.awaitOpenable() // completes without any event
        }
}
