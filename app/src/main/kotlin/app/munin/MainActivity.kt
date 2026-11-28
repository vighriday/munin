package app.munin

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.munin.core.common.MuninLogger
import app.munin.core.crypto.AppLockController
import app.munin.core.crypto.AppLockState
import app.munin.core.crypto.VaultRecovery
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.ui.theme.MuninTheme
import app.munin.core.ui.window.LocalWindowSize
import app.munin.core.ui.window.currentWindowSize
import app.munin.navigation.MuninNavHost
import app.munin.onboarding.OnboardingScreen
import app.munin.onboarding.OnboardingViewModel
import app.munin.security.BiometricGate
import app.munin.security.KeyLostScreen
import app.munin.security.LockedScreen
import app.munin.vault.VaultCheck
import app.munin.vault.VaultHealth
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The single Activity host. Renders the Compose UI tree inside the app theme. Extends [FragmentActivity]
 * (a `ComponentActivity` subclass) because `BiometricPrompt` requires it.
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var appLockState: AppLockState

    @Inject lateinit var appLockController: AppLockController

    @Inject lateinit var logger: MuninLogger

    @Inject lateinit var vaultHealth: VaultHealth

    @Inject lateinit var vaultRecovery: VaultRecovery

    @Inject lateinit var settings: SettingsDataStore

    private val biometricGate by lazy { BiometricGate(appLockState, logger) }

    // Drives the lock gate in Compose. True = vault content may render. Reset on resume so returning
    // from background (which de-authenticates via VaultLockController) re-locks the UI.
    private var unlocked by mutableStateOf(true)

    // The result of opening the vault once before any screen reads it; null while the check runs.
    private var vaultCheck by mutableStateOf<VaultCheck?>(null)

    // The grant result isn't handled here — the true permission state surfaces in the God View.
    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Content draws under both bars. The status bar stays clear over the canvas; where the system
        // keeps a navigation-bar scrim (three-button navigation), it is the canvas color, not grey.
        // `auto` reads the system's dark setting, the same one the theme follows.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(LIGHT_BAR_SCRIM, DARK_BAR_SCRIM),
        )
        super.onCreate(savedInstanceState)
        // Every screen in this single-activity app renders vault content (memories, reels,
        // attention signals), so the window starts FLAG_SECURE: no screenshots, no
        // screen-recording, and a blank Recents thumbnail. This is the control against
        // over-the-shoulder + screen-capture exfiltration. It is set before anything is drawn, so
        // the first frame is protected even before the setting below has been read.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        followScreenCaptureSetting()
        ensureNotificationPermission()
        setContent {
            MuninTheme {
                // Form factor is resolved once, here, and published to the whole tree.
                // This is the only place that owns a window, and reading it from the configuration
                // means folding, unfolding, rotating, or resizing a multi-window app re-derives every
                // layout below with no listener to register and none to leak.
                CompositionLocalProvider(LocalWindowSize provides currentWindowSize()) {
                    if (unlocked) {
                        when (val check = vaultCheck) {
                            // Still opening the vault, or the phone locked mid-check (onResume checks
                            // again): render nothing rather than a screen that would query a closed vault.
                            null, VaultCheck.Locked -> Unit
                            is VaultCheck.KeyLost -> KeyLostScreen(reason = check.reason, onStartFresh = ::startFresh)
                            VaultCheck.Ready -> {
                                // First run shows onboarding instead of dropping the user straight onto
                                // Home with no explanation of what Munin does or why it needs accessibility.
                                val onboardingViewModel: OnboardingViewModel = hiltViewModel()
                                val complete by onboardingViewModel.onboardingComplete.collectAsStateWithLifecycle()
                                when (complete) {
                                    // Still reading the persisted flag — render nothing rather than flashing
                                    // onboarding at a user who finished it long ago.
                                    null -> Unit
                                    false -> OnboardingScreen(onFinished = { }, viewModel = onboardingViewModel)
                                    true -> MuninNavHost()
                                }
                            }
                        }
                    } else {
                        // While locked, NO vault content is composed — the nav host (which reads
                        // memories) is never attached until auth succeeds, so a bypass cannot render
                        // vault data.
                        LockedScreen(
                            canAuthenticate = biometricGate.canAuthenticate(this),
                            onUnlockClick = { promptUnlock() },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Re-derive lock state on every foreground: if app-lock is on and the session isn't
        // authenticated, lock the UI and immediately present the prompt.
        if (appLockController.isUnlockRequired()) {
            unlocked = false
            promptUnlock()
        } else {
            unlocked = true
            checkVault()
        }
    }

    /**
     * Lifts FLAG_SECURE only while the user's "Allow screenshots and screen recording" setting is on,
     * and puts it back the moment it is turned off. Applied live to the open window, so the change
     * needs no restart.
     */
    private fun followScreenCaptureSetting() {
        lifecycleScope.launch {
            settings.screenCaptureAllowed.distinctUntilChanged().collect { allowed ->
                if (allowed) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE,
                    )
                }
            }
        }
    }

    /**
     * Opens the vault once before any screen reads it, so a lost key lands on the key-recovery screen
     * instead of failing whichever screen queried first. Skipped once the vault is known to be ready.
     */
    private fun checkVault() {
        if (vaultCheck == VaultCheck.Ready) return
        lifecycleScope.launch { vaultCheck = vaultHealth.check() }
    }

    /** The user confirmed a fresh vault: the next open resets the unreadable key material, once. */
    private fun startFresh() {
        vaultRecovery.confirmReset()
        vaultCheck = null
        checkVault()
    }

    private fun promptUnlock() {
        // Bind the prompt to a user-auth-required Keystore cipher so a successful unlock is
        // cryptographically anchored to hardware, not a boolean the UI could flip. On a device that
        // can't supply an auth-bound key, cryptoObject is null and BiometricGate falls back to gating on
        // a genuine prompt RESULT (still fail-closed — never UI state alone).
        biometricGate.prompt(this, cryptoObject = app.munin.security.AppLockKey.cryptoObject(logger)) { ok ->
            unlocked = ok
            if (ok) checkVault()
        }
    }

    /**
     * The ongoing capture notification is the required, honest "capture is on" indicator. On API 33+
     * it is silently suppressed without POST_NOTIFICATIONS, so request it once — otherwise the
     * privacy invariant (a visible indicator whenever capture runs) can't hold.
     */
    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (!granted) requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

// The canvas at 90%, light and dark: the scrim the system draws behind three-button navigation.
private const val LIGHT_BAR_SCRIM = 0xE6FAF9FB.toInt()
private const val DARK_BAR_SCRIM = 0xE6141517.toInt()
