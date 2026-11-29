package app.munin.feature.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.core.ai.firebase.CloudStatus
import app.munin.core.ai.firebase.CloudStatusProvider
import app.munin.core.ai.ondevice.GemmaDownloadStart
import app.munin.core.ai.ondevice.GemmaModelManager
import app.munin.core.ai.ondevice.GemmaState
import app.munin.core.ai.ondevice.NanoDownload
import app.munin.core.ai.ondevice.NanoStatus
import app.munin.core.ai.ondevice.OnDeviceModelManager
import app.munin.core.common.AppResult
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninError
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.ml.provision.InstallOutcome
import app.munin.core.ml.provision.InstallableModel
import app.munin.core.ml.provision.ModelInstaller
import app.munin.core.model.SourceApp
import app.munin.core.routing.PrivacyMode
import app.munin.vault.BackupException
import app.munin.vault.BackupService
import app.munin.vault.RetentionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * The source apps Munin can actually capture — the ones with a real adapter. [SourceApp] still names
 * TikTok/Snapchat/Facebook, but no adapter exists for them, so offering switches for
 * those would promise capture that can never happen. Absence is shown as absence.
 */
val CAPTURABLE_APPS: List<SourceApp> = listOf(SourceApp.INSTAGRAM_REELS, SourceApp.YOUTUBE_SHORTS)

/** Everything the Settings screen renders. Each field maps to a real, enforced setting. */
data class SettingsUiState(
    val appLockEnabled: Boolean = false,
    /** Off by default: the window stays FLAG_SECURE. See `MainActivity`. */
    val screenCaptureAllowed: Boolean = false,
    val personalContextEnabled: Boolean = false,
    val disabledApps: Set<String> = emptySet(),
    /** null = keep everything, the default. See [RetentionCard]. */
    val retentionDays: Int? = null,
    /** Sealed until the user chooses otherwise. See [PrivacyModeCard]. */
    val privacyMode: PrivacyMode = PrivacyMode.SEALED,
    val cloudStatus: CloudStatus = CloudStatus.NotConfigured,
) {
    fun isAppCaptureEnabled(app: SourceApp): Boolean = app.name !in disabledApps
}

/**
 * Backs the Settings / Privacy Center. Every switch here changes a setting that is
 * actually consulted somewhere real:
 *  - per-app capture → enforced in [app.munin.recorder.AdapterRegistry.adapterFor] (no adapter, no read)
 *  - app lock → the DEK-unwrap policy in `:core-crypto` (this is the ONLY way to turn it on; without
 *    this screen the whole biometric app-lock was unreachable dead code)
 *  - personal-context consent → gates [app.munin.vault.PersonalContextApi]
 *  - privacy mode → the Firebase bootstrap and Remote Config: nothing is contacted in Sealed mode
 */
@HiltViewModel
class SettingsViewModel
    @Inject
    constructor(
        private val settings: SettingsDataStore,
        private val dispatchers: DispatcherProvider,
        private val backupService: BackupService,
        private val retention: RetentionEngine,
        private val modelInstaller: ModelInstaller,
        private val onDeviceModels: OnDeviceModelManager,
        private val gemmaModels: GemmaModelManager,
        cloudStatusProvider: CloudStatusProvider,
        @ApplicationContext private val context: Context,
    ) : ViewModel() {
        val uiState: StateFlow<SettingsUiState> =
            combine(
                combine(
                    settings.appLockEnabled,
                    settings.personalContextExportEnabled,
                    settings.disabledSourceApps,
                    settings.retentionDays,
                    settings.screenCaptureAllowed,
                ) { appLock, personalContext, disabled, retention, screenCapture ->
                    SettingsUiState(
                        appLockEnabled = appLock,
                        screenCaptureAllowed = screenCapture,
                        personalContextEnabled = personalContext,
                        disabledApps = disabled,
                        retentionDays = retention,
                    )
                },
                settings.privacyMode,
                cloudStatusProvider.status,
            ) { state, mode, cloud -> state.copy(privacyMode = mode, cloudStatus = cloud) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

        fun setAppLockEnabled(enabled: Boolean) = edit { settings.setAppLockEnabled(enabled) }

        fun setScreenCaptureAllowed(allowed: Boolean) = edit { settings.setScreenCaptureAllowed(allowed) }

        fun setPersonalContextEnabled(enabled: Boolean) = edit { settings.setPersonalContextExportEnabled(enabled) }

        /** Set the retention window, or null to keep everything. */
        fun setRetentionDays(days: Int?) = edit { settings.setRetentionDays(days) }

        fun setPrivacyMode(mode: PrivacyMode) = edit { settings.setPrivacyMode(mode) }

        fun setAppCaptureEnabled(
            app: SourceApp,
            enabled: Boolean,
        ) = edit { settings.setSourceAppEnabled(app.name, enabled) }

        private fun edit(block: suspend () -> Unit) {
            viewModelScope.launch { withContext(dispatchers.io) { block() } }
        }

        // --- Backup / restore ---

        private val _backup = MutableStateFlow(BackupUiState())
        val backup: StateFlow<BackupUiState> = _backup.asStateFlow()

        /** Write every memory to the user-chosen [destination] as an encrypted archive. */
        fun export(
            destination: Uri,
            passphrase: String,
        ) = runBackup {
            val result =
                context.contentResolver.openOutputStream(destination)?.use { out ->
                    backupService.export(out, passphrase.toCharArray())
                } ?: throw BackupException("Could not write to the file you chose.")
            "Backed up ${result.memoryCount} memories. Keep this file and your passphrase safe — " +
                "without the passphrase it cannot be opened, by anyone."
        }

        /** Merge an archive the user picked into the vault. */
        fun restore(
            source: Uri,
            passphrase: String,
        ) = runBackup {
            val result =
                context.contentResolver.openInputStream(source)?.use { input ->
                    backupService.restore(input, passphrase.toCharArray())
                } ?: throw BackupException("Could not read the file you chose.")
            buildString {
                append("Restored ${result.restored} memories.")
                // Skipped is not a failure — say why, or it reads as data loss.
                if (result.skipped > 0) append(" ${result.skipped} were already on this device.")
            }
        }

        // --- Erase everything ---

        private val _erase = MutableStateFlow(EraseUiState())
        val erase: StateFlow<EraseUiState> = _erase.asStateFlow()

        /** Ask first. Erasing is irreversible and covers the whole vault. */
        fun requestErase() {
            if (_erase.value.busy) return
            _erase.value = EraseUiState(confirming = true)
        }

        fun cancelErase() {
            _erase.value = _erase.value.copy(confirming = false)
        }

        /** Remove every memory and everything derived from it. */
        fun confirmErase() {
            if (_erase.value.busy) return
            _erase.value = EraseUiState(busy = true)
            viewModelScope.launch {
                val result =
                    try {
                        withContext(dispatchers.io) { retention.eraseEverything() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppResult.Failure(MuninError.Storage("erase failed", e))
                    }
                _erase.value =
                    when (result) {
                        // The database side is one transaction, so a failure means nothing went.
                        is AppResult.Success -> EraseUiState(erasedCount = result.data)
                        is AppResult.Failure -> EraseUiState(failed = true)
                    }
            }
        }

        // --- On-device model install (offline, user-picked file) ---

        private val _model = MutableStateFlow(ModelUiState())
        val model: StateFlow<ModelUiState> = _model.asStateFlow()

        /** Re-read what is installed. Called on entry and after every install so the list never goes stale. */
        fun refreshModels() {
            viewModelScope.launch {
                val runsNone = withContext(dispatchers.io) { modelInstaller.runsNoModels() }
                val required = withContext(dispatchers.io) { modelInstaller.requiredModels() }
                _model.value = _model.value.copy(runsNoModels = runsNone, models = required)
            }
        }

        /** Install a user-picked file as [fileName]. */
        fun installModel(
            fileName: String,
            source: Uri,
        ) {
            if (_model.value.busy) return
            _model.value = _model.value.copy(busy = true, message = null, isError = false)
            viewModelScope.launch {
                val outcome =
                    try {
                        withContext(dispatchers.io) {
                            context.contentResolver.openInputStream(source)?.use { input ->
                                modelInstaller.install(fileName, input)
                            } ?: InstallOutcome.UNREADABLE
                        }
                    } catch (e: Exception) {
                        InstallOutcome.UNREADABLE
                    }
                _model.value =
                    _model.value.copy(
                        busy = false,
                        message = null,
                        isError = outcome != InstallOutcome.INSTALLED,
                        models = withContext(dispatchers.io) { modelInstaller.requiredModels() },
                    )
                gemmaModels.refresh()
                _modelOutcome.value = outcome
            }
        }

        // --- Gemini Nano (managed by AICore, reached through Firebase AI Logic) ---

        private val _nano = MutableStateFlow(NanoUiState())
        val nano: StateFlow<NanoUiState> = _nano.asStateFlow()

        /** Re-read Gemini Nano's state, unless a download is reporting it already. */
        fun refreshNano() {
            if (_nano.value.downloading) return
            viewModelScope.launch {
                val status = withContext(dispatchers.io) { onDeviceModels.nanoStatus() }
                _nano.update { if (it.downloading) it else it.copy(status = status) }
            }
        }

        /** Ask AICore to fetch Gemini Nano. Refused in Sealed mode, by the manager and not only by the UI. */
        fun downloadNano() {
            if (_nano.value.downloading) return
            _nano.update { it.copy(downloading = true, failed = false, downloadedBytes = 0, totalBytes = 0) }
            viewModelScope.launch {
                var failed = false
                try {
                    withContext(dispatchers.io) {
                        onDeviceModels.downloadNano().collect { event ->
                            when (event) {
                                is NanoDownload.Progress ->
                                    _nano.update {
                                        it.copy(downloadedBytes = event.downloadedBytes, totalBytes = event.totalBytes)
                                    }
                                NanoDownload.Completed, NanoDownload.BlockedBySealedMode -> Unit
                                NanoDownload.Failed -> failed = true
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed = true
                }
                val status = withContext(dispatchers.io) { onDeviceModels.nanoStatus() }
                _nano.update { it.copy(status = status, downloading = false, failed = failed) }
            }
        }

        // --- Gemma 4 (downloaded by Munin, verified against its pinned hash) ---

        private val gemmaNotice = MutableStateFlow<GemmaDownloadStart?>(null)

        val gemma: StateFlow<GemmaUiState> =
            combine(gemmaModels.state, settings.modelDownloadOnMobileData, gemmaNotice) { model, mobile, notice ->
                GemmaUiState(model = model, useMobileData = mobile, notice = notice)
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GemmaUiState())

        fun downloadGemma() {
            viewModelScope.launch {
                val started = withContext(dispatchers.io) { gemmaModels.startDownload() }
                gemmaNotice.value = started.takeIf { it != GemmaDownloadStart.STARTED }
            }
        }

        fun cancelGemmaDownload() {
            gemmaNotice.value = null
            gemmaModels.cancelDownload()
        }

        /** A queued or running download restarts under the new choice, resuming from what it has. */
        fun setGemmaMobileData(allowed: Boolean) {
            viewModelScope.launch {
                withContext(dispatchers.io) {
                    settings.setModelDownloadOnMobileData(allowed)
                    if (gemmaModels.state.value is GemmaState.Downloading) gemmaModels.startDownload()
                }
            }
        }

        /** The last install result, as a typed outcome the UI turns into localized copy. */
        private val _modelOutcome = MutableStateFlow<InstallOutcome?>(null)
        val modelOutcome: StateFlow<InstallOutcome?> = _modelOutcome.asStateFlow()

        fun dismissModelOutcome() {
            _modelOutcome.value = null
        }

        fun dismissBackupMessage() {
            _backup.value = _backup.value.copy(message = null, isError = false)
        }

        /**
         * Report a failure the UI detected before any work began — today, a passphrase lost to an
         * activity recreation while the system file picker was open. It goes through the
         * same message channel as a real failure so there is one place a user looks for the outcome,
         * and the caller supplies the text because only the UI layer can localize it.
         */
        fun reportBackupError(message: String) {
            _backup.value = BackupUiState(message = message, isError = true)
        }

        /**
         * Runs one backup operation, keeping exactly one in flight. Both directions touch the whole
         * corpus, so overlapping runs would race the same rows and report nonsense counts.
         */
        private fun runBackup(block: suspend () -> String) {
            if (_backup.value.busy) return
            _backup.value = BackupUiState(busy = true)
            viewModelScope.launch {
                val state =
                    try {
                        BackupUiState(message = block())
                    } catch (e: BackupException) {
                        // Already phrased for the user (e.g. "wrong passphrase, or this backup has been altered").
                        BackupUiState(message = e.message, isError = true)
                    } catch (e: Exception) {
                        BackupUiState(message = "Something went wrong: ${e.message}", isError = true)
                    }
                _backup.value = state
            }
        }
    }

/** The on-device model install surface: what this phone needs, and what just happened. */
data class ModelUiState(
    val runsNoModels: Boolean = false,
    val models: List<InstallableModel> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
)

/** Gemini Nano on this phone. A null [status] means it has not been read yet. */
data class NanoUiState(
    val status: NanoStatus? = null,
    val downloading: Boolean = false,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val failed: Boolean = false,
)

/** The Gemma model on this phone, and the user's choice about mobile data. */
data class GemmaUiState(
    val model: GemmaState = GemmaState.NotForThisPhone,
    val useMobileData: Boolean = false,
    val notice: GemmaDownloadStart? = null,
)

/** Progress + outcome of the most recent backup or restore. */
data class BackupUiState(
    val busy: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
)

/** Progress and outcome of erasing the whole vault. */
data class EraseUiState(
    val confirming: Boolean = false,
    val busy: Boolean = false,
    val erasedCount: Int? = null,
    val failed: Boolean = false,
)
