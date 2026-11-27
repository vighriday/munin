package app.munin.setup

// What Munin needs switched on, in the order it has to happen, and where each of those things
// stands right now.
//
// This exists because the controls had scattered. Turning Munin fully on meant finding the
// accessibility grant in system settings, Start in a bar on Home, the model picker in Settings, and
// visual capture in a row that only renders while capture is already running — four surfaces, no
// single place that said what was on and what was not. A user should not have to hold the app's
// module layout in their head to use it.
//
// Deliberately pure: no Android types, no coroutines, no repositories. Every rule below is a
// function of [SetupSignals], so the whole thing is decided in one readable place and tested without
// a device. [SetupConsoleViewModel] is the only part that knows where the signals come from.

/** One thing that can be on or off. Ordered by dependency: each may need the ones above it. */
enum class SetupStage {
    /** The OS-level grant that lets Munin read Reels and Shorts at all. */
    ACCESSIBILITY,

    /** The notification that shows capture is on. Capture may not run without it. */
    NOTIFICATIONS,

    /** The foreground capture service — running means reels are being read. */
    CAPTURE,

    /** The on-device model files for this phone's tier. */
    AI_MODEL,

    /** MediaProjection pixel capture, which is what gives Munin on-screen text. */
    VISUAL_CAPTURE,
}

/**
 * Where a stage stands. [WAITING_ON_EARLIER] is distinct from [ACTION_NEEDED] on purpose: offering a
 * button that cannot work yet is worse than showing why it is not offered.
 */
enum class StageState {
    /** On, and verified against the real subsystem rather than a remembered preference. */
    DONE,

    /** Off, and the user can act on it now. */
    ACTION_NEEDED,

    /** Something is running — an install copying bytes, for instance. */
    IN_PROGRESS,

    /**
     * We have not read the real state yet.
     *
     * Distinct from every other value because the alternative is to guess, and a guess on this panel
     * is a lie. Reading a model's status touches the filesystem, so there is a real window after the
     * console opens where the honest answer is "checking", not "off" and certainly not "not used on
     * this phone".
     */
    CHECKING,

    /** Off, and cannot be acted on until an earlier stage is done. */
    WAITING_ON_EARLIER,

    /** This phone genuinely does not use this. A LOW-tier device runs no models; that is a mode. */
    NOT_APPLICABLE,
}

/**
 * The live readings the plan is computed from. Counts rather than model objects so this file stays
 * free of `:core-ml` types and the rules stay trivially testable.
 */
data class SetupSignals(
    val accessibilityGranted: Boolean = false,
    /** Whether Android will actually show Munin's capture notification. */
    val notificationsAllowed: Boolean = true,
    val capturing: Boolean = false,
    /**
     * Whether the model list has actually been read yet. Without this an empty list at startup is
     * indistinguishable from a tier that runs no models, and the console asserts "Not used on this
     * phone" about a phone it has not looked at.
     */
    val modelsKnown: Boolean = false,
    /** How many model files this phone's tier calls for. Zero means the tier runs none. */
    val modelsRequired: Int = 0,
    /** How many of those are present AND passed verification. */
    val modelsReady: Int = 0,
    val installInProgress: Boolean = false,
    val visualCaptureOn: Boolean = false,
)

/**
 * One row in the console.
 *
 * [essential] separates "Munin cannot do its job without this" from "this makes it better". Only
 * the grant, the visible notification and capture itself are essential, and saying so is more honest
 * than a checklist that never completes: capture works forever without a model or pixel access, and
 * the app says as much elsewhere.
 */
data class SetupStep(
    val stage: SetupStage,
    val state: StageState,
    val essential: Boolean,
) {
    /** Whether this row can be acted on directly right now. */
    val isActionable: Boolean get() = state == StageState.ACTION_NEEDED
}

/** The whole ordered picture, plus the single question the UI actually asks: what next? */
data class SetupPlan(
    val steps: List<SetupStep>,
) {
    /**
     * The stage the primary button acts on: the first thing that can be done now, essential stages
     * before optional ones. Null when there is nothing left to press.
     *
     * This is a RECOMMENDATION, not the only way through. See [actionable] — every stage that needs
     * action is reachable from its own row, because funnelling all of them through one button made
     * whichever came second unreachable in practice.
     */
    val next: SetupStage?
        get() =
            steps.firstOrNull { it.essential && it.isActionable }?.stage
                ?: steps.firstOrNull { it.isActionable }?.stage

    /**
     * Every stage the user can act on right now, in order.
     *
     * The single button offers exactly one of these. On a phone that needs two model files — which
     * is every MID and HIGH device — the AI step stays actionable until the user hand-installs
     * several GB the app has no permission to download. While that was the only path to the button,
     * visual capture could never be offered at all, so an entire opt-in capture tier was
     * unreachable. Rows carry their own action so that cannot happen again.
     */
    val actionable: List<SetupStage>
        get() = steps.filter { it.isActionable }.map { it.stage }

    /** True once capture can actually run. The optional stages do not gate this. */
    val isCapturing: Boolean
        get() = steps.single { it.stage == SetupStage.CAPTURE }.state == StageState.DONE

    /**
     * Everything that could be on, is — and we have looked. [StageState.CHECKING] and
     * [StageState.IN_PROGRESS] both block this, so the headline cannot announce "Everything is on"
     * over a model that is still copying bytes or a status not yet read.
     */
    val isComplete: Boolean
        get() =
            steps.none {
                it.state == StageState.ACTION_NEEDED ||
                    it.state == StageState.WAITING_ON_EARLIER ||
                    it.state == StageState.CHECKING ||
                    it.state == StageState.IN_PROGRESS
            }

    /** Optional stages still available to switch on — what the "and there is more" line counts. */
    val optionalRemaining: Int
        get() = steps.count { !it.essential && it.isActionable }

    /** Anything mid-flight. Shown as progress on the row it belongs to, never as a global block. */
    val isBusy: Boolean
        get() = steps.any { it.state == StageState.IN_PROGRESS }
}

/**
 * Decide every stage from one set of readings.
 *
 * Three rules are worth stating out loud, because each was a bug waiting to happen:
 *
 *  - Capture and visual capture are gated on their prerequisite, not merely ordered after it.
 *    MediaProjection consent granted while capture is stopped produces a projection with nothing to
 *    project, so the console refuses to offer it rather than letting the user grant screen access
 *    for no effect.
 *  - `modelsRequired == 0` is [StageState.NOT_APPLICABLE], never DONE. A LOW-tier phone running no
 *    generative model is a deliberate mode, and reporting it as "done" would tell the user they have
 *    an AI they do not have. But that is only answerable once `modelsKnown` — before then the state
 *    is [StageState.CHECKING], because the alternative is to assert something we have not read.
 *  - An install in flight marks only the AI row [StageState.IN_PROGRESS]. It must not disable the
 *    rest of the console: a user whose capture stopped mid-install still needs to restart it.
 */
fun setupPlan(
    signals: SetupSignals,
    offerScreenReading: Boolean = SCREEN_READING_OFFERED,
): SetupPlan =
    SetupPlan(
        listOfNotNull(
            SetupStep(
                stage = SetupStage.ACCESSIBILITY,
                state = if (signals.accessibilityGranted) StageState.DONE else StageState.ACTION_NEEDED,
                essential = true,
            ),
            SetupStep(
                stage = SetupStage.NOTIFICATIONS,
                state = if (signals.notificationsAllowed) StageState.DONE else StageState.ACTION_NEEDED,
                essential = true,
            ),
            SetupStep(
                stage = SetupStage.CAPTURE,
                state =
                    when {
                        !signals.accessibilityGranted || !signals.notificationsAllowed ->
                            StageState.WAITING_ON_EARLIER
                        signals.capturing -> StageState.DONE
                        else -> StageState.ACTION_NEEDED
                    },
                essential = true,
            ),
            SetupStep(
                stage = SetupStage.AI_MODEL,
                state =
                    when {
                        signals.installInProgress -> StageState.IN_PROGRESS
                        !signals.modelsKnown -> StageState.CHECKING
                        signals.modelsRequired == 0 -> StageState.NOT_APPLICABLE
                        signals.modelsReady >= signals.modelsRequired -> StageState.DONE
                        else -> StageState.ACTION_NEEDED
                    },
                essential = false,
            ),
            SetupStep(
                stage = SetupStage.VISUAL_CAPTURE,
                state =
                    when {
                        !signals.capturing -> StageState.WAITING_ON_EARLIER
                        signals.visualCaptureOn -> StageState.DONE
                        else -> StageState.ACTION_NEEDED
                    },
                essential = false,
            ).takeIf { offerScreenReading },
        ),
    )

/**
 * Whether the console offers screen reading at all. It does not yet: on-screen text recognition returns
 * no text and the frame pipeline has no production caller, so the switch would ask for screen-capture
 * consent and then store nothing. The pixel tier's code stays in place; only the offer is withheld, so
 * no consent row, switch or "stop" button promises a feature that does not work.
 */
const val SCREEN_READING_OFFERED = false
