package app.munin.core.ai.inference

import app.munin.core.model.CardKind
import app.munin.core.routing.AiEngine
import app.munin.core.routing.ReasonCode
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class HybridStreamingTest : HybridInferenceFixture() {
    @Test
    fun `an on-device answer streams as a growing text`() =
        runTest {
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Chunks(listOf("From ", "memory ", "one [1]."), true))
            val seen = mutableListOf<String>()

            val outcome = inference().stream(answer()) { seen += it }

            assertThat(seen).containsExactly("From ", "From memory ", "From memory one [1].").inOrder()
            assertThat(outcome.valueOrNull).isEqualTo("From memory one [1].")
            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.NANO)
            assertThat(outcome.receipt.modelId).isEqualTo(NANO_4_FULL)
        }

    @Test
    fun `a cloud answer streams and is recorded`() =
        runTest {
            handles.script(ModelMode.ONLY_IN_CLOUD, Step.Chunks(listOf("Use ", "tofu."), onDevice = false))
            val seen = mutableListOf<String>()

            val outcome = inference().stream(suggestedChat()) { seen += it }

            assertThat(seen).containsExactly("Use ", "Use tofu.").inOrder()
            assertThat(outcome.valueOrNull).isEqualTo("Use tofu.")
            assertThat(ledger.rows.single().leftDevice).isTrue()
        }

    @Test
    fun `a stream that fails after on-device text restarts in the cloud for public data`() =
        runTest {
            handles.script(
                ModelMode.PREFER_ON_DEVICE,
                Step.Chunks(listOf("half an"), onDevice = true, thenFails = IllegalStateException("gpu lost")),
            )
            handles.script(ModelMode.ONLY_IN_CLOUD, Step.Chunks(listOf("Whole ", "answer."), onDevice = false))
            val seen = mutableListOf<String>()

            val outcome = inference().stream(publicAnswer()) { seen += it }

            assertThat(seen).containsExactly("half an", "Whole ", "Whole answer.").inOrder()
            assertThat(outcome.valueOrNull).isEqualTo("Whole answer.")
            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.CLOUD_ON_DEVICE_FAILED)
        }

    @Test
    fun `a stream that fails on private text falls to the rules and stays here`() =
        runTest {
            handles.script(
                ModelMode.ONLY_ON_DEVICE,
                Step.Chunks(listOf("half"), onDevice = true, thenFails = IllegalStateException("gpu lost")),
            )

            val outcome = inference().stream(answer()) { }

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(handles.opened).containsExactly(ModelMode.ONLY_ON_DEVICE)
        }

    @Test
    fun `an empty stream is a failed call, with no repair turn`() =
        runTest {
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Chunks(emptyList(), onDevice = true))

            val outcome = inference().stream(answer()) { }

            assertThat(outcome.valueOrNull).isEqualTo("rules answer")
            assertThat(handles.calls).hasSize(1)
        }

    @Test
    fun `a failure in the caller's callback is the caller's, not a model failure`() =
        runTest {
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Chunks(listOf("text"), onDevice = true))

            val thrown =
                runCatching {
                    inference().stream(answer()) { throw IllegalArgumentException("the screen went away") }
                }.exceptionOrNull()

            assertThat(generateSequence(thrown) { it.cause }.map { it.message }.toList())
                .contains("the screen went away")
            assertThat(ledger.rows).isEmpty()
        }

    @Test
    fun `a card built on the device carries its fields through`() =
        runTest {
            val draft =
                CardDraft(
                    kind = CardKind.RECIPE,
                    title = "Dal tadka",
                    ingredients = listOf("1 cup dal"),
                    steps = listOf("Boil"),
                    items = emptyList(),
                    places = emptyList(),
                    confidence = 0.8,
                )
            handles.script(ModelMode.PREFER_ON_DEVICE, Step.Device(draft))
            val request =
                InferenceRequest(
                    definition = AiTasks.cardExtract,
                    vars = mapOf("creator" to PublicText("@chef"), "caption" to PublicText(ENGLISH_CAPTION)),
                    fallback = { draft.copy(title = "rules") },
                )

            val outcome = inference().run(request)

            assertThat(outcome.valueOrNull).isEqualTo(draft)
            assertThat(handles.calls.single().user).contains("Creator: @chef")
        }
}
