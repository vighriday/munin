package app.munin.core.crypto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.munin.core.common.MuninLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Drives [VaultSession.lock] on every event that should tear down the RAM boundary:
 * the app going to the background (`ON_STOP`) and the screen turning off. This is the
 * "aggressive auto-lock / lock-on-screen-off/background" mitigation the vault
 * relies on to shrink the live-RAM-capture window to near-zero.
 *
 * **Capture-aware (critical).** Munin's capture runs as a background service *while Munin itself is
 * backgrounded* — capturing the reels of OTHER apps means Munin is never in the foreground during a
 * capture session. So `onStop` firing does NOT imply "user walked away, tear everything down": it may
 * simply mean the user switched to Instagram and capture is now actively writing spans/audit rows to
 * the vault. Closing the DB connection then crashes the capture service (pool-closed on the next
 * write). Therefore, while [captureProbe] reports capture active, backgrounding does NOT lock — the
 * vault must stay open for the service. When capture is OFF, backgrounding locks aggressively as
 * before. Screen-off and panic always lock (capture cannot run with the screen off).
 *
 * Call [start] once from the Application. Idempotent.
 */
@Singleton
class VaultLockController
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val session: VaultSession,
        private val appLockState: AppLockState,
        private val captureProbe: CaptureActivityProbe,
        private val logger: MuninLogger,
    ) {
        @Volatile private var started = false

        // Lock the session AND clear the app-lock auth, so returning to the app re-prompts (when
        // app-lock is enabled) instead of silently reusing a stale unlock. [closeConnections] tears
        // down the live DB connection too — only safe when capture cannot be running (screen-off/panic).
        private fun lockAndDeauth(closeConnections: Boolean) {
            session.lock(closeConnections = closeConnections)
            appLockState.clear()
        }

        private val screenOffReceiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context?,
                    intent: Intent?,
                ) {
                    if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                        // Screen off ⇒ a11y capture cannot run (needs the screen on) ⇒ safe to fully
                        // lock AND close the connection, evicting the decrypted page cache from RAM.
                        //
                        // Race note: the a11y service also fires on ACTION_SCREEN_OFF
                        // to finalize the open reel's span, with no cross-receiver ordering. Two bounded
                        // outcomes, both accepted: (a) if finalize wins after this close, that single
                        // in-flight span's write reopens the DB on demand (by the factory's design) and
                        // completes — no data loss, and the connection is re-closed on the next lock; the
                        // decrypted-page window is one screen-off long. (b) If close wins, the span is
                        // dropped — a tolerable single-reel loss at a hard privacy boundary. We do NOT
                        // couple the two module receivers to force an order: that coupling is more fragile
                        // (and more capture-breaking) than the bounded residual. The DEK wipe — the actual
                        // RAM-boundary guarantee — always happens regardless of who wins.
                        logger.d(TAG, "screen off → locking vault + closing connection")
                        lockAndDeauth(closeConnections = true)
                    }
                }
            }

        private val backgroundObserver =
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) {
                    if (onBackgrounded()) {
                        logger.d(TAG, "app backgrounded (capture off) → locking vault session")
                    } else {
                        logger.d(TAG, "app backgrounded but capture is active → keeping vault open")
                    }
                }
            }

        /**
         * Handle the app moving to the background. Locks the vault UNLESS capture is active (in which
         * case the vault must stay open for the background capture service). Returns true iff it locked.
         * Extracted + internal so the capture-aware decision is unit-testable without the Android
         * lifecycle/receiver plumbing.
         */
        internal fun onBackgrounded(): Boolean {
            if (captureProbe.isCaptureActive()) return false
            // Wipe the DEK (the security guarantee) but do NOT close the connection on background.
            //
            // We tried closing here when the probe reports capture OFF (to evict
            // the decrypted page cache). Testing on a real phone showed why that is unsafe: the
            // "Start capture → immediately switch to Instagram" flow — the PRIMARY use case — races the
            // capture-activity probe. `isCaptureActive` is mirrored from a StateFlow through an app-scoped
            // collector, so right after Start there is a window where onStop sees it still false; closing
            // then made the capture pipeline's next audit/span insert hit a closed SQLCipher pool and
            // CRASH (IllegalStateException: connection pool has been closed). A crash on the main flow is
            // strictly worse than a resident page cache, and the probe cannot be made race-free cheaply.
            // So background keeps the connection open (the original, correct posture); the page-cache
            // eviction still happens on SCREEN-OFF, where capture provably cannot run and there is no
            // writer to race. Closing on background is therefore intentionally not done.
            lockAndDeauth(closeConnections = false)
            return true
        }

        fun start() {
            if (started) return
            synchronized(this) {
                if (started) return
                ProcessLifecycleOwner.get().lifecycle.addObserver(backgroundObserver)
                context.registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
                started = true
                logger.d(TAG, "vault lock controller armed (background + screen-off)")
            }
        }

        private companion object {
            const val TAG = "VaultLockController"
        }
    }

/**
 * Reports whether background capture is currently running, so [VaultLockController] can keep the vault
 * open while a capture session writes. A tiny functional interface (like [AppLockPolicy]) so crypto
 * needs no dependency on the recorder; the composing layer implements it over the capture state.
 */
fun interface CaptureActivityProbe {
    fun isCaptureActive(): Boolean
}
