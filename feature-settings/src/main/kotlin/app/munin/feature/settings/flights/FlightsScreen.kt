package app.munin.feature.settings.flights

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiTask
import app.munin.core.routing.LedgerEventKind
import app.munin.core.routing.LedgerOutcome
import app.munin.core.ui.component.sentenceRes
import app.munin.feature.settings.R
import app.munin.vault.FlightRecord
import app.munin.vault.FlightTotals
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Flights: every request that left the phone, read from the AI ledger, with the totals the web shows
 * at the top. Tapping a request shows the exact text Munin recorded for it, with its byte count and
 * SHA-256 digest. That text is the prompt Munin handed to Firebase AI Logic, and the screen says so
 * rather than calling it the HTTP body. AI calls that stayed on the phone follow, so the person can see
 * what did not leave as well as what did.
 */
@Composable
fun FlightsScreen(viewModel: FlightsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    FlightsContent(state)
}

/** State-hoisted body. `internal` so tests can drive every state without a ViewModel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FlightsContent(state: FlightsUiState) {
    // The open request, by its ledger sequence number, so the dialog survives rotation.
    var openSeq by rememberSaveable { mutableStateOf<Long?>(null) }
    val time = rememberTimeFormat()
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.flights_title)) }) }) { padding ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp)
                    .testTag(FLIGHTS_LIST_TAG),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Note(stringResource(R.string.flights_intro)) }
            when {
                state.loading -> item { Note(stringResource(R.string.flights_loading)) }
                state.failed -> item { Note(stringResource(R.string.flights_failed)) }
                else -> {
                    item { TotalsCard(state.totals) }
                    item { Heading(stringResource(R.string.flights_left_heading)) }
                    if (state.flights.isEmpty()) {
                        item { Note(stringResource(R.string.flights_none_left)) }
                    }
                    items(state.flights, key = { "left-${it.seq}" }) { flight ->
                        FlightRow(flight, time, onOpen = { openSeq = flight.seq })
                    }
                    item { Heading(stringResource(R.string.flights_stayed_heading)) }
                    item { Note(stringResource(R.string.flights_stayed_intro)) }
                    if (state.stayed.isEmpty()) {
                        item { Note(stringResource(R.string.flights_none_stayed)) }
                    }
                    items(state.stayed, key = { "stayed-${it.seq}" }) { call -> FlightRow(call, time, onOpen = null) }
                }
            }
        }
        state.flights.firstOrNull { it.seq == openSeq }?.let { flight ->
            PayloadDialog(flight, time, onDismiss = { openSeq = null })
        }
    }
}

@Composable
private fun TotalsCard(totals: FlightTotals) {
    Card(modifier = Modifier.fillMaxWidth().testTag(FLIGHTS_TOTALS_TAG)) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Total(stringResource(R.string.flights_total_history, formatBytes(totals.historyBytes)))
            Total(pluralStringResource(R.plurals.flights_total_images, totals.imagesSent, totals.imagesSent))
            Total(
                pluralStringResource(
                    R.plurals.flights_total_captions,
                    totals.captionsThisWeek,
                    totals.captionsThisWeek,
                ),
            )
            Note(
                pluralStringResource(
                    R.plurals.flights_total_minimized,
                    totals.minimizedRequests,
                    totals.minimizedRequests,
                ),
            )
            Note(pluralStringResource(R.plurals.flights_total_requests, totals.totalRequests, totals.totalRequests))
        }
    }
}

/** One request: when, what, which engine and model, the mode, and why it ran there. */
@Composable
private fun FlightRow(
    flight: FlightRecord,
    time: DateTimeFormatter,
    onOpen: (() -> Unit)?,
) {
    val modifier =
        if (onOpen == null) {
            Modifier.fillMaxWidth()
        } else {
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen)
        }
    Card(modifier = modifier.testTag(flightTag(flight.seq))) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = flight.title(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Detail(stringResource(R.string.flights_time, time.format(Instant.ofEpochMilli(flight.occurredAtMs))))
            FlightFacts(flight)
            if (onOpen != null) {
                Text(
                    text = stringResource(R.string.flights_open),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun FlightFacts(flight: FlightRecord) {
    val notReported = stringResource(R.string.flights_not_reported)
    flight.destination?.let { Detail(stringResource(R.string.flights_destination, it)) }
    if (flight.kind == LedgerEventKind.AI_CALL) {
        val engine = flight.engine?.let { stringResource(it.labelRes()) } ?: notReported
        Detail(stringResource(R.string.flights_engine, engine))
        Detail(stringResource(R.string.flights_model, flight.modelId ?: notReported))
        Detail(stringResource(R.string.flights_mode, flight.inferenceMode?.let { modeLabel(it) } ?: notReported))
    } else {
        flight.modelId?.let { Detail(stringResource(R.string.flights_model, it)) }
    }
    flight.outcome?.let { Detail(stringResource(R.string.flights_outcome, stringResource(it.labelRes()))) }
    flight.reasons.forEach { reason ->
        Detail(stringResource(R.string.flights_reason, stringResource(reason.sentenceRes())))
    }
}

/** The recorded text of one request, labelled for what it is. */
@Composable
private fun PayloadDialog(
    flight: FlightRecord,
    time: DateTimeFormatter,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.flights_close)) } },
        title = { Text(flight.title()) },
        text = {
            Column(
                modifier =
                    Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState())
                        .testTag(FLIGHTS_PAYLOAD_TAG),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Detail(stringResource(R.string.flights_time, time.format(Instant.ofEpochMilli(flight.occurredAtMs))))
                val payload = flight.payload
                if (payload == null) {
                    Note(stringResource(R.string.flights_payload_none))
                } else {
                    Note(stringResource(R.string.flights_payload_label))
                    val bytes = flight.payloadBytes
                    Detail(pluralStringResource(R.plurals.flights_payload_bytes, bytes.toInt(), bytes))
                    flight.payloadSha256?.let { Detail(stringResource(R.string.flights_payload_sha, it)) }
                    SelectionContainer {
                        Text(
                            text = payload,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun FlightRecord.title(): String =
    when (kind) {
        LedgerEventKind.AI_CALL, null ->
            task?.let { stringResource(it.labelRes()) } ?: stringResource(R.string.flights_task_unknown)
        LedgerEventKind.MODEL_DOWNLOAD -> stringResource(R.string.flights_kind_model_download)
        LedgerEventKind.CONFIG_FETCH -> stringResource(R.string.flights_kind_config_fetch)
        LedgerEventKind.CARD_SHARE -> stringResource(R.string.flights_kind_card_share)
    }

@Composable
private fun modeLabel(mode: String): String =
    when (mode) {
        "ONLY_ON_DEVICE" -> stringResource(R.string.flights_mode_only_on_device)
        "PREFER_ON_DEVICE" -> stringResource(R.string.flights_mode_prefer_on_device)
        "PREFER_IN_CLOUD" -> stringResource(R.string.flights_mode_prefer_in_cloud)
        "ONLY_IN_CLOUD" -> stringResource(R.string.flights_mode_only_in_cloud)
        else -> mode
    }

@StringRes
private fun AiTask.labelRes(): Int =
    when (this) {
        AiTask.CARD_EXTRACT -> R.string.flights_task_card_extract
        AiTask.REEL_SUMMARY -> R.string.flights_task_reel_summary
        AiTask.TRANSLATE -> R.string.flights_task_translate
        AiTask.SENSITIVITY_SCREEN -> R.string.flights_task_sensitivity_screen
        AiTask.CARD_CHAT -> R.string.flights_task_card_chat
        AiTask.QUERY_PLAN -> R.string.flights_task_query_plan
        AiTask.ANSWER -> R.string.flights_task_answer
        AiTask.QUIZ -> R.string.flights_task_quiz
        AiTask.TOPIC_DIGEST -> R.string.flights_task_topic_digest
        AiTask.MIRROR_NARRATIVE -> R.string.flights_task_mirror_narrative
        AiTask.WEEKLY_NARRATIVE -> R.string.flights_task_weekly_narrative
        AiTask.FRAME_DESCRIBE -> R.string.flights_task_frame_describe
    }

@StringRes
private fun AiEngine.labelRes(): Int =
    when (this) {
        AiEngine.NANO -> R.string.flights_engine_nano
        AiEngine.GEMMA -> R.string.flights_engine_gemma
        AiEngine.CLOUD -> R.string.flights_engine_cloud
        AiEngine.RULES -> R.string.flights_engine_rules
    }

@StringRes
private fun LedgerOutcome.labelRes(): Int =
    when (this) {
        LedgerOutcome.REQUESTED -> R.string.flights_outcome_requested
        LedgerOutcome.SERVED -> R.string.flights_outcome_served
        LedgerOutcome.FAILED -> R.string.flights_outcome_failed
        LedgerOutcome.DEFERRED -> R.string.flights_outcome_deferred
        LedgerOutcome.REFUSED -> R.string.flights_outcome_refused
    }

@Composable
private fun Heading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
}

@Composable
private fun Total(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun Detail(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Date and time in the phone's own locale and 12/24-hour choice, as the Consumed screen does it. */
@Composable
private fun rememberTimeFormat(): DateTimeFormatter {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val is24Hour = DateFormat.is24HourFormat(context)
    return remember(configuration, is24Hour) {
        val locale = configuration.locales.get(0) ?: Locale.getDefault()
        val skeleton = if (is24Hour) "MMMdHms" else "MMMdhms"
        DateTimeFormatter
            .ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
            .withZone(ZoneId.systemDefault())
    }
}

/** A byte count for people to read, with the same steps the web uses. */
internal fun formatBytes(
    bytes: Long,
    locale: Locale = Locale.getDefault(),
): String =
    when {
        bytes < KILO -> "$bytes B"
        bytes < KILO * KILO -> String.format(locale, "%.1f KB", bytes / KILO.toDouble())
        bytes < KILO * KILO * KILO -> String.format(locale, "%.1f MB", bytes / (KILO * KILO).toDouble())
        else -> String.format(locale, "%.1f GB", bytes / (KILO * KILO * KILO).toDouble())
    }

private const val KILO = 1000L

internal fun flightTag(seq: Long) = "flight_$seq"

internal const val FLIGHTS_LIST_TAG = "flights_list"
internal const val FLIGHTS_TOTALS_TAG = "flights_totals"
internal const val FLIGHTS_PAYLOAD_TAG = "flights_payload"
