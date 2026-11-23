package app.munin.core.ai.inference

import app.munin.core.ai.firebase.FirebaseBootstrap
import app.munin.core.routing.AiTask
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.FirebaseAI
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.InferenceSource
import com.google.firebase.ai.OnDeviceConfig
import com.google.firebase.ai.OnDeviceModelOption
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.JsonSchema
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private const val ON_DEVICE_DEADLINE_MS = 120_000L
private const val CLOUD_DEADLINE_MS = 30_000L

/** Firebase AI Logic's four inference modes, with how long Munin waits for each. */
internal enum class ModelMode(
    val deadlineMs: Long,
) {
    ONLY_ON_DEVICE(ON_DEVICE_DEADLINE_MS),
    PREFER_ON_DEVICE(ON_DEVICE_DEADLINE_MS),
    PREFER_IN_CLOUD(ON_DEVICE_DEADLINE_MS),
    ONLY_IN_CLOUD(CLOUD_DEADLINE_MS),
}

/** A model's reply. [value] is null when the reply can't be read as the requested output. */
internal class ModelReply<out T>(
    val value: T?,
    val text: String,
    val onDevice: Boolean,
)

/** One piece of a streamed reply. */
internal class ModelChunk(
    val text: String,
    val onDevice: Boolean,
)

/**
 * One model, configured for one task and inference mode. [P] is the privacy boundary: the on-device
 * handle takes any prompt, and a cloud-capable handle takes only a [CloudPrompt], which can't hold
 * private text.
 */
internal interface ModelHandle<in P : TaskPrompt> {
    val mode: ModelMode

    /** The cloud model this handle would use. An on-device-only handle has none to speak of. */
    val modelName: String

    suspend fun <T : Any> generateObject(
        prompt: P,
        schema: JsonSchema<T>,
    ): ModelReply<T>

    suspend fun generateText(prompt: P): ModelReply<String>

    fun streamText(prompt: P): Flow<ModelChunk>
}

internal typealias OnDeviceModel = ModelHandle<TaskPrompt>
internal typealias HybridModel = ModelHandle<CloudPrompt>
internal typealias CloudModel = ModelHandle<CloudPrompt>

/** The cloud can't be used right now: Sealed mode, or a build with no Firebase project. */
internal class CloudUnavailableException : Exception("The cloud is not available")

/** Builds the model for a task in each inference mode. */
internal interface ModelHandles {
    fun onDevice(spec: TaskSpec): OnDeviceModel

    suspend fun preferOnDevice(spec: TaskSpec): HybridModel

    suspend fun preferInCloud(spec: TaskSpec): HybridModel

    suspend fun onlyInCloud(spec: TaskSpec): CloudModel
}

/**
 * The real handles, one Firebase AI Logic model per call so a deleted cloud app is never reused.
 * `ONLY_ON_DEVICE` runs on the network-free sealed app, so even Sealed mode calls Firebase AI Logic. The
 * other three modes run on the real project. Every mode that can use the device asks for Gemini Nano 4
 * Full, and the bridge walks down from there to what this phone really has.
 */
@OptIn(PublicPreviewAPI::class)
@Singleton
internal class FirebaseModelHandles
    @Inject
    constructor(
        private val bootstrap: FirebaseBootstrap,
        private val settings: InferenceSettings,
    ) : ModelHandles {
        override fun onDevice(spec: TaskSpec): OnDeviceModel =
            FirebaseHandle(
                model =
                    ai(bootstrap.sealedApp()).generativeModel(
                        modelName = ON_DEVICE_MODEL_NAME,
                        systemInstruction = content { text(spec.system) },
                        onDeviceConfig = onDeviceConfig(InferenceMode.ONLY_ON_DEVICE, spec),
                    ),
                mode = ModelMode.ONLY_ON_DEVICE,
                modelName = ON_DEVICE_MODEL_NAME,
            )

        override suspend fun preferOnDevice(spec: TaskSpec): HybridModel =
            cloudCapable(ModelMode.PREFER_ON_DEVICE, InferenceMode.PREFER_ON_DEVICE, spec)

        override suspend fun preferInCloud(spec: TaskSpec): HybridModel =
            cloudCapable(ModelMode.PREFER_IN_CLOUD, InferenceMode.PREFER_IN_CLOUD, spec)

        override suspend fun onlyInCloud(spec: TaskSpec): CloudModel =
            cloudCapable(ModelMode.ONLY_IN_CLOUD, InferenceMode.ONLY_IN_CLOUD, spec)

        private suspend fun cloudCapable(
            mode: ModelMode,
            inferenceMode: InferenceMode,
            spec: TaskSpec,
        ): ModelHandle<CloudPrompt> {
            // Read again here, so a switch to Sealed mode after routing still stops the request.
            val app = bootstrap.cloudAppOrNull(settings.mode()) ?: throw CloudUnavailableException()
            val remote = settings.remote()
            val modelName = if (spec.task == AiTask.CARD_CHAT) remote.chatModel else remote.cloudModel
            return FirebaseHandle(
                model =
                    ai(app).generativeModel(
                        modelName = modelName,
                        // Temperature stays on the device: Gemini 3 and later ignore it.
                        generationConfig = generationConfig { maxOutputTokens = spec.maxOutputTokens },
                        systemInstruction = content { text(spec.system) },
                        requestOptions = RequestOptions(timeoutInMillis = CLOUD_DEADLINE_MS),
                        onDeviceConfig = onDeviceConfig(inferenceMode, spec),
                    ),
                mode = mode,
                modelName = modelName,
            )
        }

        private fun ai(app: FirebaseApp): FirebaseAI = Firebase.ai(app = app, backend = GenerativeBackend.googleAI())

        private fun onDeviceConfig(
            mode: InferenceMode,
            spec: TaskSpec,
        ) = OnDeviceConfig(
            mode = mode,
            maxOutputTokens = spec.maxOutputTokens,
            temperature = spec.temperature,
            modelOption = OnDeviceModelOption.PREVIEW,
        )

        private companion object {
            /** Only the cloud uses a model name, and this model has no cloud side. */
            const val ON_DEVICE_MODEL_NAME = "gemini-on-device"
        }
    }

@OptIn(PublicPreviewAPI::class)
private class FirebaseHandle<in P : TaskPrompt>(
    private val model: GenerativeModel,
    override val mode: ModelMode,
    override val modelName: String,
) : ModelHandle<P> {
    override suspend fun <T : Any> generateObject(
        prompt: P,
        schema: JsonSchema<T>,
    ): ModelReply<T> {
        val response = model.generateObject(schema, prompt.toContent())
        return ModelReply(
            value = response.getObject(),
            text = response.response.text.orEmpty(),
            onDevice = response.response.inferenceSource == InferenceSource.ON_DEVICE,
        )
    }

    override suspend fun generateText(prompt: P): ModelReply<String> {
        val response = model.generateContent(prompt.toContent())
        val text = response.text.orEmpty()
        return ModelReply(text, text, response.inferenceSource == InferenceSource.ON_DEVICE)
    }

    override fun streamText(prompt: P): Flow<ModelChunk> =
        model.generateContentStream(prompt.toContent()).map { chunk ->
            ModelChunk(chunk.text.orEmpty(), chunk.inferenceSource == InferenceSource.ON_DEVICE)
        }

    private fun TaskPrompt.toContent(): Content {
        val frame = image
        val input = user
        return content {
            frame?.let { image(it) }
            text(input)
        }
    }
}
