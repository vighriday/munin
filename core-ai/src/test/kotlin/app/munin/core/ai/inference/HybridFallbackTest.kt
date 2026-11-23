package app.munin.core.ai.inference

import app.munin.core.ai.firebase.AiRemoteValues
import app.munin.core.routing.AiEngine
import app.munin.core.routing.EngineAvailability
import app.munin.core.routing.LedgerOutcome
import app.munin.core.routing.ReasonCode
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class HybridFallbackTest : HybridInferenceFixture() {
    @Test
    fun `an invalid reply gets one repair turn on the same model`() =
        runTest {
            handles.script(
                ModelMode.ONLY_ON_DEVICE,
                Step.Device(null, text = "not json at all"),
                Step.Device(SUMMARY),
            )
            val request =
                InferenceRequest(
                    definition = AiTasks.reelSummary,
                    vars = mapOf("caption" to PrivateText.of(ENGLISH_CAPTION)),
                    fallback = { RULES_SUMMARY },
                )

            val outcome = inference().run(request)

            assertThat(outcome.valueOrNull).isEqualTo(SUMMARY)
            assertThat(handles.calls).hasSize(2)
            assertThat(handles.calls[1].user).contains("could not be used")
            assertThat(handles.calls[1].user).contains("not json at all")
            assertThat(handles.calls[1].user).contains("\"summary\"")
            assertThat(ledger.rows).hasSize(1)
        }

    @Test
    fun `a reply that breaks a task's rule is repaired too`() =
        runTest {
            val badQuiz = QuizItem("Which spice?", listOf("cumin", "cumin", "salt", "sugar"), 0)
            val goodQuiz = QuizItem("Which spice?", listOf("cumin", "mustard", "salt", "sugar"), 0)
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device(badQuiz), Step.Device(goodQuiz))
            val request =
                InferenceRequest(
                    definition = AiTasks.quiz,
                    vars = mapOf("source" to PrivateText.of("@chef"), "fact" to PrivateText.of("uses cumin")),
                    fallback = { goodQuiz.copy(question = "rules") },
                )

            val outcome = inference().run(request)

            assertThat(outcome.valueOrNull).isEqualTo(goodQuiz)
            assertThat(handles.calls[1].user).contains("4 different")
        }

    @Test
    fun `after a failed repair on private data the rules answer and nothing leaves`() =
        runTest {
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device(null), Step.Device(null))

            val outcome = inference().run(plan("that dal recipe"))

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(outcome.valueOrNull).isEqualTo(PLAN)
            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.RULES)
            assertThat(outcome.receipt.reasons).contains(ReasonCode.RULES_NO_MODEL)
            assertThat(handles.calls).hasSize(2)
            assertThat(handles.opened.toSet()).containsExactly(ModelMode.ONLY_ON_DEVICE)
            assertThat(ledger.rows.single().entry.leftDevice).isFalse()
        }

    @Test
    fun `an unusable on-device answer to public text moves to the cloud and says why`() =
        runTest {
            handles.script(ModelMode.PREFER_ON_DEVICE, Step.Device(null), Step.Device(null))
            handles.script(ModelMode.ONLY_IN_CLOUD, Step.Cloud(SUMMARY))

            val outcome = inference().run(caption())

            assertThat(outcome.valueOrNull).isEqualTo(SUMMARY)
            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.CLOUD)
            assertThat(outcome.receipt.inferenceMode).isEqualTo("ONLY_IN_CLOUD")
            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.CLOUD_ON_DEVICE_FAILED)
            assertThat(ledger.rows.map { it.leftDevice }).containsExactly(false, false, true).inOrder()
            assertThat(budget.left()).isEqualTo(AiRemoteValues.DEFAULTS.dailyBudget - 1)
        }

    @Test
    fun `it doesn't retry the cloud when the sdk's own fallback already failed there`() =
        runTest {
            handles.script(ModelMode.PREFER_ON_DEVICE, Step.Fails())

            val outcome = inference().run(caption())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(handles.opened).containsExactly(ModelMode.PREFER_ON_DEVICE)
            // The SDK may have reached the cloud, so the attempt stays on the record.
            assertThat(ledger.rows.first().leftDevice).isTrue()
            assertThat(ledger.rows.first().finish?.outcome).isEqualTo(LedgerOutcome.FAILED)
            assertThat(outcome.receipt.sentToCloud).isTrue()
        }

    @Test
    fun `an on-device failure on private text never moves to the cloud`() =
        runTest {
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Fails())

            val outcome = inference().run(answer())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(handles.opened).containsExactly(ModelMode.ONLY_ON_DEVICE)
            assertThat(ledger.rows.none { it.entry.leftDevice }).isTrue()
        }

    @Test
    fun `a prefer in cloud error falls to the device for this public text`() =
        runTest {
            val translated = Translation("hi", "Make dal", null)
            handles.script(ModelMode.PREFER_IN_CLOUD, Step.Fails())
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device(translated))

            val outcome = inference().run(translate())

            assertThat(outcome.valueOrNull).isEqualTo(translated)
            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.NANO)
            assertThat(outcome.receipt.inferenceMode).isEqualTo("ONLY_ON_DEVICE")
            // The attempt is on the record even though it failed: the data may have left.
            assertThat(outcome.receipt.sentToCloud).isTrue()
            assertThat(ledger.rows).hasSize(2)
            assertThat(ledger.rows[0].leftDevice).isTrue()
            assertThat(ledger.rows[0].finish?.outcome).isEqualTo(LedgerOutcome.FAILED)
            assertThat(ledger.rows[1].entry.leftDevice).isFalse()
        }

    @Test
    fun `a prefer in cloud answer that can't be repaired goes to the rules`() =
        runTest {
            handles.script(ModelMode.PREFER_IN_CLOUD, Step.Cloud(null), Step.Cloud(null))

            val outcome = inference().run(translate())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(handles.opened).containsExactly(ModelMode.PREFER_IN_CLOUD)
        }

    @Test
    fun `a cloud that can't start leaves public text to the device`() =
        runTest {
            handles.cloudFailsToOpen = true
            val translated = Translation("hi", "Make dal", null)
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device(translated))

            val outcome = inference().run(translate())

            assertThat(outcome.valueOrNull).isEqualTo(translated)
            assertThat(ledger.rows.single().entry.leftDevice).isFalse()
        }

    @Test
    fun `a cloud that can't start and no device model gives the rules`() =
        runTest {
            handles.cloudFailsToOpen = true
            device.state = device.state.copy(nano = EngineAvailability.ABSENT)

            val outcome = inference().run(suggestedChat())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(handles.calls).isEmpty()
        }

    @Test
    fun `when the device and the cloud both fail, the rules answer and the attempt is recorded`() =
        runTest {
            handles.script(ModelMode.PREFER_IN_CLOUD, Step.Fails())
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Fails())

            val outcome = inference().run(translate())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(outcome.receipt.sentToCloud).isTrue()
            assertThat(ledger.rows.first().leftDevice).isTrue()
            assertThat(ledger.rows.last().entry.engine).isEqualTo(AiEngine.RULES)
        }

    @Test
    fun `a sdk that won't start on the device still gives the rules`() =
        runTest {
            handles.onDeviceFailsToOpen = true

            val outcome = inference().run(answer())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
        }

    @Test
    fun `a call with no reply within its deadline falls back`() =
        runTest {
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Hangs)

            val outcome = inference().run(answer())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(currentTime).isEqualTo(ModelMode.ONLY_ON_DEVICE.deadlineMs)
        }

    @Test
    fun `cancelling a call ends it, keeps its row as sent and never runs the fallback`() =
        runTest {
            handles.script(ModelMode.PREFER_IN_CLOUD, Step.Hangs)
            var fallbackRan = false
            val request =
                InferenceRequest(
                    definition = AiTasks.translate,
                    vars = mapOf("caption" to PublicText("दाल तड़का बनाने का आसान तरीका")),
                    fallback = {
                        fallbackRan = true
                        Translation("hi", "", null)
                    },
                )
            val inference = inference()

            val job = launch(UnconfinedTestDispatcher(testScheduler)) { inference.run(request) }
            assertThat(handles.calls).hasSize(1)
            job.cancelAndJoin()

            assertThat(job.isCancelled).isTrue()
            assertThat(fallbackRan).isFalse()
            val row = ledger.rows.single()
            assertThat(row.finish?.outcome).isEqualTo(LedgerOutcome.FAILED)
            assertThat(row.leftDevice).isTrue()
            assertThat(row.payload).isNotNull()
        }

    @Test
    fun `cancellation the sdk wrapped is still cancellation`() =
        runTest {
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.CancelledAndWrapped)
            var fallbackRan = false
            val request =
                InferenceRequest(
                    definition = AiTasks.answer,
                    vars = mapOf("question" to PrivateText.of("that recipe"), "memories" to PrivateText.of("[1] Dal")),
                    fallback = {
                        fallbackRan = true
                        "rules"
                    },
                )
            val inference = inference()
            var thrown: Throwable? = null

            val job =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    try {
                        inference.run(request)
                    } catch (e: CancellationException) {
                        thrown = e
                        throw e
                    }
                }
            job.join()

            assertThat(thrown).isInstanceOf(CancellationException::class.java)
            assertThat(fallbackRan).isFalse()
            assertThat(ledger.rows).isEmpty()
        }

    @Test
    fun `a wrapped cancellation is unwrapped and rethrown, with no fallback`() =
        runTest {
            handles.script(
                ModelMode.ONLY_ON_DEVICE,
                Step.Fails(IllegalStateException("wrapped", CancellationException("stopped"))),
            )

            val thrown = runCatching { inference().run(answer()) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(CancellationException::class.java)
            assertThat(ledger.rows).isEmpty()
        }

    @Test
    fun `an engine's own deadline, wrapped by the sdk, is a failed call`() =
        runTest {
            val deadline = runCatching { withTimeout(1) { delay(2) } }.exceptionOrNull()
            assertThat(deadline).isInstanceOf(TimeoutCancellationException::class.java)
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Fails(IllegalStateException("wrapped", deadline)))

            val outcome = inference().run(answer())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
        }
}
