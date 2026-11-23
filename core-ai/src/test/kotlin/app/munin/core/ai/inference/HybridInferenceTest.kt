package app.munin.core.ai.inference

import app.munin.core.ai.firebase.AiRemoteValues
import app.munin.core.ai.ondevice.EngineKind
import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiTask
import app.munin.core.routing.GeminiNanoModel
import app.munin.core.routing.LedgerOutcome
import app.munin.core.routing.ReasonCode
import app.munin.core.routing.Route
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class HybridInferenceTest : HybridInferenceFixture() {
    @Test
    fun `prefer on device answers here, clears the row and spends no budget`() =
        runTest {
            handles.script(ModelMode.PREFER_ON_DEVICE, Step.Device(SUMMARY))

            val outcome = inference().run(caption())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Model::class.java)
            assertThat(outcome.valueOrNull).isEqualTo(SUMMARY)
            assertThat(outcome.receipt.route).isEqualTo(Route.PREFER_ON_DEVICE)
            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.NANO)
            assertThat(outcome.receipt.modelId).isEqualTo(NANO_4_FULL)
            assertThat(outcome.receipt.inferenceMode).isEqualTo("PREFER_ON_DEVICE")
            assertThat(outcome.receipt.sentToCloud).isFalse()
            val row = ledger.rows.single()
            assertThat(row.finish?.outcome).isEqualTo(LedgerOutcome.SERVED)
            assertThat(row.finish?.engine).isEqualTo(AiEngine.NANO)
            assertThat(row.finish?.modelId).isEqualTo(NANO_4_FULL)
            assertThat(row.leftDevice).isFalse()
            assertThat(row.payload).isNull()
            assertThat(budget.left()).isEqualTo(AiRemoteValues.DEFAULTS.dailyBudget)
        }

    @Test
    fun `private text runs only on the device, with no cloud handle opened`() =
        runTest {
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device("From [1]."))

            val outcome = inference().run(answer())

            assertThat(outcome.valueOrNull).isEqualTo("From [1].")
            assertThat(outcome.receipt.route).isEqualTo(Route.ON_DEVICE_ONLY)
            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.STAYED_PRIVATE_DATA)
            assertThat(handles.opened).containsExactly(ModelMode.ONLY_ON_DEVICE)
            val row = ledger.rows.single()
            assertThat(row.entry.outcome).isEqualTo(LedgerOutcome.SERVED)
            assertThat(row.entry.engine).isEqualTo(AiEngine.NANO)
            assertThat(row.entry.modelId).isEqualTo(NANO_4_FULL)
            assertThat(row.entry.leftDevice).isFalse()
            assertThat(row.entry.sent).isNull()
        }

    @Test
    fun `prefer in cloud sends a translation and keeps the exact payload`() =
        runTest {
            val translated = Translation("hi", "An easy way to make dal", null)
            handles.script(ModelMode.PREFER_IN_CLOUD, Step.Cloud(translated))

            val outcome = inference().run(translate())

            assertThat(outcome.valueOrNull).isEqualTo(translated)
            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.CLOUD)
            assertThat(outcome.receipt.modelId).isEqualTo(FakeHandles.CLOUD_NAME)
            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.CLOUD_TRANSLATION)
            assertThat(outcome.receipt.sentToCloud).isTrue()
            val row = ledger.rows.single()
            assertThat(row.leftDevice).isTrue()
            assertThat(row.entry.destination).isEqualTo("firebasevertexai.googleapis.com")
            assertThat(row.payload).contains("दाल तड़का")
            assertThat(row.payload).contains(realTaskSpecs[AiTask.TRANSLATE].system)
            assertThat(row.finish?.engine).isEqualTo(AiEngine.CLOUD)
            assertThat(budget.left()).isEqualTo(AiRemoteValues.DEFAULTS.dailyBudget - 1)
        }

    @Test
    fun `prefer in cloud served by the device while offline clears the row`() =
        runTest {
            val translated = Translation("hi", "Make dal", null)
            handles.script(
                ModelMode.PREFER_IN_CLOUD,
                Step.Device(translated, kind = EngineKind.GEMMA_LITERTLM, modelId = "gemma-4-e2b-litertlm"),
            )

            val outcome = inference().run(translate())

            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.GEMMA)
            assertThat(outcome.receipt.modelId).isEqualTo("gemma-4-e2b-litertlm")
            assertThat(ledger.rows.single().leftDevice).isFalse()
            assertThat(budget.left()).isEqualTo(AiRemoteValues.DEFAULTS.dailyBudget)
        }

    @Test
    fun `only in cloud serves a suggested card question`() =
        runTest {
            handles.script(ModelMode.ONLY_IN_CLOUD, Step.Cloud("Use tofu."))

            val outcome = inference().run(suggestedChat())

            assertThat(outcome.valueOrNull).isEqualTo("Use tofu.")
            assertThat(outcome.receipt.route).isEqualTo(Route.ONLY_IN_CLOUD)
            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.CLOUD_CHAT)
            assertThat(handles.opened).containsExactly(ModelMode.ONLY_IN_CLOUD)
        }

    @Test
    fun `when prefer on device is answered by the cloud the trace gives the reason`() =
        runTest {
            handles.script(ModelMode.PREFER_ON_DEVICE, Step.DeviceFailsThenCloud(SUMMARY))

            val outcome = inference().run(caption())

            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.CLOUD)
            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.CLOUD_ON_DEVICE_FAILED)
            assertThat(ledger.rows.single().finish?.reasons).containsExactly(ReasonCode.CLOUD_ON_DEVICE_FAILED)
            assertThat(ledger.rows.single().leftDevice).isTrue()
        }

    @Test
    fun `when no engine could try, the cloud answer says there was no model`() =
        runTest {
            handles.script(ModelMode.PREFER_ON_DEVICE, Step.Cloud(SUMMARY))

            val outcome = inference().run(caption())

            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.CLOUD_NO_ON_DEVICE_MODEL)
        }

    @Test
    fun `preview names the route and runs nothing`() =
        runTest {
            val decision = inference().preview(translate())

            assertThat(decision.route).isEqualTo(Route.PREFER_IN_CLOUD)
            assertThat(handles.calls).isEmpty()
            assertThat(ledger.rows).isEmpty()
        }

    @Test
    fun `an older nano is recorded as what it is`() =
        runTest {
            handles.script(
                ModelMode.ONLY_ON_DEVICE,
                Step.Device("From [1].", kind = EngineKind.NANO_STABLE, modelId = "gemini-nano:nano-v3"),
            )

            val outcome = inference().run(answer())

            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.NANO)
            assertThat(GeminiNanoModel.displayName(outcome.receipt.modelId)).isEqualTo("Gemini Nano 3")
            assertThat(ledger.rows.single().entry.modelId).isEqualTo("gemini-nano:nano-v3")
        }

    @Test
    fun `a preview request a stable model served is not recorded as nano 4`() =
        runTest {
            handles.script(
                ModelMode.PREFER_ON_DEVICE,
                Step.Device(SUMMARY, kind = EngineKind.NANO_PREVIEW_FULL, modelId = "gemini-nano:nano-v3"),
            )

            val outcome = inference().run(caption())

            assertThat(GeminiNanoModel.version(outcome.receipt.modelId)).isEqualTo(3)
            assertThat(ledger.rows.single().finish?.modelId).isEqualTo("gemini-nano:nano-v3")
        }

    @Test
    fun `a nano that can't be named is recorded as plain gemini nano`() =
        runTest {
            handles.script(
                ModelMode.ONLY_ON_DEVICE,
                Step.Device("From [1].", modelId = GeminiNanoModel.UNIDENTIFIED_ID),
            )

            val outcome = inference().run(answer())

            assertThat(GeminiNanoModel.displayName(outcome.receipt.modelId)).isEqualTo("Gemini Nano")
        }

    @Test
    fun `gemma is recorded as gemma`() =
        runTest {
            handles.script(
                ModelMode.ONLY_ON_DEVICE,
                Step.Device("From [1].", kind = EngineKind.GEMMA_LITERTLM, modelId = "gemma-4-e4b-litertlm"),
            )

            val outcome = inference().run(answer())

            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.GEMMA)
            assertThat(outcome.receipt.modelId).isEqualTo("gemma-4-e4b-litertlm")
        }
}
