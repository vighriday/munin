package app.munin.core.ui.component

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.munin.core.model.ConfidenceBand

/**
 * The pure, JVM-testable heart of [ConfidenceChip] — maps a band to its chip label under the
 * under-claim discipline. HIGH renders plain (no chip); MEDIUM is soft ("inferred");
 * LOW carries the quarantined-disclosure label; SUPPRESSED never surfaces. A `null` means "render
 * no chip" — the caller shows the value plain (HIGH) or drops it entirely (SUPPRESSED).
 */
fun chipLabelFor(band: ConfidenceBand): String? =
    when (band) {
        ConfidenceBand.HIGH -> null
        ConfidenceBand.MEDIUM -> "inferred"
        ConfidenceBand.LOW -> "low confidence"
        ConfidenceBand.SUPPRESSED -> null
    }

/**
 * A small, muted Material 3 pill labelling a field's confidence band. Renders nothing when
 * [chipLabelFor] is `null` (HIGH facts read plain; SUPPRESSED never appears). Tertiary/soft tone so
 * it reads as a qualifier, not an alarm.
 */
@Composable
fun ConfidenceChip(
    band: ConfidenceBand,
    modifier: Modifier = Modifier,
) {
    val label = chipLabelFor(band) ?: return
    MutedPill(label = label, modifier = modifier)
}

/** The muted pill [ConfidenceChip] and [SampleChip] share, so a qualifier always looks like one. */
@Composable
internal fun MutedPill(
    label: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
