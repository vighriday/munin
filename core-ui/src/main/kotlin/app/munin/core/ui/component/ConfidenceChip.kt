package app.munin.core.ui.component

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.munin.core.model.ConfidenceBand
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.theme.MuninTheme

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
 * A quiet qualifier after a value, labelling its confidence band: faint text in a hairline frame,
 * so it reads as a footnote, not an alarm. Renders nothing when [chipLabelFor] is `null` (HIGH facts
 * read plain; SUPPRESSED never appears).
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
    Text(
        text = label,
        modifier =
            modifier
                .border(1.dp, MuninTheme.colors.line, MuninShape.tag)
                .padding(horizontal = 6.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MuninTheme.colors.inkFaint,
    )
}
