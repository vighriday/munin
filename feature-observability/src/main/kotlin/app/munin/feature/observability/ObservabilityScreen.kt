package app.munin.feature.observability

import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.layout.PaddingValues
import app.munin.core.ui.component.QuietButton
import app.munin.core.ui.component.Panel
import androidx.compose.runtime.ReadOnlyComposable
import app.munin.core.ui.theme.MuninTheme
import app.munin.core.ui.theme.MuninType
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.observability.DeviceVitals
import app.munin.observability.model.AuditRecord
import app.munin.observability.model.ComponentStatus
import app.munin.observability.model.ComponentType
import app.munin.observability.model.DeviceSessionIdentity
import app.munin.observability.model.HealthState
import app.munin.observability.model.ObservabilitySnapshot
import app.munin.observability.model.Severity
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.Locale

/**
 * The single-pane "God View": one screen showing every running process,
 * its health, the device/session being scraped, headline counters, and the live audit
 * trail — end to end, nothing hidden. Every row is fed by a real telemetry signal; when a
 * component hasn't reported it shows as UNKNOWN rather than being omitted.
 *
 * On what is and is not translated here, see the header of `res/values/strings.xml`: the prose is,
 * the machine tokens (component / health / severity names, metric keys, device and session ids) are
 * not, because the panel exists so that what you read on screen is what you grep in the export.
 */
@Composable
fun ObservabilityScreen(viewModel: ObservabilityViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val onExport: () -> Unit = {
        scope.launch {
            val message =
                try {
                    val dir = AuditShare.exportDir(context)
                    val result = viewModel.exportAudit(dir, System.currentTimeMillis())
                    context.startActivity(AuditShare.shareIntent(context, result))
                    context.resources.getQuantityString(
                        R.plurals.god_view_export_done,
                        result.recordCount,
                        result.recordCount,
                        result.snapshot.name,
                    )
                } catch (e: Exception) {
                    context.getString(
                        R.string.god_view_export_failed,
                        e.message ?: e.javaClass.simpleName,
                    )
                }
            snackbar.showSnackbar(message)
        }
    }

    ObservabilityContent(state, onExport, snackbar)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ObservabilityContent(
    state: ObservabilityUiState,
    onExport: () -> Unit,
    snackbar: SnackbarHostState,
) {
    // Present-but-idle, never omitted (a design rule): every subsystem shows a row — its
    // live status if it has reported, else an IDLE placeholder. So the panel is never blank/broken.
    val components = displayComponents(state.snapshot.components)
    val overall = components.maxByOrNull { it.health.ordinal }?.health ?: HealthState.UNKNOWN
    val liveSignals = state.snapshot.components.isNotEmpty() || state.recentAudit.isNotEmpty()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HealthDot(overall, size = 12)
                        Text(
                            text = stringResource(R.string.god_view_title),
                            style = MaterialTheme.typography.headlineSmall,
                            // Padding, not a leading space in the string: `start` mirrors under a
                            // right-to-left layout and a space does not, so the RTL version of this
                            // bar would have put the gap on the wrong side of the title.
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                },
                actions = {
                    QuietButton(
                        onClick = onExport,
                        modifier = Modifier.testTag(EXPORT_TAG),
                    ) {
                        Text(stringResource(R.string.god_view_action_export))
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MuninTheme.colors.canvas,
                        scrolledContainerColor = MuninTheme.colors.canvas,
                    ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!liveSignals) {
                item { WaitingForTelemetry() }
            }

            item { SectionTitle(stringResource(R.string.god_view_section_identity)) }
            item { IdentityCard(state.snapshot.identity) }

            item { SectionTitle(stringResource(R.string.god_view_section_vitals)) }
            item { VitalsCard(state.vitals) }

            item { SectionTitle(stringResource(R.string.god_view_section_counters)) }
            item { CountersRow(state.snapshot, components.size) }

            item { SectionTitle(stringResource(R.string.god_view_section_actions)) }
            item { ActionInventoryCard(state.actions) }

            item { SectionTitle(stringResource(R.string.god_view_section_processes, components.size)) }
            items(components, key = { "${it.component}:${it.label}" }) { status ->
                ComponentCard(status)
            }

            item { SectionTitle(stringResource(R.string.god_view_section_audit, state.recentAudit.size)) }
            if (state.recentAudit.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.god_view_audit_empty),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            items(state.recentAudit, key = { it.seq }) { record ->
                AuditRow(record)
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        // A real heading, so a screen reader can jump between panel sections instead of listening
        // through every component row and audit line in order.
        modifier = Modifier.padding(top = 12.dp).semantics { heading() },
    )
}

@Composable
private fun VitalsCard(vitals: DeviceVitals) {
    // Resources are resolved through the Context rather than `stringResource` because these values
    // are assembled by small local helpers, and a local function cannot be composable. Reading
    // LocalConfiguration here keeps the recomposition dependency `stringResource` would have given
    // us, so a locale change still redraws the card.
    val context = LocalContext.current
    LocalConfiguration.current

    Panel(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        KeyValue(
            context.getString(R.string.god_view_vitals_capture),
            context.bool(
                vitals.capturing,
                R.string.god_view_vitals_capturing,
                R.string.god_view_vitals_capture_idle,
            ),
        )
        KeyValue(
            context.getString(R.string.god_view_vitals_thermal),
            context.getString(
                R.string.god_view_vitals_thermal_value,
                context.temp(vitals.cpuTempC),
                context.temp(vitals.gpuTempC),
                context.temp(vitals.socTempC),
            ),
        )
        KeyValue(
            context.getString(R.string.god_view_vitals_throttling),
            context.bool(
                vitals.throttling,
                R.string.god_view_vitals_throttling_yes,
                R.string.god_view_vitals_throttling_no,
            ),
        )
        KeyValue(
            context.getString(R.string.god_view_vitals_app_memory),
            context.getString(
                R.string.god_view_vitals_app_memory_value,
                context.mb(vitals.appPssMb),
                context.mb(vitals.appJavaHeapMb),
                context.mb(vitals.appNativeHeapMb),
            ),
        )
        KeyValue(context.getString(R.string.god_view_vitals_device_ram), context.ram(vitals))
        KeyValue(context.getString(R.string.god_view_vitals_battery), context.battery(vitals))
    }
}

/**
 * Honest rendering: a metric this device does not expose stays "—", never a fabricated number.
 *
 * The number itself is formatted with the display locale on purpose — a Spanish user reads "37,5",
 * not "37.5". That is the opposite of the rule for the machine tokens on this screen, and the
 * difference is the point: this is a quantity a person reads, not an identifier they will grep.
 */
private fun Context.temp(v: Float?): String =
    v?.let { getString(R.string.god_view_celsius, String.format(Locale.getDefault(), "%.1f", it)) }
        ?: unknown()

private fun Context.mb(v: Int?): String = v?.let { getString(R.string.god_view_megabytes, it) } ?: unknown()

private fun Context.unknown(): String = getString(R.string.god_view_value_unknown)

/** A tri-state flag: true, false, or "this device did not report it" — which is not the same as false. */
private fun Context.bool(
    v: Boolean?,
    yes: Int,
    no: Int,
): String =
    when (v) {
        true -> getString(yes)
        false -> getString(no)
        null -> unknown()
    }

private fun Context.ram(vitals: DeviceVitals): String {
    val avail = vitals.deviceRamAvailMb ?: return unknown()
    val line = getString(R.string.god_view_vitals_device_ram_value, mb(avail), mb(vitals.deviceRamTotalMb))
    return if (vitals.deviceLowMemory == true) line + getString(R.string.god_view_vitals_low_memory) else line
}

private fun Context.battery(vitals: DeviceVitals): String {
    val pct = vitals.batteryPct ?: return unknown()
    return getString(
        R.string.god_view_vitals_battery_value,
        getString(R.string.god_view_percent, pct),
        bool(vitals.charging, R.string.god_view_vitals_charging, R.string.god_view_vitals_on_battery),
        temp(vitals.batteryTempC),
    )
}

@Composable
private fun IdentityCard(identity: DeviceSessionIdentity) {
    val context = LocalContext.current
    LocalConfiguration.current
    val unknown = stringResource(R.string.god_view_value_unknown)

    Panel(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // The VALUES here are machine tokens — model, id, session — and stay verbatim. Only the
        // labels are localized.
        KeyValue(stringResource(R.string.god_view_identity_device), identity.deviceModel ?: unknown)
        KeyValue(stringResource(R.string.god_view_identity_device_id), identity.deviceId ?: unknown)
        KeyValue(stringResource(R.string.god_view_identity_android), identity.androidRelease ?: unknown)
        KeyValue(stringResource(R.string.god_view_identity_session), identity.sessionId ?: unknown)
        KeyValue(
            stringResource(R.string.god_view_identity_foreground),
            identity.foregroundApp?.let {
                context.getString(
                    R.string.god_view_identity_foreground_value,
                    it,
                    identity.foregroundPackage ?: context.getString(R.string.god_view_value_unknown_short),
                )
            } ?: unknown,
        )
        KeyValue(
            stringResource(R.string.god_view_identity_adapter),
            identity.activeAdapter?.let {
                context.getString(
                    R.string.god_view_identity_adapter_value,
                    it,
                    identity.adapterVersion ?: context.getString(R.string.god_view_value_unknown_short),
                )
            } ?: unknown,
        )
        if (identity.grants.isNotEmpty()) {
            KeyValue(
                stringResource(R.string.god_view_identity_grants),
                identity.grants.entries.joinToString(stringResource(R.string.god_view_grant_separator)) {
                    // `.toString()` is not redundant: grants are Map<String, Boolean>, and handing a
                    // Boolean to a %s only works because Java's Formatter falls back to toString.
                    // Converting here keeps the call honest about what the format string expects.
                    context.getString(R.string.god_view_metric_pair, it.key, it.value.toString())
                },
            )
        }
    }
}

@Composable
private fun CountersRow(
    snapshot: ObservabilitySnapshot,
    componentCount: Int,
) {
    val data = snapshot.counters["data.total"] ?: 0L
    val lifecycle = snapshot.counters["kind.LIFECYCLE"] ?: 0L
    val stages = snapshot.counters["kind.STAGE"] ?: 0L
    Panel {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Counter(stringResource(R.string.god_view_counter_data), data)
            Counter(stringResource(R.string.god_view_counter_stages), stages)
            Counter(stringResource(R.string.god_view_counter_lifecycle), lifecycle)
            Counter(stringResource(R.string.god_view_counter_components), componentCount.toLong())
        }
    }
}

@Composable
private fun WaitingForTelemetry() {
    Panel(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.god_view_waiting_title), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(R.string.god_view_waiting_body),
            style = MaterialTheme.typography.bodySmall,
            color = MuninTheme.colors.inkSoft,
        )
    }
}

/**
 * Every [ComponentType] shown exactly once: its live status if it has reported, else an IDLE
 * placeholder. Keeps the rule that the panel shows every process present-but-idle, never omitted.
 */
private fun displayComponents(live: List<ComponentStatus>): List<ComponentStatus> {
    val byComponent = live.groupBy { it.component }
    return ComponentType.entries.flatMap { c -> byComponent[c] ?: listOf(idlePlaceholder(c)) }
}

private fun idlePlaceholder(component: ComponentType): ComponentStatus =
    ComponentStatus(
        component = component,
        // Locale-independent by construction: Kotlin's `lowercase()` is Locale.ROOT, unlike the
        // deprecated `toLowerCase()`. This is a key that must match the export, not display text.
        label = component.name.lowercase(),
        health = HealthState.IDLE,
        lastMessage = null,
        lastSeen = Instant.EPOCH,
        eventCount = 0L,
        metrics = emptyMap(),
    )

/**
 * One counter in the summary row.
 *
 * Merged into a single node: a big number stacked over its label is two separate stops for a screen
 * reader, so a row of four counters becomes eight fragments of alternating numbers and words with
 * nothing tying any pair together — the same failure the Mirror's stat rows had.
 *
 * The spoken form is a format resource rather than a concatenation, so a translator controls where
 * the number sits relative to the label instead of being handed English word order.
 */
@Composable
private fun Counter(
    label: String,
    value: Long,
) {
    val spoken = stringResource(R.string.god_view_counter_description, label, value)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = spoken },
    ) {
        Text(text = value.toString(), style = MaterialTheme.typography.titleLarge)
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MuninTheme.colors.inkFaint)
    }
}

@Composable
private fun ComponentCard(status: ComponentStatus) {
    Panel() {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            // Spacing via the layout rather than leading spaces inside each string: the old form
            // did not mirror under RTL and left translators with padding baked into their copy.
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HealthDot(status.health, size = 10)
            Text(
                text = status.component.name,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = SEPARATOR,
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                text = status.health.name,
                style = MaterialTheme.typography.labelMedium,
                color = healthColor(status.health),
            )
        }
        status.lastMessage?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (status.metrics.isNotEmpty()) {
            val pair = stringResource(R.string.god_view_metric_pair)
            Text(
                text =
                    status.metrics.entries.joinToString(stringResource(R.string.god_view_metric_separator)) {
                        pair.format(it.key, it.value)
                    },
                // Counts and byte totals: the one place the mono face belongs.
                style = MuninType.code,
                color = MuninTheme.colors.inkSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text =
                pluralStringResource(
                    R.plurals.god_view_component_events,
                    status.eventCount.toInt(),
                    status.eventCount,
                ),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun AuditRow(record: AuditRecord) {
    val severity = stringResource(R.string.god_view_severity_description, record.severity.name.lowercase())
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(severityColor(record.severity))
                    .semantics { contentDescription = severity },
        )
        Text(
            text = record.component.name,
            style = MaterialTheme.typography.labelSmall,
        )
        Text(
            text = record.message ?: record.label,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun KeyValue(
    key: String,
    value: String,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = key,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HealthDot(
    health: HealthState,
    size: Int,
) {
    // A11y: the dot conveys health by COLOR alone, invisible to TalkBack and
    // indistinguishable for red/green color-blind users. A semantics contentDescription announces the
    // state name so the "God View must never lie" rule holds for assistive users too.
    val description = stringResource(R.string.god_view_health_description, health.name.lowercase())
    Box(
        modifier =
            Modifier
                .size(size.dp)
                .clip(CircleShape)
                .background(healthColor(health))
                .semantics { contentDescription = description },
    )
}

/** Between a component name and its state. A symbol, so it is not a translatable string. */
private const val SEPARATOR = "·"

internal const val EXPORT_TAG = "god_view_export"

/**
 * Health in Munin's neutral scale: ink for healthy, the danger color for anything wrong, faint for
 * idle or unknown. Blue and amber are kept for where data went, so they never mark health. The state
 * is also spelled out beside every dot, so color is never the only signal.
 */
@Composable
@ReadOnlyComposable
private fun healthColor(health: HealthState): Color =
    when (health) {
        HealthState.HEALTHY -> MuninTheme.colors.ink
        HealthState.IDLE -> MuninTheme.colors.inkFaint
        HealthState.DEGRADED -> MuninTheme.colors.danger
        HealthState.FAILED -> MuninTheme.colors.danger
        HealthState.STOPPED -> MuninTheme.colors.inkSoft
        HealthState.UNKNOWN -> MuninTheme.colors.lineStrong
    }

@Composable
@ReadOnlyComposable
private fun severityColor(severity: Severity): Color =
    when (severity) {
        Severity.DEBUG -> MuninTheme.colors.lineStrong
        Severity.INFO -> MuninTheme.colors.inkFaint
        Severity.WARN -> MuninTheme.colors.ink
        Severity.ERROR -> MuninTheme.colors.danger
    }
