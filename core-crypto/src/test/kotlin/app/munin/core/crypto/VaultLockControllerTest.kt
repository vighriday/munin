package app.munin.core.crypto

import android.content.Context
import app.munin.core.common.MuninLogger
import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import org.junit.Test

/**
 * Proves the capture-aware backgrounding rule (the fix for the on-device crash where locking on
 * background closed the SQLCipher connection while the background capture service was still writing,
 * throwing "connection pool has been closed"). The decision is pure; Context is only used by start(),
 * which these tests never call, so a mock Context suffices.
 */
class VaultLockControllerTest {
    private val context = mockk<Context>(relaxed = true)

    private val noopLogger =
        object : MuninLogger {
            override fun d(
                tag: String,
                message: String,
            ) = Unit

            override fun i(
                tag: String,
                message: String,
            ) = Unit

            override fun w(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit

            override fun e(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit
        }

    private fun controller(
        captureActive: Boolean,
        session: VaultSession = VaultSession(),
        appLock: AppLockState = AppLockState(),
    ): Pair<VaultLockController, VaultSession> {
        val c =
            VaultLockController(
                context = context,
                session = session,
                appLockState = appLock,
                captureProbe = CaptureActivityProbe { captureActive },
                logger = noopLogger,
            )
        return c to session
    }

    @Test
    fun `backgrounding while capture is active does NOT lock (keeps the vault open for the service)`() {
        val (c, session) = controller(captureActive = true)
        session.open(byteArrayOf(1, 2, 3, 4))

        val locked = c.onBackgrounded()

        assertThat(locked).isFalse()
        assertThat(session.isOpen).isTrue() // vault stayed open → capture can keep writing
    }

    @Test
    fun `backgrounding while capture is OFF locks aggressively (original behavior)`() {
        val (c, session) = controller(captureActive = false)
        session.open(byteArrayOf(5, 5, 5, 5))

        val locked = c.onBackgrounded()

        assertThat(locked).isTrue()
        assertThat(session.isOpen).isFalse() // vault locked → RAM window shrunk
    }

    @Test
    fun `backgrounding does NOT close the connection even with capture off — avoids the Start-then-switch race`() {
        // Device-proof reverted the close-on-background: the "Start capture → switch to Instagram"
        // flow races the capture-activity probe (mirrored from a StateFlow), so onStop can see capture
        // false right after Start; closing then crashed the capture pipeline's next insert on a closed
        // SQLCipher pool. Background must keep the connection open regardless; page-cache eviction happens
        // on screen-off, where no capture write can race. The DEK is still wiped either way.
        val session = VaultSession()
        var closed = false
        session.registerCloseable { closed = true }
        val (c, _) = controller(captureActive = false, session = session)
        session.open(byteArrayOf(9, 9, 9, 9))

        c.onBackgrounded()

        assertThat(closed).isFalse() // connection stays open → no closed-pool crash on a racing write
        assertThat(session.isOpen).isFalse() // but the DEK IS wiped — the security guarantee holds
    }

    @Test
    fun `backgrounding while capture ACTIVE keeps the connection open`() {
        val session = VaultSession()
        var closed = false
        session.registerCloseable { closed = true }
        val (c, _) = controller(captureActive = true, session = session)
        session.open(byteArrayOf(7, 7, 7, 7))

        c.onBackgrounded()

        assertThat(closed).isFalse() // must stay open for the background capture writer
    }

    @Test
    fun `backgrounding with capture off also clears app-lock auth`() {
        val appLock = AppLockState().apply { markAuthenticated() }
        val (c, _) = controller(captureActive = false, appLock = appLock)

        c.onBackgrounded()

        assertThat(appLock.isAuthenticated).isFalse() // re-prompt on return
    }

    @Test
    fun `backgrounding with capture active leaves app-lock auth untouched`() {
        val appLock = AppLockState().apply { markAuthenticated() }
        val (c, _) = controller(captureActive = true, appLock = appLock)

        c.onBackgrounded()

        assertThat(appLock.isAuthenticated).isTrue() // still authenticated; we didn't lock
    }
}
