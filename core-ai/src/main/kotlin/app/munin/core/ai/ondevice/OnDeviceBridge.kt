package app.munin.core.ai.ondevice

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.munin.core.ai.firebase.RemoteSettings
import app.munin.core.common.MuninLogger
import app.munin.core.ml.ModelCatalog
import app.munin.core.ml.gemma.LiteRtGemmaEngine
import app.munin.core.ml.internal.GemmaLlmService
import app.munin.core.model.DeviceProfile
import app.munin.core.routing.EngineAvailability
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceGenerativeModelFactory
import com.google.firebase.ai.ondevice.interop.GenerationConfig
import com.google.firebase.ai.ondevice.interop.GenerativeModel
import com.google.firebase.ai.ondevice.interop.ModelConfig
import com.google.firebase.ai.ondevice.interop.ModelPreference
import com.google.firebase.ai.ondevice.interop.ModelReleaseStage
import com.google.firebase.ai.ondevice.interop.OnDeviceModelStatusInterop
import com.google.firebase.components.Component
import com.google.firebase.components.ComponentRegistrar
import com.google.firebase.components.Dependency
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Gemini Nano's state on this phone, for the screen that manages it. */
enum class NanoStatus {
    READY,
    DOWNLOADABLE,
    DOWNLOADING,
    EXHAUSTED,

    /** This phone has no Gemini Nano, or Remote Config switched it off. */
    UNAVAILABLE,
}

/** Whether Munin is on screen. Gemini Nano runs only then. */
@Singleton
class AppForeground
    @Inject
    constructor() {
        val isForeground: Boolean
            get() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

/**
 * What Munin plugs into Firebase AI Logic's on-device slot: a factory whose models run Gemini Nano through
 * Google's own component, created by name because that class is internal to its library, and Gemma 4 on
 * LiteRT-LM wherever Nano can't serve. Nano stays absent, never a crash, on a phone or build where it
 * cannot load.
 */
@Singleton
class OnDeviceBridge
    @Inject
    constructor(
        @ApplicationContext context: Context,
        deviceProfile: DeviceProfile,
        gemmaModels: GemmaModelManager,
        schemas: SchemaRegistry,
        private val remoteSettings: RemoteSettings,
        private val appForeground: AppForeground,
        private val logger: MuninLogger,
    ) {
        private val nanoQuota = NanoQuotaTracker(Clock.systemDefaultZone())
        private val nanoEngines = ConcurrentHashMap<NanoConfigKey, NanoEngine>()

        private val gemma: LiteRtGemmaEngine? =
            ModelCatalog.generativeLlm(deviceProfile.tier)?.let { LiteRtGemmaEngine.create(context, logger, it) }

        /** A `.task` model the user handed over before Munin moved to LiteRT-LM. */
        private val mediaPipeGemma: MediaPipeGemma? =
            ModelCatalog.mediaPipeLlm(deviceProfile.tier)?.let {
                MediaPipeGemma(GemmaLlmService.create(context, logger, it), MEDIAPIPE_MODEL_ID)
            }

        private val gemmaSlots: List<SlotEngine> =
            listOfNotNull(
                gemma?.let { GemmaSlotEngine(EngineKind.GEMMA_LITERTLM, it, schemas, gemmaModels.slotDownloads) },
                mediaPipeGemma?.let { GemmaSlotEngine(EngineKind.GEMMA_MEDIAPIPE, it, schemas) },
            )

        private val googleComponent: FirebaseAIOnDeviceGenerativeModelFactory? by lazy {
            try {
                Class
                    .forName(GOOGLE_COMPONENT)
                    .getDeclaredConstructor()
                    .newInstance() as FirebaseAIOnDeviceGenerativeModelFactory
            } catch (e: ReflectiveOperationException) {
                logger.w(TAG, "Gemini Nano component is not available", e)
                null
            } catch (e: LinkageError) {
                logger.w(TAG, "Gemini Nano component could not load", e)
                null
            }
        }

        /** The factory Firebase AI Logic receives from [MuninOnDeviceRegistrar]. */
        internal val factory: FirebaseAIOnDeviceGenerativeModelFactory =
            object : FirebaseAIOnDeviceGenerativeModelFactory {
                @Deprecated(
                    "Use newGenerativeModel(GenerationConfig?) instead",
                    ReplaceWith("newGenerativeModel(null)"),
                )
                override fun newGenerativeModel(): GenerativeModel = newGenerativeModel(null)

                override fun newGenerativeModel(generationConfig: GenerationConfig?): GenerativeModel =
                    MuninOnDeviceModel(
                        engines = listOfNotNull(nanoEngine(generationConfig)) + gemmaSlots,
                        foreground = appForeground::isForeground,
                    )
            }

        /** Frees the loaded Gemma model under memory pressure. The next request loads it again. */
        fun releaseNativeMemory() {
            gemma?.releaseNativeMemory()
            mediaPipeGemma?.releaseNativeMemory()
        }

        /** Gemini Nano's state, read from AICore. */
        suspend fun nanoStatus(): NanoStatus {
            val engine = nanoEngine(STABLE_CONFIG) ?: return NanoStatus.UNAVAILABLE
            return when (engine.availability()) {
                EngineAvailability.READY, EngineAvailability.BUSY -> NanoStatus.READY
                EngineAvailability.DOWNLOADING -> NanoStatus.DOWNLOADING
                EngineAvailability.EXHAUSTED -> NanoStatus.EXHAUSTED
                EngineAvailability.ABSENT ->
                    if (remoteSettings.values.value.nanoEnabled && engine.isDownloadable()) {
                        NanoStatus.DOWNLOADABLE
                    } else {
                        NanoStatus.UNAVAILABLE
                    }
            }
        }

        private fun nanoEngine(generationConfig: GenerationConfig?): NanoEngine? {
            val component = googleComponent ?: return null
            return nanoEngines.getOrPut(NanoConfigKey(generationConfig)) {
                NanoEngine(
                    model = component.newGenerativeModel(generationConfig),
                    quota = nanoQuota,
                    enabled = { remoteSettings.values.value.nanoEnabled },
                )
            }
        }

        private suspend fun NanoEngine.isDownloadable(): Boolean =
            try {
                checkStatus() == OnDeviceModelStatusInterop.DOWNLOADABLE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }

        /** ConcurrentHashMap has no null keys, and "no configuration" is a real, distinct configuration. */
        private data class NanoConfigKey(
            val config: GenerationConfig?,
        )

        private companion object {
            const val TAG = "OnDeviceBridge"
            const val GOOGLE_COMPONENT = "com.google.firebase.ai.ondevice.FirebaseAIOnDeviceComponent"
            const val MEDIAPIPE_MODEL_ID = "gemma-mediapipe"

            /** The configuration Munin's models use, so status is read for the same model they run. */
            val STABLE_CONFIG = GenerationConfig(ModelConfig(ModelReleaseStage.STABLE, ModelPreference.FULL))
        }
    }

/** Lets the registrar, which Firebase creates by name, reach the app's single [OnDeviceBridge]. */
@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface OnDeviceBridgeEntryPoint {
    fun onDeviceBridge(): OnDeviceBridge
}

/**
 * Fills Firebase AI Logic's on-device slot with [OnDeviceBridge]. Listed in this module's manifest, where
 * the registrar from `firebase-ai-ondevice` is removed, so this is the only provider.
 */
class MuninOnDeviceRegistrar : ComponentRegistrar {
    override fun getComponents(): List<Component<*>> =
        listOf(
            Component
                .builder(FirebaseAIOnDeviceGenerativeModelFactory::class.java)
                .name(LIBRARY_NAME)
                .add(Dependency.required(Context::class.java))
                .factory { container -> factoryFor(container.get(Context::class.java)) }
                .build(),
        )

    private fun factoryFor(context: Context): FirebaseAIOnDeviceGenerativeModelFactory =
        factoryOverride
            ?: EntryPointAccessors
                .fromApplication(context, OnDeviceBridgeEntryPoint::class.java)
                .onDeviceBridge()
                .factory

    internal companion object {
        private const val LIBRARY_NAME = "munin-ondevice"

        /** Replaces the Hilt-provided factory in tests, which run without the app's object graph. */
        @Volatile
        internal var factoryOverride: FirebaseAIOnDeviceGenerativeModelFactory? = null
    }
}
