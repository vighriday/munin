package app.munin.extractor.pipeline

import app.munin.extractor.model.ExecutionTier
import app.munin.extractor.model.StageId
import app.munin.extractor.model.StageResult
import app.munin.extractor.stage.ExtractionContext
import app.munin.extractor.stage.Stage

sealed interface PipelineOutcome {
    data object Complete : PipelineOutcome

    data class NeedsRetry(val stage: StageId) : PipelineOutcome
}

/**
 * Runs the stage DAG for one item + tier. Stages execute in
 * dependency (topological) order; a completed (checkpointed) stage short-circuits
 * (idempotent); `Degraded`/`Failed` degrade the field but do **not** abort; `Retry`
 * stops the run so WorkManager can back off and resume at the first incomplete stage.
 */
class ExtractionPipeline(
    private val stages: Set<Stage>,
) {
    suspend fun run(
        ctx: ExtractionContext,
        tier: ExecutionTier,
    ): PipelineOutcome {
        val ordered = topologicalOrder(stages.filter { it.tier == tier })
        for (stage in ordered) {
            if (ctx.isCheckpointed(stage.id)) continue
            when (stage.run(ctx)) {
                StageResult.Ok, is StageResult.Degraded, is StageResult.Failed -> ctx.checkpoint(stage.id)
                StageResult.Retry -> return PipelineOutcome.NeedsRetry(stage.id)
            }
        }
        return PipelineOutcome.Complete
    }

    /** Kahn's algorithm over `dependsOn`; deps outside this tier's set are ignored. */
    private fun topologicalOrder(active: List<Stage>): List<Stage> {
        val present = active.map { it.id }.toSet()
        val indegree = active.associate { s -> s.id to s.dependsOn.count { it in present } }.toMutableMap()
        val ready = ArrayDeque(active.filter { indegree.getValue(it.id) == 0 })
        val ordered = mutableListOf<Stage>()
        val done = mutableSetOf<StageId>()
        while (ready.isNotEmpty()) {
            val stage = ready.removeFirst()
            ordered += stage
            done += stage.id
            releaseDependents(stage.id, active, done, ready, indegree)
        }
        // Any leftover (a dependency cycle) is appended deterministically — never crash.
        active.filter { it.id !in done }.forEach { ordered += it }
        return ordered
    }

    private fun releaseDependents(
        completed: StageId,
        active: List<Stage>,
        done: Set<StageId>,
        ready: ArrayDeque<Stage>,
        indegree: MutableMap<StageId, Int>,
    ) {
        for (candidate in active) {
            if (candidate.id in done || candidate in ready || completed !in candidate.dependsOn) continue
            val remaining = indegree.getValue(candidate.id) - 1
            indegree[candidate.id] = remaining
            if (remaining == 0) ready.addLast(candidate)
        }
    }
}
