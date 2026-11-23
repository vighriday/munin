package app.munin.core.ai.inference

import app.munin.core.ai.firebase.AiRemoteValues
import app.munin.core.routing.EngineAvailability
import app.munin.core.routing.LedgerOutcome
import app.munin.core.routing.PrivacyMode
import app.munin.core.routing.ReasonCode
import app.munin.core.routing.Route
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class HybridLedgerTest : HybridInferenceFixture() {
    @Test
    fun `a request's row is stored before it leaves`() =
        runTest {
            handles.script(ModelMode.PREFER_IN_CLOUD, Step.Cloud(Translation("hi", "Make dal", null)))

            inference().run(translate())

            val call = handles.calls.single()
            assertThat(call.rowsAtSend).isEqualTo(1)
            assertThat(call.openRowsAtSend).isEqualTo(1)
            val row = ledger.rows.single()
            assertThat(row.entry.outcome).isEqualTo(LedgerOutcome.REQUESTED)
            assertThat(row.entry.sent?.text).contains("दाल तड़का")
        }

    @Test
    fun `if the row can't be stored a cloud-only request isn't made`() =
        runTest {
            ledger.refuse = true

            val outcome = inference().run(suggestedChat())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(handles.calls).isEmpty()
            assertThat(budget.left()).isEqualTo(AiRemoteValues.DEFAULTS.dailyBudget)
        }

    @Test
    fun `if the row can't be stored public text may still run on the device`() =
        runTest {
            ledger.refuse = true
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device(SUMMARY))

            val outcome = inference().run(caption())

            assertThat(outcome.valueOrNull).isEqualTo(SUMMARY)
            assertThat(handles.calls.single().mode).isEqualTo(ModelMode.ONLY_ON_DEVICE)
            assertThat(budget.left()).isEqualTo(AiRemoteValues.DEFAULTS.dailyBudget)
        }

    @Test
    fun `each repair turn that could leave has its own row`() =
        runTest {
            val translated = Translation("hi", "Make dal", null)
            handles.script(ModelMode.PREFER_IN_CLOUD, Step.Cloud(null, text = "oops"), Step.Cloud(translated))

            inference().run(translate())

            assertThat(ledger.rows).hasSize(2)
            assertThat(ledger.rows[0].finish?.outcome).isEqualTo(LedgerOutcome.FAILED)
            assertThat(ledger.rows[1].finish?.outcome).isEqualTo(LedgerOutcome.SERVED)
            assertThat(ledger.rows[1].payload).contains("could not be used")
            assertThat(budget.left()).isEqualTo(AiRemoteValues.DEFAULTS.dailyBudget - 2)
        }

    @Test
    fun `a spent budget keeps public text off the cloud`() =
        runTest {
            settings.values = AiRemoteValues.DEFAULTS.copy(dailyBudget = 1)
            handles.script(ModelMode.ONLY_IN_CLOUD, Step.Cloud("Use tofu."))
            device.state = device.state.copy(nano = EngineAvailability.ABSENT)
            val inference = inference()

            inference.run(suggestedChat())
            val second = inference.run(suggestedChat())

            assertThat(second).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(second.receipt.reasons).contains(ReasonCode.CLOUD_UNAVAILABLE)
            assertThat(handles.calls).hasSize(1)
        }

    @Test
    fun `a budget spent after routing still stops the request`() =
        runTest {
            settings.values = AiRemoteValues.DEFAULTS.copy(dailyBudget = 1)
            handles.beforeCloudOpens = { budget.tryReserve() }

            val outcome = inference().run(suggestedChat())

            assertThat(outcome.receipt.route).isEqualTo(Route.ONLY_IN_CLOUD)
            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(handles.calls).isEmpty()
            assertThat(ledger.rows.none { it.entry.leftDevice }).isTrue()
            assertThat(outcome.receipt.sentToCloud).isFalse()
        }

    @Test
    fun `a budget spent after routing leaves public text to the device`() =
        runTest {
            settings.values = AiRemoteValues.DEFAULTS.copy(dailyBudget = 1)
            handles.beforeCloudOpens = { budget.tryReserve() }
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device(SUMMARY))

            val outcome = inference().run(caption())

            assertThat(outcome.valueOrNull).isEqualTo(SUMMARY)
            assertThat(handles.calls.single().mode).isEqualTo(ModelMode.ONLY_ON_DEVICE)
            assertThat(outcome.receipt.sentToCloud).isFalse()
        }

    @Test
    fun `switching to sealed after routing stops the request`() =
        runTest {
            handles.beforeCloudOpens = {
                settings.privacyMode = PrivacyMode.SEALED
                handles.cloudFailsToOpen = true
            }
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device(Translation("hi", "Make dal", null)))

            val outcome = inference().run(translate())

            assertThat(handles.calls.single().mode).isEqualTo(ModelMode.ONLY_ON_DEVICE)
            assertThat(outcome.receipt.sentToCloud).isFalse()
            assertThat(ledger.rows.none { it.entry.leftDevice }).isTrue()
        }

    @Test
    fun `a failed call that stayed on the device gives its request back`() =
        runTest {
            handles.script(
                ModelMode.PREFER_ON_DEVICE,
                Step.Chunks(listOf("partial"), onDevice = true, thenFails = IllegalStateException("gpu lost")),
            )
            handles.script(ModelMode.ONLY_IN_CLOUD, Step.Chunks(listOf("whole answer"), onDevice = false))

            inference().stream(publicAnswer()) { }

            assertThat(budget.left()).isEqualTo(AiRemoteValues.DEFAULTS.dailyBudget - 1)
            assertThat(ledger.rows.first().leftDevice).isFalse()
            assertThat(ledger.rows.first().payload).isNull()
        }
}
