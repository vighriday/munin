package app.munin.feature.knowledge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.munin.core.model.MemoryObject
import app.munin.feature.knowledge.R

// Shared presentational helpers for the Creator / Topic / Entity pages — a tappable memory row and a
// wrapping chip row. Styling stays on MaterialTheme; no hardcoded colors or fonts.

/** A single memory rendered as a tappable card; the tap drills into that memory's Card. */
@Composable
fun MemoryRow(
    memory: MemoryObject,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth(), onClick = onClick) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = memoryTitle(memory),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = memorySubtitle(memory)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * A wrapping row of read-only chips (topics, creators) — no action, just context.
 *
 * These are `enabled = false` rather than chips with an empty `onClick`. A chip that takes a click
 * handler is announced as a button whatever the handler does, so an empty one invites a screen-reader
 * user to activate something that has never done anything.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabelChips(
    labels: List<String>,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEach { label ->
            SuggestionChip(onClick = {}, enabled = false, label = { Text(label) })
        }
    }
}

/** A wrapping row of tappable chips — each drills into its own page via [onClick]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClickableChips(
    labels: List<String>,
    onClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEach { label ->
            AssistChip(
                onClick = { onClick(label) },
                label = { Text(label) },
                border = AssistChipDefaults.assistChipBorder(enabled = true),
            )
        }
    }
}

/**
 * The best available title.
 *
 * `@Composable` for a reason that is easy to miss: as a plain function it could not reach a string
 * resource, so its fallback stayed a hardcoded English literal straight through the localization pass. Being
 * unable to translate is what made it invisible.
 */
@Composable
private fun memoryTitle(memory: MemoryObject): String =
    memory.summary?.value
        ?: memory.topic?.value
        ?: memory.creator?.handle
        ?: stringResource(R.string.knowledge_untitled)

@Composable
private fun memorySubtitle(memory: MemoryObject): String? {
    val handle = memory.creator?.handle
    val topic = memory.topic?.value
    return when {
        // The separator is a resource too: joining with a literal "·" is the same untranslatable
        // concatenation, and a middot is read aloud as punctuation.
        handle != null && topic != null -> stringResource(R.string.knowledge_subtitle, handle, topic)
        handle != null -> handle
        topic != null -> topic
        else -> null
    }
}
