package app.munin.di

import app.munin.core.crypto.AppLockPolicy
import app.munin.core.crypto.CaptureActivityProbe
import app.munin.core.datastore.SettingsDataStore
import app.munin.recorder.RecorderRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Singleton

/**
 * Bridges the app-lock **setting** (`SettingsDataStore`, in `:core-datastore`) to the crypto layer's
 * [AppLockPolicy] gate (in `:core-crypto`) without coupling the two modules — `:app` is the composition
 * root that sees both. The latest enabled/disabled value is mirrored into an [AtomicBoolean] by an
 * app-scoped collector, so the gate stays synchronous and allocation-free on the DEK-unwrap hot path.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppLockModule {
    @Provides
    @Singleton
    fun appLockPolicy(settings: SettingsDataStore): AppLockPolicy {
        val enabled = AtomicBoolean(false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        settings.appLockEnabled
            .onEach { enabled.set(it) }
            .launchIn(scope)
        return AppLockPolicy { enabled.get() }
    }

    /**
     * Reports whether capture is active so the vault stays open while the background capture service
     * writes. Backgrounding Munin (to view another app's reels) must NOT lock/close the DB while
     * capture is genuinely running, or the service's next write hits a closed connection pool.
     *
     * Driven by [RecorderRepository.isCapturing] — the live state `accessibilityConnected && userCaptureEnabled`.
     * The old probe read the persisted captureEnabled *setting*, which stays true even
     * when the a11y service was never granted or an OEM killed it — leaving the DEK resident on
     * background exactly when capture is actually dead (the live-RAM window auto-lock exists to close).
     * Using real liveness means a stale setting with a dead service is correctly treated as inactive.
     *
     * The value is mirrored from the StateFlow into a volatile so the gate stays synchronous +
     * allocation-free. isCapturing.value is an in-memory read with an immediate seed, so there is NO
     * blocking DataStore read at DI time — the old runBlocking on the cold-start path is
     * gone.
     */
    @Provides
    @Singleton
    fun captureActivityProbe(recorder: RecorderRepository): CaptureActivityProbe {
        val active = AtomicBoolean(recorder.isCapturing.value)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        recorder.isCapturing
            .onEach { active.set(it) }
            .launchIn(scope)
        return CaptureActivityProbe { active.get() }
    }
}
