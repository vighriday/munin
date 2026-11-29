package app.munin.feature.knowledge.topic

import app.munin.core.ai.inference.InferenceOutcome
import app.munin.core.ai.inference.InferenceReceipt
import app.munin.core.ai.inference.InferenceRequest
import app.munin.core.ai.inference.InferenceRunner
import app.munin.core.routing.AiEngine
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.PayloadForm
import app.munin.core.routing.ReasonCode
import app.munin.core.routing.Route
import app.munin.core.routing.RouteDecision

/** Answers every request with [answer] from an on-device model, or, with none, the way the rules do. */
internal class ScriptedRunner(
    private val answer: Any? = null,
) : InferenceRunner {
    override suspend fun <T : Any> run(request: InferenceRequest<T>): InferenceOutcome<T> {
        val byModel = answer != null
        val receipt =
            InferenceReceipt(
                task = request.definition.task,
                route = if (byModel) Route.ON_DEVICE_ONLY else Route.RULES,
                engine = if (byModel) AiEngine.GEMMA else AiEngine.RULES,
                modelId = if (byModel) "gemma-4-test" else null,
                inferenceMode = null,
                reasons = listOf(ReasonCode.STAYED_PRIVATE_DATA),
                latencyMs = 1,
                estimatedTokens = 1,
                origin = DataOrigin.USER_PRIVATE,
                sentToCloud = false,
            )

        @Suppress("UNCHECKED_CAST")
        return if (answer == null) {
            InferenceOutcome.Rules(request.fallback(), receipt)
        } else {
            InferenceOutcome.Model(answer as T, receipt)
        }
    }

    override suspend fun preview(request: InferenceRequest<*>): RouteDecision =
        RouteDecision(Route.ON_DEVICE_ONLY, PayloadForm.FULL, listOf(ReasonCode.STAYED_PRIVATE_DATA))
}

/** No model can answer: every request gets its deterministic fallback. */
internal val rulesOnlyRunner = ScriptedRunner()
