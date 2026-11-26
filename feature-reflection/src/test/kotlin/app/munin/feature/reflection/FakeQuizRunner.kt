package app.munin.feature.reflection

import app.munin.core.ai.inference.InferenceOutcome
import app.munin.core.ai.inference.InferenceReceipt
import app.munin.core.ai.inference.InferenceRequest
import app.munin.core.ai.inference.InferenceRunner
import app.munin.core.ai.inference.QuizItem
import app.munin.core.routing.AiEngine
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.PayloadForm
import app.munin.core.routing.ReasonCode
import app.munin.core.routing.Route
import app.munin.core.routing.RouteDecision

/** Answers `QUIZ` with [answer] from [engine], or, with no answer, the way the rules do. */
internal class FakeQuizRunner(
    private val answer: QuizItem? = null,
    private val engine: AiEngine? = AiEngine.NANO,
    private val modelId: String? = "gemini-nano-test",
) : InferenceRunner {
    val requests = mutableListOf<InferenceRequest<*>>()

    override suspend fun <T : Any> run(request: InferenceRequest<T>): InferenceOutcome<T> {
        requests += request
        val byModel = answer != null
        val receipt =
            InferenceReceipt(
                task = request.definition.task,
                route = if (byModel) Route.ON_DEVICE_ONLY else Route.RULES,
                engine = if (byModel) engine else AiEngine.RULES,
                modelId = if (byModel) modelId else "rules",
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
