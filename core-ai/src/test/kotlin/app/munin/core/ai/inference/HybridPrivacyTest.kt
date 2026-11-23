package app.munin.core.ai.inference

import app.munin.core.model.SensitivityCategory
import app.munin.core.model.SensitivityLevel
import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiTask
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.LedgerOutcome
import app.munin.core.routing.PrivacyMode
import app.munin.core.routing.ReasonCode
import app.munin.core.routing.Route
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class HybridPrivacyTest : HybridInferenceFixture() {
    @Test
    fun `with no on-device model private text never reaches a model`() =
        runTest {
            noOnDeviceModel()

            val outcome = inference().run(answer())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(outcome.valueOrNull).isEqualTo("rules answer")
            assertThat(outcome.receipt.engine).isEqualTo(AiEngine.RULES)
            assertThat(handles.opened).isEmpty()
            assertThat(ledger.rows.single().entry.leftDevice).isFalse()
        }

    @Test
    fun `a health caption stays on the device even in boost`() =
        runTest {
            settings.privacyMode = PrivacyMode.BOOST
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device(SUMMARY))

            val outcome = inference().run(caption("Managing diabetes with a low GI breakfast"))

            assertThat(outcome.receipt.route).isEqualTo(Route.ON_DEVICE_ONLY)
            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.STAYED_SENSITIVE)
            assertThat(handles.opened).containsExactly(ModelMode.ONLY_ON_DEVICE)
        }

    @Test
    fun `a stored sensitivity wins over clean-looking text`() =
        runTest {
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device(SUMMARY))

            val outcome = inference().run(caption(stored = SensitivityLevel.SENSITIVE))

            assertThat(outcome.receipt.route).isEqualTo(Route.ON_DEVICE_ONLY)
            assertThat(handles.opened).containsExactly(ModelMode.ONLY_ON_DEVICE)
        }

    @Test
    fun `anything about a child is refused and never processed`() =
        runTest {
            var fallbackRan = false

            val outcome =
                inference().run(
                    caption("what helps my daughter sleep") {
                        fallbackRan = true
                        RULES_SUMMARY
                    },
                )

            assertThat(outcome).isInstanceOf(InferenceOutcome.Refused::class.java)
            assertThat(outcome.valueOrNull).isNull()
            assertThat(outcome.receipt.engine).isNull()
            assertThat(fallbackRan).isFalse()
            assertThat(handles.opened).isEmpty()
            assertThat(ledger.rows.single().entry.outcome).isEqualTo(LedgerOutcome.REFUSED)
        }

    @Test
    fun `sealed mode sends nothing, even for public text with no model`() =
        runTest {
            settings.privacyMode = PrivacyMode.SEALED
            noOnDeviceModel()

            val outcome = inference().run(caption())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(outcome.receipt.reasons).contains(ReasonCode.STAYED_SEALED)
            assertThat(handles.opened).isEmpty()
        }

    @Test
    fun `sealed mode still calls firebase ai logic on the device`() =
        runTest {
            settings.privacyMode = PrivacyMode.SEALED
            handles.script(ModelMode.ONLY_ON_DEVICE, Step.Device(SUMMARY))

            val outcome = inference().run(caption())

            assertThat(outcome.receipt.route).isEqualTo(Route.ON_DEVICE_ONLY)
            assertThat(outcome.receipt.inferenceMode).isEqualTo("ONLY_ON_DEVICE")
            assertThat(handles.opened).containsExactly(ModelMode.ONLY_ON_DEVICE)
        }

    @Test
    fun `background work with no model waits for the foreground`() =
        runTest {
            device.state = device.state.copy(foreground = false, metered = true)

            val outcome = inference().run(caption())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Deferred::class.java)
            assertThat(outcome.valueOrNull).isEqualTo(RULES_SUMMARY)
            assertThat(ledger.rows.single().entry.outcome).isEqualTo(LedgerOutcome.DEFERRED)
            assertThat(handles.opened).isEmpty()
        }

    @Test
    fun `in balanced, totals stay on the device`() =
        runTest {
            noOnDeviceModel()

            val outcome = inference().run(narrative())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(handles.opened).isEmpty()
        }

    @Test
    fun `in boost with no model, only the minimized totals are sent`() =
        runTest {
            settings.privacyMode = PrivacyMode.BOOST
            noOnDeviceModel()
            handles.script(ModelMode.ONLY_IN_CLOUD, Step.Cloud("A week of recipes."))

            val outcome = inference().run(narrative())

            assertThat(outcome.valueOrNull).isEqualTo("A week of recipes.")
            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.CLOUD_MINIMIZED_BOOST)
            val sent = handles.calls.single().user
            assertThat(sent).contains("recipes: 4")
            assertThat(sent).doesNotContain("secret item title")
            assertThat(ledger.rows.single().payload).doesNotContain("secret item title")
            assertThat(ledger.rows.single().entry.origin).isEqualTo(DataOrigin.USER_AGGREGATE)
        }

    @Test
    fun `a minimizable private task sends only the question`() =
        runTest {
            settings.privacyMode = PrivacyMode.BOOST
            noOnDeviceModel()
            handles.script(ModelMode.ONLY_IN_CLOUD, Step.Cloud(PLAN))

            val outcome = inference().run(plan("What was that dal recipe you can make?"))

            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.CLOUD_MINIMIZED_BOOST)
            assertThat(handles.calls.single().user).contains("that dal recipe")
        }

    @Test
    fun `a private task with no minimized form is never sent`() =
        runTest {
            settings.privacyMode = PrivacyMode.BOOST
            noOnDeviceModel()

            val outcome = inference().run(answer())

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(handles.calls).isEmpty()
        }

    @Test
    fun `a minimizable task whose caller gave no minimized form is not sent`() =
        runTest {
            settings.privacyMode = PrivacyMode.BOOST
            noOnDeviceModel()
            val request =
                InferenceRequest(
                    definition = AiTasks.mirrorNarrative,
                    vars = mapOf("totals" to PrivateText.aggregate("recipes: 4")),
                    fallback = { "rules narrative" },
                )

            val outcome = inference().run(request)

            assertThat(outcome.valueOrNull).isEqualTo("rules narrative")
            assertThat(handles.calls).isEmpty()
            assertThat(ledger.rows.none { it.entry.leftDevice }).isTrue()
        }

    @Test
    fun `a question in a language the lexicons can't read stays here even in boost`() =
        runTest {
            settings.privacyMode = PrivacyMode.BOOST
            noOnDeviceModel()

            val outcome = inference().run(plan("Ich habe Krebs, was soll ich essen?"))

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(outcome.receipt.reasons).contains(ReasonCode.STAYED_UNKNOWN_SENSITIVITY)
            assertThat(handles.calls).isEmpty()
        }

    @Test
    fun `english card text doesn't vouch for a question in another language`() =
        runTest {
            settings.privacyMode = PrivacyMode.BOOST
            noOnDeviceModel()
            val question = PrivateText.of("Ich habe Krebs, darf ich das essen?")
            val card = PublicText("The dal with cumin and garlic that you can make in a pot")
            val request =
                InferenceRequest(
                    definition = AiTasks.cardChat,
                    vars = mapOf("card" to card, "history" to PublicText("(none)"), "question" to question),
                    minimized =
                        mapOf(
                            "card" to MinimizedText.cardFields(card),
                            "history" to MinimizedText.noHistory(),
                            "question" to MinimizedText.question(question),
                        ),
                    fallback = { "rules" },
                )

            val outcome = inference().run(request)

            assertThat(outcome.valueOrNull).isEqualTo("rules")
            assertThat(handles.calls).isEmpty()
        }

    @Test
    fun `text the lexicons can't read is screened here before it may go`() =
        runTest {
            handles.script(
                ModelMode.ONLY_ON_DEVICE,
                Step.Device(SensitivityVerdict(SensitivityCategory.NONE, 0.9)),
            )
            // Korean is validated for Gemini Nano, so once it is known to be safe it is on-device first.
            handles.script(ModelMode.PREFER_ON_DEVICE, Step.Device(SUMMARY))

            val outcome = inference().run(caption(KOREAN_CAPTION_WITH_LATIN))

            assertThat(handles.calls.first().mode).isEqualTo(ModelMode.ONLY_ON_DEVICE)
            assertThat(handles.calls.first().user).contains("<text>")
            assertThat(outcome).isInstanceOf(InferenceOutcome.Model::class.java)
            assertThat(outcome.receipt.route).isEqualTo(Route.PREFER_ON_DEVICE)
            assertThat(outcome.receipt.sentToCloud).isFalse()
            assertThat(ledger.rows.map { it.entry.task })
                .containsExactly(AiTask.SENSITIVITY_SCREEN, AiTask.REEL_SUMMARY)
                .inOrder()
            assertThat(ledger.rows.first().entry.leftDevice).isFalse()
            assertThat(ledger.rows.first().entry.reasons).containsExactly(ReasonCode.SCREENED_ON_DEVICE)
        }

    @Test
    fun `a sensitive verdict keeps it on the device`() =
        runTest {
            handles.script(
                ModelMode.ONLY_ON_DEVICE,
                Step.Device(SensitivityVerdict(SensitivityCategory.HEALTH, 0.9)),
                Step.Device(SUMMARY),
            )

            val outcome = inference().run(caption(KOREAN_CAPTION_WITH_LATIN))

            assertThat(outcome.receipt.route).isEqualTo(Route.ON_DEVICE_ONLY)
            assertThat(outcome.receipt.reasons).containsExactly(ReasonCode.STAYED_SENSITIVE)
            assertThat(handles.opened.toSet()).containsExactly(ModelMode.ONLY_ON_DEVICE)
        }

    @Test
    fun `a verdict about a child refuses the request`() =
        runTest {
            handles.script(
                ModelMode.ONLY_ON_DEVICE,
                Step.Device(SensitivityVerdict(SensitivityCategory.MINOR, 0.9)),
            )

            val outcome = inference().run(caption(KOREAN_CAPTION_WITH_LATIN))

            assertThat(outcome).isInstanceOf(InferenceOutcome.Refused::class.java)
            assertThat(handles.calls).hasSize(1)
        }

    @Test
    fun `a screen that fails keeps it on the device`() =
        runTest {
            handles.script(
                ModelMode.ONLY_ON_DEVICE,
                Step.Device(null, text = "no idea"),
                Step.Device(null, text = "still no idea"),
                Step.Device(SUMMARY),
            )

            val outcome = inference().run(caption(KOREAN_CAPTION_WITH_LATIN))

            assertThat(outcome.receipt.route).isEqualTo(Route.ON_DEVICE_ONLY)
            assertThat(handles.opened.toSet()).containsExactly(ModelMode.ONLY_ON_DEVICE)
        }

    @Test
    fun `with no engine to screen it, it never goes to the cloud`() =
        runTest {
            noOnDeviceModel()

            val outcome = inference().run(caption(KOREAN_CAPTION_WITH_LATIN))

            assertThat(outcome).isInstanceOf(InferenceOutcome.Rules::class.java)
            assertThat(outcome.receipt.reasons).contains(ReasonCode.STAYED_UNKNOWN_SENSITIVITY)
            assertThat(handles.calls).isEmpty()
        }
}
