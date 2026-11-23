package app.munin.core.ai.ondevice

import app.munin.core.ai.firebase.FirebaseBootstrap
import app.munin.core.common.MuninLogger
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.routing.AiLedger
import app.munin.core.routing.LedgerEntry
import app.munin.core.routing.PrivacyMode
import com.google.firebase.Firebase
import com.google.firebase.ai.DownloadStatus
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.OnDeviceConfig
import com.google.firebase.ai.OnDeviceExtension
import com.google.firebase.ai.OnDeviceModelOption
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.PublicPreviewAPI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject
import javax.inject.Singleton

/** Where a Gemini Nano download stands. */
sealed interface NanoDownload {
    data class Progress(
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : NanoDownload

    data object Completed : NanoDownload

    data object Failed : NanoDownload

    /** Sealed mode allows no downloads. */
    data object BlockedBySealedMode : NanoDownload
}

/**
 * Status and download of the on-device model, through Firebase AI Logic's own on-device API on the
 * network-free `munin-sealed` app. The AICore download is refused in Sealed mode, because there nothing
 * may reach the network on Munin's behalf. Elsewhere it is listed in the AI ledger before it starts.
 */
@OptIn(PublicPreviewAPI::class)
@Singleton
class OnDeviceModelManager
    @Inject
    constructor(
        private val bootstrap: FirebaseBootstrap,
        private val bridge: OnDeviceBridge,
        private val settings: SettingsDataStore,
        private val ledger: AiLedger,
        private val logger: MuninLogger,
    ) {
        private val onDevice: OnDeviceExtension? by lazy {
            Firebase
                .ai(app = bootstrap.sealedApp(), backend = GenerativeBackend.googleAI())
                .generativeModel(
                    modelName = ON_DEVICE_MODEL_NAME,
                    onDeviceConfig =
                        OnDeviceConfig(
                            mode = InferenceMode.ONLY_ON_DEVICE,
                            modelOption = OnDeviceModelOption.PREVIEW,
                        ),
                ).onDeviceExtension
        }

        /**
         * The Nano to report, preferring Nano 4. A phone that could fetch Nano 4 reports the download, even
         * while the stable model runs, except in Sealed mode, where nothing can be fetched and the model
         * that runs is the whole story.
         */
        suspend fun nanoStatus(): NanoStatus =
            try {
                val status = bridge.nanoStatus()
                val cannotFetch =
                    status == NanoStatus.DOWNLOADABLE && settings.privacyMode.first() == PrivacyMode.SEALED
                if (cannotFetch && bridge.nanoRunsNow()) NanoStatus.READY else status
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w(TAG, "Could not read Gemini Nano's status", e)
                NanoStatus.UNAVAILABLE
            }

        /**
         * Starts the download of the best Nano AICore can fetch, Nano 4 first, and reports it. Ends with
         * [NanoDownload.Completed] or a failure state.
         */
        fun downloadNano(): Flow<NanoDownload> =
            flow {
                if (settings.privacyMode.first() == PrivacyMode.SEALED) {
                    emit(NanoDownload.BlockedBySealedMode)
                    return@flow
                }
                val extension = onDevice
                if (extension == null) {
                    emit(NanoDownload.Failed)
                    return@flow
                }
                val modelId = bridge.nanoDownloadModelId()
                if (modelId == null || ledger.record(LedgerEntry.modelDownload(modelId, AICORE_DESTINATION)) == null) {
                    emit(NanoDownload.Failed)
                    return@flow
                }
                var total = 0L
                extension
                    .download()
                    .mapNotNull { status ->
                        when (status) {
                            is DownloadStatus.DownloadStarted -> {
                                total = status.bytesToDownload
                                NanoDownload.Progress(0, total)
                            }
                            is DownloadStatus.DownloadInProgress ->
                                NanoDownload.Progress(status.totalBytesDownloaded, total)
                            is DownloadStatus.DownloadCompleted -> NanoDownload.Completed
                            is DownloadStatus.DownloadFailed -> {
                                logger.w(TAG, "Gemini Nano download failed", status.exception)
                                NanoDownload.Failed
                            }
                            else -> null
                        }
                    }.catch { e ->
                        logger.w(TAG, "Gemini Nano download failed", e)
                        emit(NanoDownload.Failed)
                    }.collect { emit(it) }
            }

        private companion object {
            const val TAG = "OnDeviceModels"

            /** Only the cloud uses a model name, and this model has no cloud side. */
            const val ON_DEVICE_MODEL_NAME = "gemini-on-device"

            /** The system service fetches Gemini Nano, so Munin itself never sees a host name. */
            const val AICORE_DESTINATION = "Android AICore"
        }
    }
