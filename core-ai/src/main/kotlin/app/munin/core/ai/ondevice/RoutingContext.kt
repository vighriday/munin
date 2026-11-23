package app.munin.core.ai.ondevice

import app.munin.core.routing.DetectedLanguage
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The on-device engines the bridge chooses between. A Nano kind names the configuration asked of AICore,
 * not the model that answered: AICore may serve a preview request with an older model, so only
 * [EngineAttempt.modelId] says which model it was.
 */
enum class EngineKind(
    val isNano: Boolean = false,
) {
    /** Latest preview model, full capability: Gemini Nano 4 Full where AICore offers it. */
    NANO_PREVIEW_FULL(isNano = true),

    /** Latest preview model, tuned for speed: Gemini Nano 4 Fast where AICore offers it. */
    NANO_PREVIEW_FAST(isNano = true),

    /** Latest stable model: Gemini Nano 3 or 2. */
    NANO_STABLE(isNano = true),
    GEMMA_LITERTLM,
    GEMMA_MEDIAPIPE,
}

/** How one engine's attempt at a request ended. */
enum class AttemptOutcome {
    SERVED,

    /** AICore is rate-limiting; retried with backoff before the next engine is tried. */
    BUSY,

    /** The app used up its daily quota, so the engine is out until local midnight. */
    QUOTA_EXHAUSTED,

    /** The engine refuses to run while the app is in the background. */
    BLOCKED_IN_BACKGROUND,

    /** The engine cannot run on this phone right now. */
    UNAVAILABLE,

    FAILED,
}

/** One engine tried for one request. [detail] names the failure's type and never carries prompt text. */
data class EngineAttempt(
    val engine: EngineKind,
    val outcome: AttemptOutcome,
    val modelId: String? = null,
    val detail: String? = null,
)

/**
 * Travels with one Firebase AI Logic call in the coroutine context, which reaches the on-device bridge
 * through the SDK's suspend chain and through flow collection. It tells the bridge the language of the
 * data, and brings back what the SDK's response cannot say: which engine served the request and why the
 * others did not. Each request has its own instance, so concurrent traces never mix.
 */
class RoutingContext(
    val requestId: String,
    val language: DetectedLanguage? = null,
) : AbstractCoroutineContextElement(RoutingContext) {
    private val attempts = CopyOnWriteArrayList<EngineAttempt>()

    /** Every attempt so far, in order. */
    val trace: List<EngineAttempt> get() = attempts.toList()

    /** The attempt that produced the answer, if an on-device engine did. */
    val served: EngineAttempt? get() = attempts.lastOrNull { it.outcome == AttemptOutcome.SERVED }

    internal fun record(attempt: EngineAttempt) {
        attempts += attempt
    }

    companion object Key : CoroutineContext.Key<RoutingContext>
}
