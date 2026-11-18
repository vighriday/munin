package app.munin.extractor.stage

import app.munin.core.model.Confidence
import app.munin.core.model.SignalState
import app.munin.extractor.model.ExecutionTier
import app.munin.extractor.model.StageId
import app.munin.extractor.model.StageResult

/**
 * One idempotent, resumable node in the extraction DAG. Reads
 * immutable upstream context, writes its output + signal_state + confidence, and is
 * keyed by (itemId, stageId, extractorVersion) for crash-safe resumability.
 */
interface Stage {
    val id: StageId
    val dependsOn: Set<StageId>
    val tier: ExecutionTier

    suspend fun run(ctx: ExtractionContext): StageResult
}

/** Mutable, per-item accumulator threaded through the DAG (never shared across items). */
interface ExtractionContext {
    val itemId: String
    val extractorVersion: String

    fun <T> readOutput(stage: StageId): T?

    fun <T : Any> writeOutput(
        stage: StageId,
        output: T,
        state: SignalState,
        confidence: Confidence,
    )

    fun checkpoint(stage: StageId)

    fun isCheckpointed(stage: StageId): Boolean
}
