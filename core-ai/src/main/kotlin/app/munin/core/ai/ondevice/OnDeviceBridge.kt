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
import com.google.firebase.components.Component
import com.google.firebase.components.ComponentRegistrar
import com.google.firebase.components.Dependency
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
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

/** What the router needs to know about the on-device engines right now. */
interface OnDeviceEngineStates {
    val isForeground: Boolean

    /** The best state among Gemini Nano's configurations. */
    suspend fun nanoAvailability(): EngineAvailability

    /** The best state among the installed Gemma engines. */
    suspend fun gemmaAvailability(): EngineAvailability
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
 * LiteRT-LM wherever Nano can't serve. A request tries Gemini Nano 4 Full, Nano 4 Fast, the stable Nano,
 * then Gemma. Nano stays absent, never a crash, on a phone or build where it cannot load.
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
    ) : OnDeviceEngineStates {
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

        private val nanoLadder =
            NanoLadder(
                component = { googleComponent },
                quota = NanoQuotaTracker(Clock.systemDefaultZone()),
                enabled = { remoteSettings.values.value.nanoEnabled },
            )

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
                        engines = nanoLadder.engines(generationConfig) + gemmaSlots,
                        foreground = appForeground::isForeground,
                    )
            }

        /** Frees the loaded Gemma model under memory pressure. The next request loads it again. */
        fun releaseNativeMemory() {
            gemma?.releaseNativeMemory()
            mediaPipeGemma?.releaseNativeMemory()
        }

        override val isForeground: Boolean get() = appForeground.isForeground

        /** Gemini Nano's state, read from AICore across its configurations, preferring Nano 4. */
        suspend fun nanoStatus(): NanoStatus = nanoLadder.state().status

        override suspend fun nanoAvailability(): EngineAvailability = nanoLadder.state().availability

        override suspend fun gemmaAvailability(): EngineAvailability {
            val states = gemmaSlots.map { it.availability() }
            return GEMMA_PREFERENCE.firstOrNull { it in states } ?: EngineAvailability.ABSENT
        }

        /** Whether a Nano configuration can answer right now, whatever else could be fetched. */
        internal suspend fun nanoRunsNow(): Boolean = nanoLadder.state().availability.usable

        /**
         * The model id of the best Nano configuration AICore can fetch, or null if none can be. It names
         * the model AICore reports for that configuration, or plain Gemini Nano if it can't say yet.
         */
        internal suspend fun nanoDownloadModelId(): String? = nanoLadder.state().downloadTarget?.modelId()

        private companion object {
            const val TAG = "OnDeviceBridge"
            const val GOOGLE_COMPONENT = "com.google.firebase.ai.ondevice.FirebaseAIOnDeviceComponent"
            const val MEDIAPIPE_MODEL_ID = "gemma-mediapipe"
            val GEMMA_PREFERENCE = listOf(EngineAvailability.READY, EngineAvailability.DOWNLOADING)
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
