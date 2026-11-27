package app.munin.setup

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The console's rules, asserted without a device.
 *
 * These matter more than they look: the plan decides what the single button does, so a wrong rule
 * does not merely mislabel a row — it offers the user an action that cannot work, or hides the only
 * one that can. An earlier version of this file locked in exactly that bug by asserting the wrong
 * thing, which is why several cases below assert REACHABILITY rather than just ordering.
 */
class SetupPlanTest {
    /**
     * The rules below are the ones the console applies once screen reading is offered again, so they are
     * asserted with the offer on. What the console shows today, with it off, is asserted separately.
     */
    private fun setupPlan(signals: SetupSignals): SetupPlan =
        app.munin.setup.setupPlan(signals, offerScreenReading = true)

    @Test
    fun `screen reading is not offered while it cannot read anything`() {
        val signals = capturingWithModelsMissing(required = 2, ready = 2)
        val plan = app.munin.setup.setupPlan(signals)

        assertThat(plan.steps.map { it.stage }).doesNotContain(SetupStage.VISUAL_CAPTURE)
        assertThat(plan.actionable).doesNotContain(SetupStage.VISUAL_CAPTURE)
        assertThat(plan.next).isNotEqualTo(SetupStage.VISUAL_CAPTURE)
    }

    private fun stateOf(
        plan: SetupPlan,
        stage: SetupStage,
    ): StageState = plan.steps.single { it.stage == stage }.state

    /** Capture running on a phone whose models have been read and are all missing. */
    private fun capturingWithModelsMissing(
        required: Int = 2,
        ready: Int = 0,
        visual: Boolean = false,
    ) = SetupSignals(
        accessibilityGranted = true,
        capturing = true,
        modelsKnown = true,
        modelsRequired = required,
        modelsReady = ready,
        visualCaptureOn = visual,
    )

    @Test
    fun `a fresh install asks for the accessibility grant first`() {
        val plan = setupPlan(SetupSignals())

        assertThat(plan.next).isEqualTo(SetupStage.ACCESSIBILITY)
        assertThat(stateOf(plan, SetupStage.ACCESSIBILITY)).isEqualTo(StageState.ACTION_NEEDED)
        assertThat(plan.isCapturing).isFalse()
    }

    @Test
    fun `capture is not offered before the grant exists`() {
        val plan = setupPlan(SetupSignals(accessibilityGranted = false))

        // Not merely ordered after the grant — actively withheld, because starting the service
        // without it would leave the user with a running capture that reads nothing.
        assertThat(stateOf(plan, SetupStage.CAPTURE)).isEqualTo(StageState.WAITING_ON_EARLIER)
        assertThat(plan.next).isNotEqualTo(SetupStage.CAPTURE)
    }

    @Test
    fun `once granted the button moves on to starting capture`() {
        val plan = setupPlan(SetupSignals(accessibilityGranted = true))

        assertThat(stateOf(plan, SetupStage.ACCESSIBILITY)).isEqualTo(StageState.DONE)
        assertThat(plan.next).isEqualTo(SetupStage.CAPTURE)
    }

    @Test
    fun `visual capture is withheld until capture is actually running`() {
        val plan = setupPlan(SetupSignals(accessibilityGranted = true, capturing = false))

        // Granting MediaProjection while capture is stopped produces a projection with nothing to
        // project — the user would hand over screen access for no effect.
        assertThat(stateOf(plan, SetupStage.VISUAL_CAPTURE)).isEqualTo(StageState.WAITING_ON_EARLIER)
    }

    // ---------------------------------------------------------------------------------------
    // Reachability. The regression this file previously enshrined rather than caught.
    // ---------------------------------------------------------------------------------------

    @Test
    fun `visual capture stays reachable while the AI model is still missing`() {
        // THE REGRESSION. Both optional stages are actionable, but only one can be the single
        // button's target. A MID or HIGH phone needs two model files the app has no permission to
        // download, so the AI step stays actionable indefinitely — and while the button was the
        // only route, screen reading could never be offered on any real phone at all.
        val plan = setupPlan(capturingWithModelsMissing())

        assertThat(stateOf(plan, SetupStage.VISUAL_CAPTURE)).isEqualTo(StageState.ACTION_NEEDED)
        assertThat(plan.actionable).contains(SetupStage.VISUAL_CAPTURE)
    }

    @Test
    fun `every stage needing action is reachable, not only the one the button offers`() {
        val plan = setupPlan(capturingWithModelsMissing())

        assertThat(plan.next).isEqualTo(SetupStage.AI_MODEL)
        assertThat(plan.actionable)
            .containsExactly(SetupStage.AI_MODEL, SetupStage.VISUAL_CAPTURE)
            .inOrder()
    }

    @Test
    fun `a step that cannot be acted on yet is not offered as actionable`() {
        val plan = setupPlan(SetupSignals(accessibilityGranted = false))

        assertThat(plan.actionable).containsExactly(SetupStage.ACCESSIBILITY)
    }

    // ---------------------------------------------------------------------------------------
    // Not-yet-known is its own answer, never a guess.
    // ---------------------------------------------------------------------------------------

    @Test
    fun `the AI step reads as checking until the model list has been read`() {
        val plan = setupPlan(SetupSignals(accessibilityGranted = true, capturing = true, modelsKnown = false))

        // Before the read, zero required models is indistinguishable from a tier that runs none.
        // Answering NOT_APPLICABLE there would tell the user something about a phone we have not
        // looked at, on the one panel that must never do that.
        assertThat(stateOf(plan, SetupStage.AI_MODEL)).isEqualTo(StageState.CHECKING)
        assertThat(plan.actionable).doesNotContain(SetupStage.AI_MODEL)
    }

    @Test
    fun `everything-on is not claimed while the model status is still unread`() {
        val plan =
            setupPlan(
                SetupSignals(
                    accessibilityGranted = true,
                    capturing = true,
                    modelsKnown = false,
                    visualCaptureOn = true,
                ),
            )

        assertThat(plan.isComplete).isFalse()
    }

    @Test
    fun `a tier that runs no models reports not-applicable rather than done`() {
        val plan =
            setupPlan(
                SetupSignals(accessibilityGranted = true, capturing = true, modelsKnown = true, modelsRequired = 0),
            )

        // DONE would tell a LOW-tier user they have an on-device AI they do not have. The
        // lightweight mode is a real mode and says so.
        assertThat(stateOf(plan, SetupStage.AI_MODEL)).isEqualTo(StageState.NOT_APPLICABLE)
        assertThat(plan.next).isEqualTo(SetupStage.VISUAL_CAPTURE)
        assertThat(plan.optionalRemaining).isEqualTo(1)
    }

    // ---------------------------------------------------------------------------------------
    // Work in flight.
    // ---------------------------------------------------------------------------------------

    @Test
    fun `an install in flight marks only the AI row and still offers the other actions`() {
        val plan =
            setupPlan(capturingWithModelsMissing().copy(installInProgress = true))

        assertThat(stateOf(plan, SetupStage.AI_MODEL)).isEqualTo(StageState.IN_PROGRESS)
        assertThat(plan.isBusy).isTrue()
        // The rest of the console stays usable. Blanking every control during an install stranded a
        // user whose capture had stopped mid-copy with no way to restart it.
        assertThat(plan.next).isEqualTo(SetupStage.VISUAL_CAPTURE)
    }

    @Test
    fun `everything-on is not claimed while a model is still copying`() {
        val plan =
            setupPlan(capturingWithModelsMissing(visual = true).copy(installInProgress = true))

        assertThat(plan.isComplete).isFalse()
    }

    @Test
    fun `an install in flight outranks a stale not-yet-read model list`() {
        // installInProgress is checked before modelsKnown: a refresh triggered by the install can
        // null the list mid-copy, and reporting "checking" over a running install would be wrong.
        val plan =
            setupPlan(
                SetupSignals(
                    accessibilityGranted = true,
                    capturing = true,
                    modelsKnown = false,
                    installInProgress = true,
                ),
            )

        assertThat(stateOf(plan, SetupStage.AI_MODEL)).isEqualTo(StageState.IN_PROGRESS)
    }

    // ---------------------------------------------------------------------------------------
    // Completion.
    // ---------------------------------------------------------------------------------------

    @Test
    fun `a partly installed model set still needs action`() {
        val plan = setupPlan(capturingWithModelsMissing(required = 2, ready = 1))

        assertThat(stateOf(plan, SetupStage.AI_MODEL)).isEqualTo(StageState.ACTION_NEEDED)
    }

    @Test
    fun `everything on leaves nothing to press`() {
        val plan = setupPlan(capturingWithModelsMissing(required = 2, ready = 2, visual = true))

        assertThat(plan.next).isNull()
        assertThat(plan.actionable).isEmpty()
        assertThat(plan.isComplete).isTrue()
        assertThat(plan.isCapturing).isTrue()
        assertThat(plan.optionalRemaining).isEqualTo(0)
    }

    @Test
    fun `a low-tier phone can reach complete without ever installing a model`() {
        val plan =
            setupPlan(
                SetupSignals(
                    accessibilityGranted = true,
                    capturing = true,
                    modelsKnown = true,
                    modelsRequired = 0,
                    visualCaptureOn = true,
                ),
            )

        // NOT_APPLICABLE must not count against completion, or a lightweight-mode phone would show
        // an unfinished checklist forever with no way to finish it.
        assertThat(plan.isComplete).isTrue()
        assertThat(plan.next).isNull()
    }

    @Test
    fun `more ready than required still counts as done`() {
        // Defensive: a stale count must not flip a satisfied stage back to needing action.
        val plan = setupPlan(capturingWithModelsMissing(required = 1, ready = 2))

        assertThat(stateOf(plan, SetupStage.AI_MODEL)).isEqualTo(StageState.DONE)
    }

    // ---------------------------------------------------------------------------------------
    // Shape.
    // ---------------------------------------------------------------------------------------

    @Test
    fun `every stage appears exactly once and in dependency order`() {
        val plan = setupPlan(SetupSignals())

        assertThat(plan.steps.map { it.stage })
            .containsExactly(
                SetupStage.ACCESSIBILITY,
                SetupStage.NOTIFICATIONS,
                SetupStage.CAPTURE,
                SetupStage.AI_MODEL,
                SetupStage.VISUAL_CAPTURE,
            ).inOrder()
    }

    @Test
    fun `only the grant, the notification and capture are essential`() {
        val plan = setupPlan(SetupSignals())

        assertThat(plan.steps.filter { it.essential }.map { it.stage })
            .containsExactly(SetupStage.ACCESSIBILITY, SetupStage.NOTIFICATIONS, SetupStage.CAPTURE)
    }

    // ---------------------------------------------------------------------------------------
    // The capture notification. Capture may not run without its visible indicator.
    // ---------------------------------------------------------------------------------------

    @Test
    fun `blocked notifications stop Start from being offered`() {
        val plan = setupPlan(SetupSignals(accessibilityGranted = true, notificationsAllowed = false))

        assertThat(stateOf(plan, SetupStage.NOTIFICATIONS)).isEqualTo(StageState.ACTION_NEEDED)
        assertThat(stateOf(plan, SetupStage.CAPTURE)).isEqualTo(StageState.WAITING_ON_EARLIER)
        assertThat(plan.actionable).doesNotContain(SetupStage.CAPTURE)
        assertThat(plan.next).isEqualTo(SetupStage.NOTIFICATIONS)
    }

    @Test
    fun `Start is offered once notifications are allowed`() {
        val plan = setupPlan(SetupSignals(accessibilityGranted = true, notificationsAllowed = true))

        assertThat(stateOf(plan, SetupStage.NOTIFICATIONS)).isEqualTo(StageState.DONE)
        assertThat(plan.next).isEqualTo(SetupStage.CAPTURE)
    }

    @Test
    fun `an essential action always outranks an optional one`() {
        // Capture is off and both optional stages want attention; capture must still win.
        val plan =
            setupPlan(
                SetupSignals(
                    accessibilityGranted = true,
                    capturing = false,
                    modelsKnown = true,
                    modelsRequired = 2,
                    modelsReady = 0,
                ),
            )

        assertThat(plan.next).isEqualTo(SetupStage.CAPTURE)
    }
}
