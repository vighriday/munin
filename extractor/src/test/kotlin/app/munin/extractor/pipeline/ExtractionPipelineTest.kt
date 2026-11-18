package app.munin.extractor.pipeline

import app.munin.extractor.model.ExecutionTier
import app.munin.extractor.model.StageId
import app.munin.extractor.model.StageResult
import app.munin.extractor.stage.DefaultExtractionContext
import app.munin.extractor.stage.ExtractionContext
import app.munin.extractor.stage.Stage
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

private class RecordingStage(
    id: String,
    override val dependsOn: Set<StageId> = emptySet(),
    override val tier: ExecutionTier = ExecutionTier.TIER_1,
    private val result: StageResult = StageResult.Ok,
    private val log: MutableList<String>,
) : Stage {
    override val id: StageId = StageId(id)

    override suspend fun run(ctx: ExtractionContext): StageResult {
        log += id.value
        return result
    }
}

class ExtractionPipelineTest {
    private fun context() = DefaultExtractionContext(itemId = "item-1", extractorVersion = "test@1")

    @Test
    fun `stages run in dependency order`() =
        runTest {
            val log = mutableListOf<String>()
            val a = RecordingStage("a", log = log)
            val b = RecordingStage("b", dependsOn = setOf(StageId("a")), log = log)
            val c = RecordingStage("c", dependsOn = setOf(StageId("b")), log = log)
            // Deliberately shuffled insertion order.
            val pipeline = ExtractionPipeline(setOf(c, a, b))

            val outcome = pipeline.run(context(), ExecutionTier.TIER_1)

            assertThat(outcome).isEqualTo(PipelineOutcome.Complete)
            assertThat(log).containsExactly("a", "b", "c").inOrder()
        }

    @Test
    fun `checkpointed stage short-circuits`() =
        runTest {
            val log = mutableListOf<String>()
            val a = RecordingStage("a", log = log)
            val b = RecordingStage("b", dependsOn = setOf(StageId("a")), log = log)
            val ctx = context().apply { checkpoint(StageId("a")) }

            ExtractionPipeline(setOf(a, b)).run(ctx, ExecutionTier.TIER_1)

            assertThat(log).containsExactly("b")
        }

    @Test
    fun `retry stops the run before downstream stages`() =
        runTest {
            val log = mutableListOf<String>()
            val a = RecordingStage("a", log = log)
            val b = RecordingStage("b", dependsOn = setOf(StageId("a")), result = StageResult.Retry, log = log)
            val c = RecordingStage("c", dependsOn = setOf(StageId("b")), log = log)

            val outcome = ExtractionPipeline(setOf(a, b, c)).run(context(), ExecutionTier.TIER_1)

            assertThat(outcome).isEqualTo(PipelineOutcome.NeedsRetry(StageId("b")))
            assertThat(log).doesNotContain("c")
        }

    @Test
    fun `failed stage does not abort the pipeline`() =
        runTest {
            val log = mutableListOf<String>()
            val a = RecordingStage("a", result = StageResult.Failed("boom"), log = log)
            val b = RecordingStage("b", dependsOn = setOf(StageId("a")), log = log)

            val outcome = ExtractionPipeline(setOf(a, b)).run(context(), ExecutionTier.TIER_1)

            assertThat(outcome).isEqualTo(PipelineOutcome.Complete)
            assertThat(log).containsExactly("a", "b").inOrder()
        }

    @Test
    fun `only the requested tier runs`() =
        runTest {
            val log = mutableListOf<String>()
            val t1 = RecordingStage("t1", tier = ExecutionTier.TIER_1, log = log)
            val t2 = RecordingStage("t2", tier = ExecutionTier.TIER_2, log = log)

            ExtractionPipeline(setOf(t1, t2)).run(context(), ExecutionTier.TIER_1)

            assertThat(log).containsExactly("t1")
        }
}
