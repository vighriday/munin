package app.munin.extractor.model

import app.munin.core.model.SignalState

/** Identifies a node in the extraction DAG (e.g. "caption", "ocr", "fusion"). */
@JvmInline
value class StageId(val value: String) {
    init {
        require(value.isNotBlank()) { "StageId must not be blank" }
    }

    override fun toString(): String = value
}

/** Which processing tier a stage belongs to. */
enum class ExecutionTier { TIER_1, TIER_2 }

/**
 * Outcome of running one stage. [Degraded]/[Failed] set the field's signal state but
 * do **not** abort the pipeline; [Retry] is a transient error → WorkManager backoff.
 */
sealed interface StageResult {
    data object Ok : StageResult

    data class Degraded(val reason: String) : StageResult

    data class Failed(val reason: String) : StageResult

    data object Retry : StageResult
}

/** Per-item pipeline progress for a "why is this still processing?" UI. */
data class ExtractionProgress(
    val completedStages: Set<StageId>,
    val runningStage: StageId?,
    val overallState: SignalState,
)
