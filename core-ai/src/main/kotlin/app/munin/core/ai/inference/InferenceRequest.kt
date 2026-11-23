package app.munin.core.ai.inference

import android.graphics.Bitmap
import app.munin.core.model.SensitivityLevel
import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiTask
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.ReasonCode
import app.munin.core.routing.Route

/**
 * One AI request. [vars] fill the task's prompt. [minimized] replaces the private ones if Boost sends the
 * task's minimized form. [fallback] is the deterministic answer, used whenever no model may or can run.
 */
class InferenceRequest<T : Any>(
    val definition: TaskDefinition<T>,
    val vars: Map<String, DeviceText>,
    val minimized: Map<String, MinimizedText> = emptyMap(),
    /** The sensitivity already stored for the memory this request draws on. */
    val storedSensitivity: SensitivityLevel? = null,
    /** The frame a vision task looks at. It can never leave the phone. */
    val image: Bitmap? = null,
    val memoryId: String? = null,
    val fallback: () -> T,
)

/** How a request ended. */
sealed interface InferenceOutcome<out T : Any> {
    val receipt: InferenceReceipt

    /** The answer, or null for a refused request. */
    val valueOrNull: T?

    /** A model answered. */
    data class Model<T : Any>(
        val value: T,
        override val receipt: InferenceReceipt,
    ) : InferenceOutcome<T> {
        override val valueOrNull: T get() = value
    }

    /** No model may or can answer, so the caller's deterministic fallback did. */
    data class Rules<T : Any>(
        val value: T,
        override val receipt: InferenceReceipt,
    ) : InferenceOutcome<T> {
        override val valueOrNull: T get() = value
    }

    /** The fallback answered for now, and the work should run again when the app is in the foreground. */
    data class Deferred<T : Any>(
        val value: T,
        override val receipt: InferenceReceipt,
    ) : InferenceOutcome<T> {
        override val valueOrNull: T get() = value
    }

    /** Excluded content: nothing processed it, and there is no answer. */
    data class Refused(
        override val receipt: InferenceReceipt,
    ) : InferenceOutcome<Nothing> {
        override val valueOrNull: Nothing? get() = null
    }
}

/**
 * What ran, where, and why, for provenance. [modelId] is what the engine itself reported, so a Gemini
 * Nano answer names the real model (see [app.munin.core.routing.GeminiNanoModel]). [engine] is null for a
 * refused request, and for an on-device answer the bridge didn't report an engine for.
 */
data class InferenceReceipt(
    val task: AiTask,
    val route: Route,
    val engine: AiEngine?,
    val modelId: String?,
    val inferenceMode: String?,
    val reasons: List<ReasonCode>,
    val latencyMs: Long,
    val estimatedTokens: Int,
    val origin: DataOrigin,
    /** True if any request of this call may have reached the cloud, even one that failed. */
    val sentToCloud: Boolean,
)
