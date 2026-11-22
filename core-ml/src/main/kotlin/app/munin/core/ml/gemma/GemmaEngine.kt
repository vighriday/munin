package app.munin.core.ml.gemma

import android.content.Context
import app.munin.core.common.MuninLogger
import app.munin.core.ml.MemoryReleasable
import app.munin.core.ml.ModelSpec
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** One request to Gemma. With [jsonSchema], the output is constrained to JSON matching that schema. */
class GemmaRequest(
    val text: String,
    val system: String? = null,
    /** An encoded image (JPEG or PNG). */
    val image: ByteArray? = null,
    val maxOutputTokens: Int? = null,
    val temperature: Float? = null,
    val topK: Int? = null,
    val seed: Int? = null,
    val jsonSchema: String? = null,
) {
    fun withText(newText: String): GemmaRequest =
        GemmaRequest(newText, system, image, maxOutputTokens, temperature, topK, seed, jsonSchema)

    fun withJsonSchema(schema: String): GemmaRequest =
        GemmaRequest(text, system, image, maxOutputTokens, temperature, topK, seed, schema)
}

/** Thrown when the Gemma model can't be loaded on this phone. */
class GemmaUnavailableException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Gemma 4 on this phone. Runs in the foreground and the background, one request at a time. */
interface GemmaEngine : MemoryReleasable {
    val modelId: String

    /** True when the model file is present and hasn't failed to load. */
    val isInstalled: Boolean

    suspend fun generate(request: GemmaRequest): String

    fun stream(request: GemmaRequest): Flow<String>

    /** Loads the model ahead of the first request. */
    suspend fun warmup()
}

/** A loaded model. The seam that keeps the native runtime out of [LiteRtGemmaEngine]'s logic. */
internal interface GemmaRuntime : AutoCloseable {
    fun stream(request: GemmaRequest): Flow<String>
}

/**
 * Gemma 4 through LiteRT-LM. The model loads on first use and stays loaded until memory pressure
 * releases it. A runtime with the vision backend costs more memory, so it loads only once a request
 * carries an image. If the model can't load at all, the engine reports itself as not installed until the
 * file changes, instead of retrying an expensive failure on every request.
 */
class LiteRtGemmaEngine internal constructor(
    private val modelFile: File,
    override val modelId: String,
    private val logger: MuninLogger,
    private val loadRuntime: (File, Boolean) -> GemmaRuntime,
) : GemmaEngine {
    private val mutex = Mutex()
    private var loaded: LoadedRuntime? = null

    @Volatile private var failedFileStamp: Long? = null

    @Volatile private var releaseWhenIdle = false

    private class LoadedRuntime(
        val runtime: GemmaRuntime,
        val hasVision: Boolean,
    )

    override val isInstalled: Boolean
        get() = modelFile.exists() && failedFileStamp != modelFile.lastModified()

    override suspend fun generate(request: GemmaRequest): String {
        val output = StringBuilder()
        stream(request).collect { output.append(it) }
        return output.toString()
    }

    override fun stream(request: GemmaRequest): Flow<String> =
        flow {
            mutex.withLock {
                try {
                    val runtime = withContext(Dispatchers.IO) { runtimeFor(needsVision = request.image != null) }
                    emitAll(runtime.stream(request).flowOn(Dispatchers.IO))
                } finally {
                    if (releaseWhenIdle) closeRuntime()
                }
            }
        }

    override suspend fun warmup() {
        mutex.withLock { withContext(Dispatchers.IO) { runtimeFor(needsVision = false) } }
    }

    /** Called from memory-pressure callbacks, so it never waits for a running inference. */
    override fun releaseNativeMemory() {
        if (mutex.tryLock()) {
            try {
                closeRuntime()
            } finally {
                mutex.unlock()
            }
        } else {
            releaseWhenIdle = true
        }
    }

    private fun runtimeFor(needsVision: Boolean): GemmaRuntime {
        loaded?.let { current ->
            if (!needsVision || current.hasVision) return current.runtime
            closeRuntime()
        }
        if (!modelFile.exists()) throw GemmaUnavailableException("The Gemma model is not installed")
        return try {
            loadRuntime(modelFile, needsVision).also { loaded = LoadedRuntime(it, needsVision) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Throwable: on a phone short of memory, loading can raise OutOfMemoryError.
            failedFileStamp = modelFile.lastModified()
            logger.w(TAG, "Gemma could not load: ${e::class.java.simpleName}")
            throw GemmaUnavailableException("The Gemma model could not load", e)
        }
    }

    private fun closeRuntime() {
        releaseWhenIdle = false
        val current = loaded ?: return
        loaded = null
        try {
            current.runtime.close()
        } catch (e: Exception) {
            logger.w(TAG, "Gemma did not close cleanly: ${e::class.java.simpleName}")
        }
    }

    companion object {
        private const val TAG = "GemmaEngine"
        private const val MODELS_DIR = "models"

        /** The model's context window: the input budget plus room for the answer. */
        const val MAX_TOKENS = 4_096

        /** The engine for [spec], in app-private storage, on the real LiteRT-LM runtime. */
        fun create(
            context: Context,
            logger: MuninLogger,
            spec: ModelSpec,
        ): LiteRtGemmaEngine {
            val app = context.applicationContext
            return LiteRtGemmaEngine(
                modelFile = File(app.filesDir, "$MODELS_DIR/${spec.fileName}"),
                modelId = spec.modelId,
                logger = logger,
                loadRuntime = { file, vision -> LiteRtRuntime.load(file, vision, app.cacheDir.path) },
            )
        }
    }
}

/** The real runtime: GPU first, CPU when the GPU backend can't start on this phone. */
@OptIn(ExperimentalApi::class)
private class LiteRtRuntime(
    private val engine: Engine,
) : GemmaRuntime {
    override fun stream(request: GemmaRequest): Flow<String> =
        flow {
            val conversation: Conversation = engine.createConversation(request.conversationConfig())
            try {
                val responseFormat = request.jsonSchema?.let { ResponseFormat.json(it) }
                val replies =
                    conversation.sendMessageAsync(
                        contents = request.contents(),
                        responseFormat = responseFormat,
                    )
                emitAll(replies.map { it.text() })
            } finally {
                conversation.close()
            }
        }

    override fun close() = engine.close()

    private fun GemmaRequest.conversationConfig() =
        ConversationConfig(
            systemInstruction = system?.let { Contents.of(it) },
            samplerConfig = samplerConfig(),
            maxOutputToken = maxOutputTokens,
        )

    /** Null keeps the model's own defaults when the request sets nothing. */
    private fun GemmaRequest.samplerConfig(): SamplerConfig? {
        if (temperature == null && topK == null && seed == null) return null
        return SamplerConfig(
            topK = topK ?: DEFAULT_TOP_K,
            topP = DEFAULT_TOP_P,
            temperature = (temperature ?: DEFAULT_TEMPERATURE).toDouble(),
            seed = seed ?: 0,
        )
    }

    private fun GemmaRequest.contents(): Contents {
        val parts =
            buildList {
                image?.let { add(Content.ImageBytes(it)) }
                add(Content.Text(text))
            }
        return Contents.of(parts)
    }

    private fun Message.text(): String =
        contents.contents
            .filterIsInstance<Content.Text>()
            .joinToString(separator = "") { it.text }

    companion object {
        private const val DEFAULT_TOP_K = 40
        private const val DEFAULT_TOP_P = 0.95
        private const val DEFAULT_TEMPERATURE = 0.7f

        fun load(
            file: File,
            vision: Boolean,
            cacheDir: String,
        ): GemmaRuntime {
            var failure: Throwable? = null
            for (backend in listOf<() -> Backend>({ Backend.GPU() }, { Backend.CPU() })) {
                try {
                    val engine =
                        Engine(
                            EngineConfig(
                                modelPath = file.absolutePath,
                                backend = backend(),
                                visionBackend = if (vision) backend() else null,
                                maxNumTokens = LiteRtGemmaEngine.MAX_TOKENS,
                                cacheDir = cacheDir,
                            ),
                        )
                    engine.initialize()
                    return LiteRtRuntime(engine)
                } catch (e: Throwable) {
                    failure = e
                }
            }
            throw GemmaUnavailableException("No LiteRT-LM backend could start", failure)
        }
    }
}
