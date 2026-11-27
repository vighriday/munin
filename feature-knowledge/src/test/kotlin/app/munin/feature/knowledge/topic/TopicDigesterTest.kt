package app.munin.feature.knowledge.topic

import app.munin.core.ai.inference.TopicDigest
import app.munin.core.ai.inference.TopicPoint
import app.munin.core.model.Asserted
import app.munin.core.model.Confidence
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SignalState
import app.munin.core.model.SourceApp
import app.munin.core.routing.AiEngine
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

/** "What you've learned" is only ever made of points that cite the memories it was given. */
class TopicDigesterTest {
    private val memories = listOf(memory("m1", "Rest the dough for an hour."), memory("m2", "Salt the water well."))

    @Test
    fun `with no model, each reel's own takeaway is a point cited to that reel`() =
        runTest {
            val learned = TopicDigester(rulesOnlyRunner).learned("pasta", memories)!!

            assertThat(learned.points.map { it.text })
                .containsExactly("Rest the dough for an hour.", "Salt the water well.")
                .inOrder()
            assertThat(learned.points.map { it.sourceIds }).containsExactly(listOf("m1"), listOf("m2")).inOrder()
            assertThat(learned.source.engine).isEqualTo(AiEngine.RULES)
        }

    @Test
    fun `a model's points are kept only when every citation is a given memory`() =
        runTest {
            val answer =
                TopicDigest(
                    listOf(
                        TopicPoint("Fresh pasta needs resting.", listOf("m1")),
                        TopicPoint("Invented claim.", listOf("m9")),
                        TopicPoint("Uncited claim.", emptyList()),
                    ),
                )
            val learned = TopicDigester(ScriptedRunner(answer)).learned("pasta", memories)!!

            assertThat(learned.points).containsExactly(LearnedPoint("Fresh pasta needs resting.", listOf("m1")))
            assertThat(learned.source.engine).isEqualTo(AiEngine.GEMMA)
        }

    @Test
    fun `a model whose every point is unsupported is replaced by the rules`() =
        runTest {
            val answer = TopicDigest(listOf(TopicPoint("Invented claim.", listOf("m9"))))
            val learned = TopicDigester(ScriptedRunner(answer)).learned("pasta", memories)!!

            assertThat(learned.source.engine).isEqualTo(AiEngine.RULES)
            assertThat(learned.points.flatMap { it.sourceIds }).containsExactly("m1", "m2")
        }

    @Test
    fun `memories with nothing to learn from give no digest`() =
        runTest {
            assertThat(TopicDigester(rulesOnlyRunner).learned("pasta", listOf(memory("m3", null)))).isNull()
        }

    private fun memory(
        id: String,
        summary: String?,
    ) = MemoryObject(
        id = MemoryId(id),
        sourceApp = SourceApp.INSTAGRAM_REELS,
        capturedAt = Instant.ofEpochMilli(0),
        summary =
            summary?.let {
                Asserted(
                    value = it,
                    confidence = Confidence(0.9f),
                    signalState = SignalState.OK,
                    provenance =
                        Provenance(
                            modality = Modality.CAPTION,
                            modelId = null,
                            runnerTier = RunnerTier.ON_DEVICE_HIGH,
                            evidenceSpan = null,
                            extractorVersion = "tier1@1",
                            capturedAt = Instant.EPOCH,
                        ),
                )
            },
    )
}
