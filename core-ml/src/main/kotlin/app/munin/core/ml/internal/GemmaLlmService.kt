package app.munin.core.ml.internal

import android.content.Context
import app.munin.core.common.MuninLogger
import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmResult
import app.munin.core.ml.LlmService
import app.munin.core.ml.ModelSpec
import app.munin.core.model.RunnerTier
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInference.LlmInferenceOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * The **top rung** of the LLM ladder: real on-device generative summarisation via
 * **Gemma on LiteRT-LM**, loaded as a MediaPipe `.task` through the GenAI [LlmInference] runtime. This
 * is the background-safe engine — deliberately NOT AICore / Gemini Nano / ML Kit GenAI, which are
 * `BACKGROUND_USE_BLOCKED` (foreground-only) and therefore banned for the background Extractor.
 *
 * **Delivery = download-on-first-run** (mirrors [EmbeddingGemmaModel]). The Gemma `.task` (hundreds of
 * MB–GBs) is NOT shipped in the APK; a provisioning step places it at [modelFile] in app-private
 * storage. Until the file is present + loads, [isAvailable] is **false** and [generate] refuses — so
 * the ladder's caller falls to the deterministic [DeterministicLlmService] rung. No crash, honest
 * degrade, and the SAME `generate` call flows through this engine unchanged once the model lands.
 *
 * **DEVICE-PROOF-PENDING:** the generative path is not runtime-proven until a Gemma `.task` is on a
 * phone. The availability gate, lazy load, fallback signalling, and prompt/threading here are proven
 * by unit tests against a fake engine; the native inference itself is device-gated.
 *
 * Thread-safe lazy load: the native [LlmInference] handle is created once on first use and reused
 * (recreating it is expensive). [close] releases it under memory pressure; the next call reloads.
 * Public so the composing module wires it; the ML glue stays in `:core-ml`.
 */
class GemmaLlmService(
    private val modelFile: File,
    private val logger: MuninLogger,
    private val modelId: String,
    private val engineFactory: (File, LlmBudget) -> LlmEngine,
) : LlmService {
    @Volatile private var engine: LlmEngine? = null

    /**
     * True only when a Gemma `.task` is present on this device (an engine can be built). We probe the
     * file rather than eagerly loading, so this is cheap to poll; the heavy native load happens lazily
     * in [generate]. When absent, the caller walks down to the deterministic rung.
     */
    override val isAvailable: Boolean
        get() = engine != null || modelFile.exists()

    override suspend fun generate(
        prompt: String,
        budget: LlmBudget,
    ): LlmResult =
        withContext(Dispatchers.Default) {
            val active =
                try {
                    ensureLoaded(budget)
                } catch (e: CancellationException) {
                    throw e // structured cancellation must propagate
                } catch (e: Throwable) {
                    // Throwable, not Exception: LlmInference.createFromOptions can OutOfMemoryError on a
                    // 3-4GB device (OOM is an Error, not an Exception) — exactly the low-RAM device the
                    // fallback ladder exists for. Any load failure → honest empty result,
                    // the ladder falls to the deterministic rung. No crash, honest degrade.
                    logger.w(TAG, "Gemma LLM unavailable, deferring to fallback rung: ${e.message}")
                    return@withContext LlmResult(text = "", confidence = 0f)
                }
            // Enforce the declared latency budget: the native
            // generateResponse is BLOCKING and does not observe coroutine cancellation, so a bare
            // withTimeoutOrNull around it cancels the coroutine but leaves the whole worker blocked on
            // the native thread until it finishes — the budget wasn't actually enforced. runInterruptible
            // runs the blocking call so cancellation is delivered as a thread INTERRUPT: MediaPipe that
            // honors interruption aborts promptly; even one that does not, the worker coroutine unblocks
            // on timeout and the ladder falls to the deterministic rung (the lingering native thread is
            // isolated on the IO pool, not holding the extraction worker). Either way the budget is real.
            val text =
                try {
                    withTimeoutOrNull(budget.maxLatencyMs) {
                        runInterruptible(Dispatchers.IO) { active.generate(prompt).trim() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logger.w(TAG, "Gemma generation failed, deferring to fallback rung: ${e.message}")
                    null
                }
            if (text.isNullOrBlank()) {
                LlmResult(text = "", confidence = 0f)
            } else {
                // Generative confidence is higher than the extractive floor (0.5) but still bounded —
                // an on-device small model is capable, not authoritative. Stamp the HIGH tier + the
                // tier-selected model id — the ONLY place a real model actually ran, and
                // the id is the exact variant that ran (e2b on MID, e4b on HIGH), never a fixed label.
                LlmResult(
                    text = text,
                    confidence = GENERATIVE_CONFIDENCE,
                    truncated = false,
                    runnerTier = RunnerTier.ON_DEVICE_HIGH,
                    modelId = modelId,
                )
            }
        }

    /** Release the native handle (memory pressure / shutdown). Next [generate] reloads lazily. */
    fun close() {
        synchronized(this) {
            engine?.close()
            engine = null
        }
    }

    /** MemoryReleasable: called by the app's ComponentCallbacks2 on memory pressure. */
    override fun releaseNativeMemory() = close()

    private fun ensureLoaded(budget: LlmBudget): LlmEngine {
        engine?.let { return it }
        return synchronized(this) {
            engine ?: createEngine(budget).also { engine = it }
        }
    }

    private fun createEngine(budget: LlmBudget): LlmEngine {
        require(modelFile.exists()) { "Gemma model not present at ${modelFile.path}" }
        return engineFactory(modelFile, budget).also {
            logger.i(TAG, "Gemma LLM loaded from ${modelFile.name}")
        }
    }

    /**
     * The minimal engine surface [GemmaLlmService] depends on — one blocking generation + close. The
     * production impl wraps MediaPipe [LlmInference]; tests substitute a fake so the orchestration
     * (availability gate, lazy load, blank handling, fallback) is provable without native code.
     */
    interface LlmEngine {
        fun generate(prompt: String): String

        fun close()
    }

    companion object {
        private const val TAG = "GemmaLlm"
        private const val MODELS_DIR = "models"
        private const val GENERATIVE_CONFIDENCE = 0.7f

        /**
         * Production constructor: resolves the tier-selected model path under app-private storage
         * (`filesDir/models/<spec.fileName>`) and wires the real MediaPipe [LlmInference] engine,
         * stamping [spec]'s honest model id on every output. The DI provider calls this with the
         * variant [ModelCatalog] chose for the device tier; unit tests use the primary constructor
         * directly with a fake [engineFactory] and a temp [File], so no Context is needed.
         */
        fun create(
            context: Context,
            logger: MuninLogger,
            spec: ModelSpec,
        ): GemmaLlmService {
            val app = context.applicationContext
            return GemmaLlmService(
                modelFile = File(app.filesDir, "$MODELS_DIR/${spec.fileName}"),
                logger = logger,
                modelId = spec.modelId,
                engineFactory = { file, budget -> defaultEngine(app, file, budget) },
            )
        }

        /** Builds the real MediaPipe LLM Inference engine over the on-device Gemma `.task`. */
        private fun defaultEngine(
            context: Context,
            file: File,
            budget: LlmBudget,
        ): LlmEngine =
            object : LlmEngine {
                private val inference: LlmInference =
                    LlmInference.createFromOptions(
                        context,
                        LlmInferenceOptions.builder()
                            .setModelPath(file.absolutePath)
                            .setMaxTokens(budget.maxOutputTokens)
                            .build(),
                    )

                override fun generate(prompt: String): String = inference.generateResponse(prompt) ?: ""

                override fun close() = inference.close()
            }
    }
}
