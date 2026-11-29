package app.munin.feature.observability

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.ui.component.MuninTopBar
import app.munin.core.ui.component.SampleChip
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.theme.MuninTheme
import app.munin.vault.CaptureSession
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The God View "Consumed" panel: what you watched, grouped **app → session
 * (timestamped) → reels newest-first**, read live from the encrypted Vault. Nothing merges across
 * apps; each session is its own timestamped block. Honest empty state when nothing is captured yet.
 *
 * Despite living in the observability module this is not a diagnostic surface — it is the answer to
 * "what did I watch", and it is fully localized. See `res/values/strings.xml`.
 */
@Composable
fun ConsumedScreen(
    onReplaySession: (String) -> Unit,
    viewModel: ConsumedViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ConsumedContent(state, onReplaySession)
}

@Composable
internal fun ConsumedContent(
    state: ConsumedUiState,
    onReplaySession: (String) -> Unit = {},
) {
    // The SET of session ids whose expand/collapse the user has FLIPPED from the default (newest
    // expanded, rest collapsed). rememberSaveable so the choice survives rotation +
    // process-death restore — a Set<String> is Saveable out of the box, unlike a mutableStateMapOf.
    var flipped by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val formats = rememberConsumedFormats()

    Scaffold(topBar = { MuninTopBar(stringResource(R.string.consumed_title)) }) { padding ->
        if (state.groups.isEmpty()) {
            EmptyState(Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.groups.forEach { app ->
                item(key = "app-${app.appName}") { AppHeader(app.appName, app.sessions.sumOf { it.reels.size }) }
                app.sessions.forEachIndexed { index, session ->
                    val key = session.session.id.value
                    // Default: newest session (index 0) expanded, the rest collapsed. A key in `flipped`
                    // inverts that default (so the user can expand an old session OR collapse the newest).
                    val defaultCollapsed = index != 0
                    val isCollapsed = defaultCollapsed != (key in flipped)
                    item(key = "sess-$key") {
                        SessionHeader(session, isCollapsed, formats) {
                            // Toggle = flip this key's membership in the flipped set (invert its default).
                            flipped = if (key in flipped) flipped - key else flipped + key
                        }
                    }
                    if (!isCollapsed) {
                        items(session.reels, key = { it.id.value }) { reel -> ReelRow(reel, formats) }
                        // Re-scroll this session as an annotated feed.
                        item(key = "replay-$key") {
                            TextButton(
                                onClick = { onReplaySession(key) },
                                modifier = Modifier.testTag(replayTag(key)),
                            ) {
                                Text(stringResource(R.string.consumed_replay_session))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The date and time formats to render this panel with.
 *
 * Both were previously fixed patterns held in top-level `val`s — `HH:mm` and `MMM d` — which is wrong
 * three times over. `HH` forces a 24-hour clock onto a user whose phone is set to 12-hour, so every
 * other app on the device says "2:30 PM" and this one says "14:30". `MMM d` forces month-before-day,
 * which is the minority convention worldwide and simply reads as a mistake in most locales. And being
 * top-level `val`s they were built once at class-init, so even a correct pattern would have been
 * frozen to whatever locale the process happened to start in.
 *
 * [DateFormat.getBestDateTimePattern] takes a *skeleton* — which fields to show, not their order —
 * and returns the pattern that locale actually uses. The 12/24-hour choice is the user's system
 * setting, which the locale alone does not carry, so it is read separately and keyed into the
 * `remember` alongside the configuration.
 */
@Composable
private fun rememberConsumedFormats(): ConsumedFormats {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val is24Hour = DateFormat.is24HourFormat(context)
    return remember(configuration, is24Hour) {
        val locale = configuration.locales.get(0) ?: Locale.getDefault()
        ConsumedFormats(
            time = localized(locale, if (is24Hour) "Hm" else "hm"),
            day = localized(locale, "MMMd"),
        )
    }
}

/** Internal so the pattern choice can be pinned directly, without rendering a screen to see it. */
internal fun localized(
    locale: Locale,
    skeleton: String,
): DateTimeFormatter = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)

private data class ConsumedFormats(
    val time: DateTimeFormatter,
    val day: DateTimeFormatter,
)

@Composable
private fun AppHeader(
    app: String,
    totalReels: Int,
) {
    Text(
        text = pluralStringResource(R.plurals.consumed_app_header, totalReels, app, totalReels),
        style = MaterialTheme.typography.headlineSmall,
        // A real heading, so a screen reader can jump app-to-app instead of through every reel.
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun SessionHeader(
    group: ConsumedUiState.SessionGroup,
    isCollapsed: Boolean,
    formats: ConsumedFormats,
    onToggle: () -> Unit,
) {
    val s = group.session
    val state =
        stringResource(
            if (isCollapsed) R.string.consumed_session_collapsed else R.string.consumed_session_expanded,
        )
    Surface(
        shape = MuninShape.control,
        color = if (isCollapsed) MuninTheme.colors.surface else MuninTheme.colors.well,
        border = BorderStroke(1.dp, MuninTheme.colors.line),
        modifier =
            Modifier
                .fillMaxWidth()
                // Role.Button + a state description: the card was already clickable, but it announced
                // nothing about being a toggle or about what tapping it did, so a screen-reader user
                // pressed it and heard no change at all.
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = state }
                .testTag(sessionTag(s.id.value)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text =
                    stringResource(
                        R.string.consumed_session_header,
                        dayLabel(s.startedAtMs, formats.day),
                        timeRange(s, formats.time),
                    ),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text =
                    stringResource(
                        if (s.isActive) R.string.consumed_session_count_active else R.string.consumed_session_count,
                        group.reels.size,
                    ),
                style = MaterialTheme.typography.labelMedium,
                color = MuninTheme.colors.inkFaint,
            )
        }
    }
}

@Composable
private fun ReelRow(
    reel: WatchSpan,
    formats: ConsumedFormats,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = formats.time.format(reel.enterAt.atZone(ZoneId.systemDefault())),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MuninTheme.colors.inkFaint,
            modifier = Modifier.padding(top = 2.dp),
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            val title =
                listOfNotNull(reel.creatorHandle, reel.captionText)
                    .joinToString(stringResource(R.string.consumed_reel_title_separator))
                    .ifBlank { stringResource(R.string.consumed_untitled_reel) }
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = reelStats(reel),
                style = MaterialTheme.typography.labelSmall,
                color = MuninTheme.colors.inkFaint,
            )
            if (reel.sourceApp == SourceApp.SAMPLE) {
                SampleChip(modifier = Modifier.padding(top = 2.dp).testTag(sampleChipTag(reel.id.value)))
            }
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp).testTag(EMPTY_TAG),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.consumed_empty_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.consumed_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MuninTheme.colors.inkSoft,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The one-line summary under a reel.
 *
 * The dwell bucket is an enum name and stays untranslated, matching the rest of the panel; the score
 * is formatted with the display locale, because it is a quantity a person reads rather than a token
 * they will grep.
 */
@Composable
private fun reelStats(reel: WatchSpan): String =
    stringResource(
        R.string.consumed_reel_stats,
        formatDwell(reel.dwellMs),
        reel.attention.dwellBucket.name.lowercase(),
        String.format(Locale.getDefault(), "%.2f", reel.attention.score),
    )

/** Sub-second dwell prints as ms (a real signal); a "0s" would erase it. */
@Composable
private fun formatDwell(dwellMs: Long): String =
    if (dwellMs < MILLIS_PER_SECOND) {
        stringResource(R.string.consumed_dwell_ms, dwellMs)
    } else {
        stringResource(R.string.consumed_dwell_s, dwellMs / MILLIS_PER_SECOND)
    }

@Composable
private fun timeRange(
    s: CaptureSession,
    time: DateTimeFormatter,
): String {
    val zone = ZoneId.systemDefault()
    val start = time.format(Instant.ofEpochMilli(s.startedAtMs).atZone(zone))
    val end =
        s.endedAtMs?.let { time.format(Instant.ofEpochMilli(it).atZone(zone)) }
            ?: stringResource(R.string.consumed_time_now)
    return stringResource(R.string.consumed_time_range, start, end)
}

/** "Today" / "Yesterday" / a localized short date, so sessions from different days are never confused. */
@Composable
private fun dayLabel(
    startedAtMs: Long,
    day: DateTimeFormatter,
): String {
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(startedAtMs).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when (date) {
        today -> stringResource(R.string.consumed_day_today)
        today.minusDays(1) -> stringResource(R.string.consumed_day_yesterday)
        else -> day.format(date)
    }
}

private const val MILLIS_PER_SECOND = 1_000L

internal const val EMPTY_TAG = "consumed_empty"

internal fun sessionTag(sessionId: String) = "consumed_session_$sessionId"

internal fun replayTag(sessionId: String) = "consumed_replay_$sessionId"

internal fun sampleChipTag(spanId: String) = "consumed_sample_$spanId"
