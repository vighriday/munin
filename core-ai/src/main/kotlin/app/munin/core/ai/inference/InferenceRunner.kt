package app.munin.core.ai.inference

import app.munin.core.routing.RouteDecision

/**
 * Runs Munin's AI tasks. [HybridInference] is the app's only implementation, so every feature that asks
 * a model goes through the privacy router, Firebase AI Logic and the AI ledger; tests supply their own.
 */
interface InferenceRunner {
    /** Runs a task to completion. A model failure never throws: the request's fallback answers. */
    suspend fun <T : Any> run(request: InferenceRequest<T>): InferenceOutcome<T>

    /** Where [request] would go right now, without running it. */
    suspend fun preview(request: InferenceRequest<*>): RouteDecision
}
