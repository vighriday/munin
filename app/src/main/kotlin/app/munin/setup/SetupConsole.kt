package app.munin.setup

import android.content.Intent
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.R
import app.munin.capture.rememberAccessibilityGranted
import app.munin.core.ml.provision.InstallOutcome
import app.munin.observability.model.AuditRecord
import app.munin.observability.model.Severity
import app.munin.recorder.projection.PixelCaptureService
import app.munin.recorder.projection.ProjectionConsentContract
import app.munin.recorder.service.CaptureService
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The single place Munin is switched on from, and the running account of what it is doing.
 *
 * Replaces four separate controls that had spread across three screens — the accessibility grant,
 * Start capture, the model picker in Settings, and a visual-capture row that only appeared once
 * capture was already running. A person should be able to answer "is this working, and what is it
 * doing?" from one surface, and act on the answer without going anywhere else.
 *
 * One button carries the recommended path, and every step that needs action is ALSO reachable from
 * its own row. That second half is not a nicety: with only the button, whichever optional stage came
 * second was never offered, and on any phone that had not been hand-fed several gigabytes of model
 * files that meant screen reading could not be switched on at all.
 */
@Composable
fun SetupConsole(viewModel: SetupConsoleViewModel = hiltViewModel()) {
    val plan by viewModel.plan.collectAsStateWithLifecycle()
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    val outcome by viewModel.lastOutcome.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // The grant lives in system settings and has no callback, so it is re-read on every resume and
    // pushed into the view model — otherwise the console would still say "not granted" after the
    // user came back from granting it.
    //
    // Inside LaunchedEffect, not called from the composable body. A bare call would write view-model
    // state during composition and re-run on every single recomposition — Compose gives no ordering
    // guarantee for state written that way, and a write that feeds back into the state this function
    // reads is how recomposition loops start.
    val granted by rememberAccessibilityGranted()
    LaunchedEffect(granted) { viewModel.onAccessibilityChanged(granted) }

    // Model status is filesystem state that something else may have changed: Settings keeps its own
    // model card, and Home's back-stack entry survives every tab switch, so a one-shot read at
    // construction would leave this console offering to install a file that is already on disk for
    // as long as the app stayed open.
    LifecycleResumeEffect(Unit) {
        viewModel.refreshModels()
        // Notifications are switched in system settings too, with no callback to this screen.
        viewModel.refreshNotifications()
        onPauseOrDispose {}
    }

    // Audit lines are user-visible here, so they are resolved as localized strings and handed to the
    // view model rather than being formatted inside it. Writing them as Kotlin literals is exactly
    // the defect that got PersonalContextBar deleted in this same change.
    val logStarted = stringResource(R.string.setup_log_capture_started)
    val logRefused = stringResource(R.string.setup_log_capture_refused)
    val logStopped = stringResource(R.string.setup_log_capture_stopped)
    val logVisualOn = stringResource(R.string.setup_log_visual_granted)
    val logVisualDeclined = stringResource(R.string.setup_log_visual_declined)
    val logVisualOff = stringResource(R.string.setup_log_visual_stopped)
    val logInstallFailed = stringResource(R.string.setup_log_install_failed)
    val installedFmt = stringResource(R.string.setup_log_install_result)
    val outcomeLabels =
        InstallOutcome.entries.associateWith { stringResource(it.messageRes()) }

    // Which file the picker is currently choosing. Saveable, not merely remembered: the picker is a
    // separate activity, so a rotation or a low-memory kill recreates us while it is open, and a
    // forgotten target would drop the user's chosen file on the floor.
    var pendingFileName by rememberSaveable { mutableStateOf<String?>(null) }
    val pickModel =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val target = pendingFileName
            if (uri != null && target != null) {
                viewModel.install(
                    fileName = target,
                    uri = uri,
                    failedMessage = logInstallFailed,
                    outcomeMessage = { String.format(installedFmt, target, outcomeLabels[it].orEmpty()) },
                )
            }
            pendingFileName = null
        }
    val grantProjection =
        rememberLauncherForActivityResult(ProjectionConsentContract()) { grant ->
            if (grant != null) {
                PixelCaptureService.start(context, grant.resultCode, grant.data)
                viewModel.note(logVisualOn)
            } else {
                viewModel.note(logVisualDeclined)
            }
        }

    val act: (SetupStage) -> Unit = { stage ->
        when (stage) {
            SetupStage.ACCESSIBILITY ->
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

            SetupStage.NOTIFICATIONS ->
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )

            SetupStage.CAPTURE ->
                viewModel.note(if (CaptureService.start(context)) logStarted else logRefused)

            SetupStage.AI_MODEL ->
                viewModel.nextModelFileName()?.let { fileName ->
                    pendingFileName = fileName
                    // Any type on purpose: a `.task` file has no registered MIME type, so a
                    // filtered picker would hide the very file the user just downloaded.
                    pickModel.launch(arrayOf("*/*"))
                }

            SetupStage.VISUAL_CAPTURE -> grantProjection.launch(Unit)
        }
    }

    SetupConsoleContent(
        plan = plan,
        activity = activity,
        outcomeMessage = outcome?.let { stringResource(it.messageRes()) },
        onAction = act,
        onStopCapture = {
            CaptureService.stop(context)
            viewModel.note(logStopped)
        },
        onStopVisual = {
            PixelCaptureService.stop(context)
            viewModel.note(logVisualOff)
        },
        onDismissOutcome = viewModel::dismissOutcome,
    )
}

@Composable
internal fun SetupConsoleContent(
    plan: SetupPlan,
    activity: List<AuditRecord>,
    outcomeMessage: String?,
    onAction: (SetupStage) -> Unit,
    onStopCapture: () -> Unit,
    onStopVisual: () -> Unit,
    onDismissOutcome: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Headline(plan)

            // The scope promise, carried over from the capture bar this console replaced. It is
            // shown unconditionally and never behind a tap: it is the claim the whole privacy model
            // rests on, and a user should meet it on the same screen that turns capture on.
            Text(
                text = stringResource(R.string.setup_scope_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // What screen reading actually does, shown while it is offered rather than after —
            // consent to read pixels should be informed before the system dialog appears.
            if (SetupStage.VISUAL_CAPTURE in plan.actionable) {
                Text(
                    text = stringResource(R.string.setup_visual_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // The recommended next action. An install in flight does NOT suppress this: the busy
            // stage is already excluded from `next`, and blanking the whole console mid-install
            // stranded a user whose capture had stopped with no way to restart it.
            plan.next?.let { stage ->
                Button(onClick = { onAction(stage) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(stage.actionRes()))
                }
            }

            outcomeMessage?.let {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Weighted: without it a long outcome sentence takes the whole row under
                    // SpaceBetween and squeezes Dismiss to nothing.
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismissOutcome) {
                        Text(stringResource(R.string.setup_action_dismiss))
                    }
                }
            }

            HorizontalDivider()

            plan.steps.forEach { StepRow(step = it, onAction = onAction) }

            if (plan.isCapturing) {
                // A Column, not a Row: the Spanish labels ("Detener la lectura de pantalla") overflow
                // a phone card side by side.
                Column {
                    TextButton(onClick = onStopCapture) {
                        Text(stringResource(R.string.setup_action_stop_capture))
                    }
                    // Offered whenever capture runs while screen reading is offered, not only when a
                    // projection is confirmed live. PixelCaptureService can be started and then fail to
                    // obtain a usable projection, which left a foreground service running with no
                    // control to stop it. Stopping is idempotent, so offering it costs nothing. While
                    // the console does not offer screen reading at all, there is nothing to stop.
                    if (plan.steps.any { it.stage == SetupStage.VISUAL_CAPTURE }) {
                        TextButton(onClick = onStopVisual) {
                            Text(stringResource(R.string.setup_action_stop_visual))
                        }
                    }
                }
            }

            HorizontalDivider()

            ActivityLog(activity)
        }
    }
}

/** The one-line answer to "is this working?", with the caveat underneath rather than hidden. */
@Composable
private fun Headline(plan: SetupPlan) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text =
                stringResource(
                    when {
                        !plan.isCapturing -> R.string.setup_headline_off
                        plan.isComplete -> R.string.setup_headline_everything_on
                        else -> R.string.setup_headline_capturing
                    },
                ),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        val remaining = plan.optionalRemaining
        Text(
            text =
                when {
                    !plan.isCapturing -> stringResource(R.string.setup_subtitle_off)
                    remaining > 0 ->
                        pluralStringResource(R.plurals.setup_subtitle_optional_off, remaining, remaining)

                    else -> stringResource(R.string.setup_subtitle_everything_on)
                },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/**
 * One stage and its state, and — when it needs action — a way to act on it.
 *
 * `mergeDescendants` matters here rather than being ceremony: `stateDescription` on a node whose
 * children are separate semantics nodes is never spoken, so TalkBack would stop on the marker glyph
 * and read a decorative character instead of the row's state. Merging makes the row one node that
 * announces its name and its state together, and the glyph is cleared from semantics entirely.
 */
@Composable
private fun StepRow(
    step: SetupStep,
    onAction: (SetupStage) -> Unit,
) {
    val stateLabel = stringResource(step.state.labelRes())
    val title = stringResource(step.stage.titleRes())
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .then(
                    if (step.isActionable) {
                        Modifier.clickable(role = Role.Button) { onAction(step.stage) }
                    } else {
                        Modifier
                    },
                )
                .semantics(mergeDescendants = true) { stateDescription = stateLabel }
                .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = step.state.marker(),
            style = MaterialTheme.typography.bodyMedium,
            color =
                when (step.state) {
                    StageState.DONE -> MaterialTheme.colorScheme.primary
                    StageState.ACTION_NEEDED -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            // Decorative: the state it stands for is already announced as the row's
            // stateDescription, so leaving it in the tree makes TalkBack read a bullet character.
            modifier = Modifier.clearAndSetSemantics { },
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = stateLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (step.state == StageState.IN_PROGRESS) {
            LinearProgressIndicator(modifier = Modifier.weight(1f))
        } else if (step.isActionable) {
            Text(
                text = stringResource(R.string.setup_row_action),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * The tail of the real audit trail. These are the same records the God View exports — the console
 * shows them here so that "what is it doing right now" does not require going to another screen.
 */
@Composable
private fun ActivityLog(activity: List<AuditRecord>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.setup_activity_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        if (activity.isEmpty()) {
            Text(
                text = stringResource(R.string.setup_activity_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }
        val formats = rememberLogFormats()
        val problemLabel = stringResource(R.string.setup_activity_problem)
        activity.forEach { record ->
            val isProblem = record.severity == Severity.ERROR || record.severity == Severity.WARN
            val body = record.message ?: record.label
            Text(
                text =
                    if (isProblem) {
                        // Severity said in a WORD as well as in colour. Colour alone is invisible to
                        // a colour-blind reader and completely silent to a screen reader, which is
                        // the only channel some users have.
                        stringResource(
                            R.string.setup_activity_line_problem,
                            formats.format(record),
                            problemLabel,
                            body,
                        )
                    } else {
                        stringResource(R.string.setup_activity_line, formats.format(record), body)
                    },
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (isProblem) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
    }
}

/**
 * Timestamps for the log: clock time for today, date and time for anything older.
 *
 * Two things were wrong with a fixed `HH:mm:ss`. It ignores the device's 12/24-hour setting, which is
 * a system preference and not a property of the language. And clock-only stamps make a record from
 * last week read as though it had just happened — the audit trail is retained, so that is a real
 * misreading rather than a theoretical one.
 */
private class LogFormats(
    private val today: DateTimeFormatter,
    private val older: DateTimeFormatter,
    private val zone: ZoneId,
) {
    fun format(record: AuditRecord): String {
        val at = record.at.atZone(zone)
        val formatter = if (at.toLocalDate() == LocalDate.now(zone)) today else older
        return formatter.format(at)
    }
}

@Composable
private fun rememberLogFormats(): LogFormats {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    // A system setting, not a locale property — a user can run a Spanish phone on a 12-hour clock.
    val is24Hour = DateFormat.is24HourFormat(context)
    return remember(configuration, is24Hour) {
        val locale = configuration.locales.get(0) ?: Locale.getDefault()
        val time = if (is24Hour) "Hms" else "hms"
        LogFormats(
            today = localizedPattern(locale, time),
            older = localizedPattern(locale, "MMMd $time"),
            zone = ZoneId.systemDefault(),
        )
    }
}

/** The locale's own arrangement of the requested fields, rather than an English one imposed on it. */
private fun localizedPattern(
    locale: Locale,
    skeleton: String,
): DateTimeFormatter = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)

private fun SetupStage.titleRes(): Int =
    when (this) {
        SetupStage.ACCESSIBILITY -> R.string.setup_step_accessibility
        SetupStage.NOTIFICATIONS -> R.string.setup_step_notifications
        SetupStage.CAPTURE -> R.string.setup_step_capture
        SetupStage.AI_MODEL -> R.string.setup_step_ai
        SetupStage.VISUAL_CAPTURE -> R.string.setup_step_visual
    }

private fun SetupStage.actionRes(): Int =
    when (this) {
        SetupStage.ACCESSIBILITY -> R.string.setup_action_grant
        SetupStage.NOTIFICATIONS -> R.string.setup_action_notifications
        SetupStage.CAPTURE -> R.string.setup_action_start
        SetupStage.AI_MODEL -> R.string.setup_action_install_ai
        SetupStage.VISUAL_CAPTURE -> R.string.setup_action_enable_visual
    }

private fun StageState.labelRes(): Int =
    when (this) {
        StageState.DONE -> R.string.setup_state_on
        StageState.ACTION_NEEDED -> R.string.setup_state_off
        StageState.IN_PROGRESS -> R.string.setup_state_working
        StageState.CHECKING -> R.string.setup_state_checking
        StageState.WAITING_ON_EARLIER -> R.string.setup_state_waiting
        StageState.NOT_APPLICABLE -> R.string.setup_state_not_used
    }

/**
 * A text marker rather than an icon: it survives a screenshot, a low-vision zoom and a monochrome
 * display. It is cleared from the accessibility tree — the row announces its state in words.
 */
private fun StageState.marker(): String =
    when (this) {
        StageState.DONE -> "●"
        StageState.ACTION_NEEDED -> "○"
        StageState.IN_PROGRESS -> "◐"
        StageState.CHECKING -> "◌"
        StageState.WAITING_ON_EARLIER -> "·"
        StageState.NOT_APPLICABLE -> "–"
    }

private fun InstallOutcome.messageRes(): Int =
    when (this) {
        InstallOutcome.INSTALLED -> R.string.setup_install_ok
        InstallOutcome.REJECTED -> R.string.setup_install_rejected
        InstallOutcome.UNREADABLE -> R.string.setup_install_unreadable
        InstallOutcome.NOT_NEEDED -> R.string.setup_install_not_needed
    }
