package app.munin

import android.app.Application
import android.content.ComponentCallbacks2
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.munin.core.ai.firebase.RemoteSettings
import app.munin.core.ai.ondevice.OnDeviceBridge
import app.munin.core.common.DispatcherProvider
import app.munin.core.crypto.VaultLockController
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.ml.EmbeddingModel
import app.munin.core.ml.LlmService
import app.munin.core.ml.VisionEmbedder
import app.munin.extractor.work.MaintenanceScheduler
import app.munin.extractor.work.ModelProvisioningScheduler
import app.munin.observability.ObservabilityCenter
import app.munin.recorder.service.CaptureService
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Application entry point + Hilt object-graph root. Provides WorkManager
 * configuration on demand (the default initializer is removed in the manifest) so
 * background extraction workers can be Hilt-injected, and starts the observability
 * center at launch so the God View's telemetry collection + audit trail run for the
 * whole app lifetime (design rule: see every process, always).
 */
@HiltAndroidApp
class MuninApplication : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var observabilityCenter: ObservabilityCenter

    @Inject lateinit var settings: SettingsDataStore

    @Inject lateinit var rereadWhenModelsArrive: app.munin.extractor.catchup.RereadWhenModelsArrive

    @Inject lateinit var dispatchers: DispatcherProvider

    @Inject lateinit var vaultLockController: VaultLockController

    @Inject lateinit var llmService: LlmService

    @Inject lateinit var embeddingModel: EmbeddingModel

    @Inject lateinit var visionEmbedder: VisionEmbedder

    @Inject lateinit var maintenanceScheduler: MaintenanceScheduler

    @Inject lateinit var modelProvisioningScheduler: ModelProvisioningScheduler

    @Inject lateinit var crashRecorder: app.munin.diagnostic.CrashRecorder

    @Inject lateinit var batteryLevelMonitor: app.munin.power.BatteryLevelMonitor

    @Inject lateinit var remoteSettings: RemoteSettings

    @Inject lateinit var onDeviceBridge: OnDeviceBridge

    @Inject lateinit var catchUp: app.munin.extractor.catchup.CatchUpQueue

    @Inject lateinit var vaultGate: app.munin.core.crypto.VaultGate

    override fun onCreate() {
        super.onCreate()
        // FIRST: Munin sends no crash reports, so this local log is the only record a field crash can
        // ever leave. Installed before anything else can throw.
        crashRecorder.install()
        observabilityCenter.start()
        // Feed real battery readings into the drain ledger. Without this the power budget is empty and
        // can never refuse work, so the whole envelope would be decorative.
        batteryLevelMonitor.start()
        // Arm auto-lock BEFORE anything opens the vault: background / screen-off now
        // zeroize the DEK, so key material never outlives the session in RAM.
        vaultLockController.start()
        restoreCaptureIfPreviouslyEnabled()
        // Register the periodic DB-hygiene worker so audit_log / ingestion_job can't grow unbounded
        // KEEP-policied, so this is idempotent across launches.
        maintenanceScheduler.schedule()
        // Provision the tier-selected on-device models (zero-network: bundled asset / adb-staged file),
        // so the real EmbeddingGemma / Gemma engines light up once a `.task` is present. Idempotent.
        modelProvisioningScheduler.schedule()
        // While Munin is on screen, read the reels the background left waiting, with the on-device model.
        catchUp.start(vaultGate)
        // Follow the privacy mode: keep the AI settings from Remote Config fresh while the cloud is
        // allowed, and shut Firebase down when the user chooses Sealed. Nothing is fetched in Sealed
        // mode, in a build without a Firebase project, or offline.
        CoroutineScope(SupervisorJob() + dispatchers.io).launch { remoteSettings.followPrivacyMode() }
        // When a model becomes able to read creator text (Munin leaves Sealed, or Gemma 4 is installed),
        // queue the memories only the rules have read, so their cards fill in while Munin is open.
        CoroutineScope(SupervisorJob() + dispatchers.io).launch { rereadWhenModelsArrive.follow() }
    }

    /**
     * Release the hundreds-of-MB native model handles under memory pressure. Once a
     * Gemma/EmbeddingGemma `.task` is provisioned, the pinned native handle keeps Munin near the top
     * of the low-memory-killer list on a 3-4GB device, getting the capture foreground service killed.
     * Freeing it on TRIM_MEMORY_RUNNING_LOW/CRITICAL (and onLowMemory) lets the model reload lazily on
     * next inference instead of holding RAM the whole process lifetime.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) releaseModels()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        releaseModels()
    }

    private fun releaseModels() {
        // Guard: these are lateinit; onTrimMemory can fire extremely early. Both releases are
        // idempotent + thread-safe, and no-ops when nothing is loaded.
        if (::llmService.isInitialized) llmService.releaseNativeMemory()
        if (::embeddingModel.isInitialized) embeddingModel.releaseNativeMemory()
        if (::visionEmbedder.isInitialized) visionEmbedder.releaseNativeMemory()
        if (::onDeviceBridge.isInitialized) onDeviceBridge.releaseNativeMemory()
    }

    /**
     * Honor a persisted capture intent across process death: if the user had capture on, restart the
     * foreground service — which restores the notification AND the intent together, so capture never
     * resumes silently.
     *
     * CRITICAL: this runs in Application.onCreate, which fires on ANY cold-start — including
     * when WorkManager spawns the process in the BACKGROUND to run a deferred extraction worker. Calling
     * startForegroundService there throws ForegroundServiceStartNotAllowedException on API 31+ (target
     * 35) and would crash-loop the background process on aggressive OEMs. So we only attempt the restore
     * when this process is actually foreground-eligible; otherwise we stand down, and the accessibility
     * service resumes capture when the system reconnects it, or posts "Capture paused" if Android refuses.
     * The companion start() also catches the throw as a second layer of defense. Real boot resume is
     * handled separately by BootReceiver (which is FGS-exempt for BOOT_COMPLETED).
     */
    private fun restoreCaptureIfPreviouslyEnabled() {
        if (!isForegroundEligible()) return
        CoroutineScope(SupervisorJob() + dispatchers.io).launch {
            if (settings.captureEnabled.first()) CaptureService.start(this@MuninApplication)
        }
    }

    /** True only when this process is at foreground importance, where an FGS start is permitted. */
    private fun isForegroundEligible(): Boolean {
        val state = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(state)
        return state.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    override val workManagerConfiguration: Configuration
        get() =
            Configuration.Builder()
                .setWorkerFactory(workerFactory)
                .build()
}
