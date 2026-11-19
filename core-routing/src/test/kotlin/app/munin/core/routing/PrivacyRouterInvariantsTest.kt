package app.munin.core.routing

import app.munin.core.model.SensitivityLevel
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The privacy guarantees, checked over every combination of the policy's inputs rather than chosen
 * examples. If any rule is ever reordered or loosened so that private data, pixels, sensitive text or
 * Sealed mode can reach a cloud route, one of these assertions fails with the exact request.
 */
class PrivacyRouterInvariantsTest {
    @Test
    fun `no combination of inputs breaks a privacy guarantee`() {
        val combinations = DIMENSIONS.fold(1) { product, size -> product * size }
        for (index in 0 until combinations) {
            val r = requestAt(index)
            val d = PrivacyRouter.route(r)
            check(r, d)
        }
        assertWithMessage("combinations checked").that(combinations).isGreaterThan(MIN_COMBINATIONS)
    }

    private fun check(
        r: RouteRequest,
        d: RouteDecision,
    ) {
        assertWithMessage(MESSAGE, r, d).that(d.reasons).isNotEmpty()
        val refused = d.route == Route.REFUSE
        assertWithMessage(MESSAGE, r, d).that(refused).isEqualTo(r.sensitivity == SensitivityLevel.EXCLUDED)
        if (d.route == Route.DEFER) assertWithMessage(MESSAGE, r, d).that(r.device.foreground).isFalse()
        if (d.payload == PayloadForm.NONE) {
            val runsAModel = d.route.mayUseCloud || d.route == Route.ON_DEVICE_ONLY
            assertWithMessage(MESSAGE, r, d).that(runsAModel).isFalse()
        }
        if (d.route.mayUseCloud) checkCloudRoute(r, d)
    }

    /** Everything that must hold for any route that may reach the cloud. */
    private fun checkCloudRoute(
        r: RouteRequest,
        d: RouteDecision,
    ) {
        assertWithMessage(MESSAGE, r, d).that(r.origin).isNotEqualTo(DataOrigin.PIXELS)
        assertWithMessage(MESSAGE, r, d).that(r.task.origin).isNotEqualTo(DataOrigin.PIXELS)
        assertWithMessage(MESSAGE, r, d).that(r.sensitivity).isEqualTo(SensitivityLevel.PUBLIC)
        assertWithMessage(MESSAGE, r, d).that(r.sensitivityKnown).isTrue()
        assertWithMessage(MESSAGE, r, d).that(r.mode).isNotEqualTo(PrivacyMode.SEALED)
        assertWithMessage(MESSAGE, r, d).that(r.task.onDeviceOnly).isFalse()
        assertWithMessage(MESSAGE, r, d).that(r.device.online && r.cloud.configured && r.cloud.enabled).isTrue()
        assertWithMessage(MESSAGE, r, d).that(r.cloud.budgetLeft).isGreaterThan(0)
        if (r.origin == DataOrigin.USER_PRIVATE || r.origin == DataOrigin.USER_AGGREGATE) {
            assertWithMessage(MESSAGE, r, d).that(r.mode).isEqualTo(PrivacyMode.BOOST)
            assertWithMessage(MESSAGE, r, d).that(d.payload).isEqualTo(PayloadForm.MINIMIZED)
            assertWithMessage(MESSAGE, r, d).that(r.task.minimizable).isTrue()
        } else {
            assertWithMessage(MESSAGE, r, d).that(d.payload).isEqualTo(PayloadForm.FULL)
        }
        if (d.route != Route.PREFER_ON_DEVICE) {
            assertWithMessage(MESSAGE, r, d).that(d.reasons.any { it.explainsCloud }).isTrue()
        }
    }

    /** Decodes [index] into one combination: each input is one digit of a mixed-radix number. */
    private fun requestAt(index: Int): RouteRequest {
        val digits = Digits(index)
        return RouteRequest(
            task = digits.of(AiTask.entries),
            origin = digits.of(DataOrigin.entries),
            sensitivity = digits.of(SensitivityLevel.entries),
            sensitivityKnown = digits.of(FLAGS),
            language = digits.of(LANGUAGES),
            estimatedTokens = digits.of(TOKENS),
            device =
                DeviceState(
                    nano = digits.of(EngineAvailability.entries),
                    gemma = digits.of(EngineAvailability.entries),
                    foreground = digits.of(FLAGS),
                    online = digits.of(FLAGS),
                    metered = digits.of(FLAGS),
                ),
            mode = digits.of(PrivacyMode.entries),
            cloud = CloudState(configured = digits.of(FLAGS), enabled = true, budgetLeft = digits.of(BUDGETS)),
            nanoTokenBudget = NANO_BUDGET,
            gemmaTokenBudget = GEMMA_BUDGET,
        )
    }

    private class Digits(
        private var rest: Int,
    ) {
        fun <T> of(values: List<T>): T {
            val value = values[rest % values.size]
            rest /= values.size
            return value
        }
    }

    private companion object {
        // Formatted only when an assertion fails, so the sweep over every combination stays fast.
        const val MESSAGE = "%s -> %s"
        const val NANO_BUDGET = 3_000
        const val GEMMA_BUDGET = 3_500
        const val MIN_COMBINATIONS = 1_000_000

        val FLAGS = listOf(false, true)
        val LANGUAGES = listOf(DetectedLanguage.ENGLISH, DetectedLanguage.of("hi"), DetectedLanguage.UNDETERMINED)
        val TOKENS = listOf(100, 5_000)
        val BUDGETS = listOf(0, 10)

        // The size of each input, in the order requestAt reads them.
        val DIMENSIONS =
            listOf(
                AiTask.entries.size,
                DataOrigin.entries.size,
                SensitivityLevel.entries.size,
                FLAGS.size,
                LANGUAGES.size,
                TOKENS.size,
                EngineAvailability.entries.size,
                EngineAvailability.entries.size,
                FLAGS.size,
                FLAGS.size,
                FLAGS.size,
                PrivacyMode.entries.size,
                FLAGS.size,
                BUDGETS.size,
            )
    }
}
