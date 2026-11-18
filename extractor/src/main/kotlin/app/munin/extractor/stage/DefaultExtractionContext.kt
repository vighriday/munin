package app.munin.extractor.stage

import app.munin.core.model.Confidence
import app.munin.core.model.SignalState
import app.munin.extractor.model.StageId

/**
 * In-memory [ExtractionContext] for a single item's pipeline run. Stage outputs are
 * content-addressed by [StageId]; checkpoints drive idempotent short-circuiting. (A
 * persistent checkpoint store for crash-resume is later work; this is the runtime accumulator.)
 */
class DefaultExtractionContext(
    override val itemId: String,
    override val extractorVersion: String,
) : ExtractionContext {
    private data class Entry(val output: Any, val state: SignalState, val confidence: Confidence)

    private val outputs = mutableMapOf<StageId, Entry>()
    private val checkpoints = mutableSetOf<StageId>()

    @Suppress("UNCHECKED_CAST")
    override fun <T> readOutput(stage: StageId): T? = outputs[stage]?.output as? T

    override fun <T : Any> writeOutput(
        stage: StageId,
        output: T,
        state: SignalState,
        confidence: Confidence,
    ) {
        outputs[stage] = Entry(output, state, confidence)
    }

    override fun checkpoint(stage: StageId) {
        checkpoints.add(stage)
    }

    override fun isCheckpointed(stage: StageId): Boolean = stage in checkpoints

    /** Signal state a stage recorded, or `null` if it never wrote output. */
    fun stateOf(stage: StageId): SignalState? = outputs[stage]?.state

    val completedStages: Set<StageId> get() = checkpoints.toSet()
}
