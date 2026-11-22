package app.munin.core.ai.ondevice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.munin.core.ai.R
import app.munin.core.common.MuninLogger
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.ml.download.DownloadResult
import app.munin.core.ml.download.HttpsSource
import app.munin.core.ml.download.ModelDownload
import app.munin.core.ml.download.ModelDownloads
import app.munin.core.ml.download.ResumableDownloader
import app.munin.core.ml.provision.ModelArtifacts
import app.munin.core.ml.provision.ModelProvisioner
import app.munin.core.model.DeviceProfile
import app.munin.core.routing.AiLedger
import app.munin.core.routing.LedgerEntry
import app.munin.core.routing.PrivacyMode
import com.google.firebase.ai.ondevice.interop.DownloadStatusInterop
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceNotAvailableException
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceUnknownException
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.selects.select
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Where this phone's Gemma model stands. */
sealed interface GemmaState {
    /** This phone's tier runs no generative model. */
    data object NotForThisPhone : GemmaState

    /** [lastAttemptFailed] means a download was tried and did not complete. */
    data class NotInstalled(
        val sizeBytes: Long,
        val lastAttemptFailed: Boolean = false,
    ) : GemmaState

    /** [waitingForNetwork] means queued until the allowed kind of connection appears. */
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val waitingForNetwork: Boolean,
    ) : GemmaState

    data object Ready : GemmaState
}

/** Why a download did or didn't start. */
enum class GemmaDownloadStart {
    STARTED,

    /** Sealed mode allows no downloads. */
    BLOCKED_BY_SEALED_MODE,

    /** There isn't enough free storage for the model. */
    NOT_ENOUGH_SPACE,
    NOT_FOR_THIS_PHONE,

    /** The AI ledger could not list the request, so it wasn't made. */
    NOT_RECORDED,
}

/** The ledger row for requesting this model: a public file, so it says nothing about the user. */
internal fun ModelDownload.ledgerEntry(): LedgerEntry =
    LedgerEntry.modelDownload(spec.modelId, checkNotNull(URI(url).host) { "A model URL names a host" })

/** The state to show, from whether the file is there and what the download job is doing. */
internal fun gemmaStateOf(
    download: ModelDownload?,
    installed: Boolean,
    work: WorkInfo.State?,
    downloadedBytes: Long,
): GemmaState {
    if (download == null) return GemmaState.NotForThisPhone
    if (installed) return GemmaState.Ready
    return when (work) {
        WorkInfo.State.RUNNING ->
            GemmaState.Downloading(downloadedBytes, download.sizeBytes, waitingForNetwork = false)
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED ->
            GemmaState.Downloading(downloadedBytes, download.sizeBytes, waitingForNetwork = true)
        WorkInfo.State.FAILED -> GemmaState.NotInstalled(download.sizeBytes, lastAttemptFailed = true)
        WorkInfo.State.SUCCEEDED, WorkInfo.State.CANCELLED, null -> GemmaState.NotInstalled(download.sizeBytes)
    }
}

/**
 * Downloads and tracks the Gemma 4 model for this phone's tier. The download is a WorkManager job, so it
 * survives the app closing and resumes after an interruption. Mobile data is used only if the user
 * turned it on, and Sealed mode allows no download at all. Each download is listed in the AI ledger
 * before it is queued.
 */
@Singleton
class GemmaModelManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        deviceProfile: DeviceProfile,
        private val settings: SettingsDataStore,
        private val ledger: AiLedger,
    ) {
        /** The model this phone would fetch, or null for a tier that runs none. */
        val download: ModelDownload? = ModelDownloads.gemma(deviceProfile.tier)

        private val modelFile: File? = download?.let { File(context.filesDir, "models/${it.spec.fileName}") }
        private val fileChanges = MutableStateFlow(0)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val workManager: WorkManager by lazy { WorkManager.getInstance(context) }

        val state: StateFlow<GemmaState> by lazy {
            combine(workManager.getWorkInfosForUniqueWorkFlow(UNIQUE_WORK), fileChanges) { infos, _ ->
                val info = infos.firstOrNull()
                gemmaStateOf(
                    download = download,
                    installed = modelFile?.exists() == true,
                    work = info?.state,
                    downloadedBytes = info?.progress?.getLong(KEY_DOWNLOADED, partialBytes()) ?: partialBytes(),
                )
            }.stateIn(
                scope,
                SharingStarted.Eagerly,
                gemmaStateOf(download, modelFile?.exists() == true, work = null, downloadedBytes = 0),
            )
        }

        /** Call after a model file was installed by another route, such as the user's file picker. */
        fun refresh() {
            fileChanges.value += 1
        }

        /** Queues the download, or replaces a queued one so a changed network choice takes effect. */
        suspend fun startDownload(): GemmaDownloadStart {
            val model = download ?: return GemmaDownloadStart.NOT_FOR_THIS_PHONE
            if (settings.privacyMode.first() == PrivacyMode.SEALED) return GemmaDownloadStart.BLOCKED_BY_SEALED_MODE
            if (!hasRoomFor(model)) return GemmaDownloadStart.NOT_ENOUGH_SPACE
            // Re-queuing a running download under a new network choice is the same request.
            if (state.value !is GemmaState.Downloading && ledger.record(model.ledgerEntry()) == null) {
                return GemmaDownloadStart.NOT_RECORDED
            }
            val network =
                if (settings.modelDownloadOnMobileData.first()) NetworkType.CONNECTED else NetworkType.UNMETERED
            val request =
                OneTimeWorkRequestBuilder<GemmaDownloadWorker>()
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkType(network)
                            .setRequiresStorageNotLow(true)
                            .build(),
                    ).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_BACKOFF_SECONDS, TimeUnit.SECONDS)
                    .build()
            workManager.enqueueUniqueWork(UNIQUE_WORK, ExistingWorkPolicy.REPLACE, request)
            return GemmaDownloadStart.STARTED
        }

        /** Stops the download. What arrived is kept, so starting again resumes from it. */
        fun cancelDownload() {
            workManager.cancelUniqueWork(UNIQUE_WORK)
        }

        /** The view of this manager that Firebase AI Logic's on-device extension uses. */
        internal val slotDownloads: SlotDownloads =
            object : SlotDownloads {
                override val isDownloading: Boolean get() = state.value is GemmaState.Downloading

                override val canDownload: Boolean get() = download != null

                override fun download(): Flow<DownloadStatusInterop> =
                    flow {
                        val started = startDownload()
                        if (started != GemmaDownloadStart.STARTED) {
                            throw FirebaseAIOnDeviceNotAvailableException("Gemma cannot be downloaded: $started")
                        }
                        val size = this@GemmaModelManager.download?.sizeBytes ?: 0
                        emit(DownloadStatusInterop.DownloadStarted(size))
                        state.takeWhile { it is GemmaState.Downloading }.collect { current ->
                            if (current is GemmaState.Downloading) {
                                emit(DownloadStatusInterop.DownloadInProgress(current.downloadedBytes))
                            }
                        }
                        if (state.value == GemmaState.Ready) {
                            emit(DownloadStatusInterop.DownloadCompleted())
                        } else {
                            val failure = FirebaseAIOnDeviceUnknownException("The Gemma download did not finish", null)
                            emit(DownloadStatusInterop.DownloadFailed(failure))
                        }
                    }
            }

        private fun partialBytes(): Long = modelFile?.let { File(it.parentFile, "${it.name}.download").length() } ?: 0

        private fun hasRoomFor(model: ModelDownload): Boolean {
            val remaining = model.sizeBytes - partialBytes()
            return context.filesDir.usableSpace >= remaining + FREE_SPACE_MARGIN_BYTES
        }

        internal companion object {
            const val UNIQUE_WORK = "munin.model.gemma-download"
            const val KEY_DOWNLOADED = "downloaded"
            private const val RETRY_BACKOFF_SECONDS = 30L

            /** Left free after the download, so the model doesn't fill the phone. */
            private const val FREE_SPACE_MARGIN_BYTES = 500L * 1024 * 1024
        }
    }

/**
 * Fetches the Gemma model in the foreground, with a progress notification, on the kind of network the
 * user allowed. Stops as soon as the user chooses Sealed mode, keeping what arrived.
 */
@HiltWorker
class GemmaDownloadWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val settings: SettingsDataStore,
        private val deviceProfile: DeviceProfile,
        private val provisioner: ModelProvisioner,
        private val gemmaModels: GemmaModelManager,
        private val logger: MuninLogger,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun doWork(): Result {
            val model = ModelDownloads.gemma(deviceProfile.tier) ?: return Result.failure()
            if (settings.privacyMode.first() == PrivacyMode.SEALED) return Result.failure()
            startForeground(model, downloaded = 0)

            val target = File(applicationContext.filesDir, "models/${model.spec.fileName}")
            val outcome = downloadUnlessSealed(model, target) ?: return Result.failure()
            return when (outcome) {
                DownloadResult.Verified -> {
                    provisioner.markVerified(ModelArtifacts.artifact(model.spec))
                    gemmaModels.refresh()
                    Result.success()
                }
                DownloadResult.HashMismatch -> {
                    logger.w(TAG, "The downloaded model did not match its pinned hash and was deleted")
                    Result.failure()
                }
                is DownloadResult.Failed -> {
                    logger.w(TAG, "Download interrupted: ${outcome.cause::class.java.simpleName}")
                    if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
                }
            }
        }

        /** Runs the download, and returns null if the user chose Sealed mode before it finished. */
        private suspend fun downloadUnlessSealed(
            model: ModelDownload,
            target: File,
        ): DownloadResult? =
            coroutineScope {
                var lastReport = 0L
                val downloading =
                    async {
                        ResumableDownloader(HttpsSource()).download(model, target) { written ->
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                                lastReport = now
                                setProgressAsync(workDataOf(GemmaModelManager.KEY_DOWNLOADED to written))
                                setForegroundAsync(foregroundInfo(model, written))
                            }
                        }
                    }
                val sealed = async { settings.privacyMode.first { it == PrivacyMode.SEALED } }
                select {
                    downloading.onAwait { result ->
                        sealed.cancel()
                        result
                    }
                    sealed.onAwait {
                        downloading.cancelAndJoin()
                        null
                    }
                }
            }

        /** Android can refuse a foreground start from the background; the download then runs without it. */
        private suspend fun startForeground(
            model: ModelDownload,
            downloaded: Long,
        ) {
            try {
                setForeground(foregroundInfo(model, downloaded))
            } catch (e: IllegalStateException) {
                logger.w(TAG, "Running without a foreground notification: ${e::class.java.simpleName}")
            }
        }

        override suspend fun getForegroundInfo(): ForegroundInfo {
            val model = checkNotNull(ModelDownloads.gemma(deviceProfile.tier)) { "No model for this tier" }
            return foregroundInfo(model, downloaded = 0)
        }

        private fun foregroundInfo(
            model: ModelDownload,
            downloaded: Long,
        ) = ForegroundInfo(
            NOTIFICATION_ID,
            notification(model, downloaded),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

        private fun notification(
            model: ModelDownload,
            downloaded: Long,
        ): Notification {
            val context = applicationContext
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.gemma_download_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            val percent = (downloaded * PERCENT / model.sizeBytes).toInt().coerceIn(0, PERCENT.toInt())
            return NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(context.getString(R.string.gemma_download_title))
                .setContentText(context.getString(R.string.gemma_download_body, percent))
                .setProgress(PERCENT.toInt(), percent, downloaded == 0L)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    context.getString(R.string.gemma_download_cancel),
                    WorkManager.getInstance(context).createCancelPendingIntent(id),
                ).build()
        }

        private companion object {
            const val TAG = "GemmaDownload"
            const val CHANNEL_ID = "munin.model.download"
            const val NOTIFICATION_ID = 4_702
            const val MAX_ATTEMPTS = 8
            const val PROGRESS_INTERVAL_MS = 1_000L
            const val PERCENT = 100L
        }
    }
