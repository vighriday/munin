package app.munin.core.ui.component

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.munin.core.model.Card
import app.munin.core.model.ConfidenceBand
import app.munin.core.model.Provenance
import app.munin.core.routing.AiEngine
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.ReasonCode
import app.munin.core.ui.R
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.theme.MuninTheme

private const val GEMMA_4_MODEL_PREFIX = "gemma-4"

/** What made one piece of output, what the cloud received if it was involved, and why it ran there. */
@Immutable
data class AiOutputSource(
    val engine: AiEngine,
    val modelId: String? = null,
    /** What the cloud received, for [AiEngine.CLOUD]. */
    val sentOrigin: DataOrigin? = null,
    val reasons: List<ReasonCode> = emptyList(),
)

/** The source a stored field's provenance records. A field is always made from the creator's words. */
fun Provenance.outputSource(): AiOutputSource {
    val engine = AiEngine.of(runnerTier, modelId)
    return AiOutputSource(
        engine = engine,
        modelId = modelId,
        sentOrigin = DataOrigin.CREATOR_TEXT.takeIf { engine == AiEngine.CLOUD },
        reasons = routingReasons.mapNotNull { name -> ReasonCode.entries.firstOrNull { it.name == name } },
    )
}

/** One source per label for everything this card shows, with the reasons of its fields joined. */
fun Card.outputSources(): List<AiOutputSource> =
    fields
        .flatMap { it.values }
        .filter { it.band != ConfidenceBand.SUPPRESSED }
        .map { it.provenance.outputSource() }
        .groupBy { it.labelRes() }
        .map { (_, group) -> group.first().copy(reasons = group.flatMap { it.reasons }.distinct()) }
        .sortedBy { it.engine.ordinal }

/** The chip's words: what ran, and where. */
@StringRes
fun AiOutputSource.labelRes(): Int =
    when (engine) {
        AiEngine.NANO -> R.string.ai_source_nano
        // A stored on-device field with no model id came from an engine the bridge didn't name, so the
        // chip claims no particular model.
        AiEngine.GEMMA ->
            when {
                modelId == null -> R.string.ai_source_on_device
                modelId.startsWith(GEMMA_4_MODEL_PREFIX) -> R.string.ai_source_gemma_4
                else -> R.string.ai_source_gemma
            }
        AiEngine.RULES -> R.string.ai_source_rules
        AiEngine.CLOUD ->
            when (sentOrigin) {
                DataOrigin.USER_AGGREGATE -> R.string.ai_source_cloud_totals
                DataOrigin.USER_PRIVATE -> R.string.ai_source_cloud_question
                else -> R.string.ai_source_cloud_creator
            }
    }

@StringRes
private fun AiOutputSource.summaryRes(): Int =
    when (engine) {
        AiEngine.NANO, AiEngine.GEMMA -> R.string.ai_source_summary_on_device
        AiEngine.RULES -> R.string.ai_source_summary_rules
        AiEngine.CLOUD ->
            when (sentOrigin) {
                DataOrigin.USER_AGGREGATE -> R.string.ai_source_summary_cloud_totals
                DataOrigin.USER_PRIVATE -> R.string.ai_source_summary_cloud_question
                else -> R.string.ai_source_summary_cloud_creator
            }
    }

/** The sentence for a routing reason. Exhaustive, so a new reason can't ship without one. */
@StringRes
fun ReasonCode.sentenceRes(): Int =
    when (this) {
        ReasonCode.STAYED_PRIVATE_DATA -> R.string.reason_stayed_private_data
        ReasonCode.STAYED_SENSITIVE -> R.string.reason_stayed_sensitive
        ReasonCode.STAYED_PERSONAL -> R.string.reason_stayed_personal
        ReasonCode.STAYED_UNKNOWN_SENSITIVITY -> R.string.reason_stayed_unknown_sensitivity
        ReasonCode.STAYED_PIXELS -> R.string.reason_stayed_pixels
        ReasonCode.STAYED_SEALED -> R.string.reason_stayed_sealed
        ReasonCode.SCREENED_ON_DEVICE -> R.string.reason_screened_on_device
        ReasonCode.REFUSED_EXCLUDED -> R.string.reason_refused_excluded
        ReasonCode.ON_DEVICE_PREFERRED -> R.string.reason_on_device_preferred
        ReasonCode.CLOUD_TRANSLATION -> R.string.reason_cloud_translation
        ReasonCode.CLOUD_NANO_LANGUAGE -> R.string.reason_cloud_nano_language
        ReasonCode.CLOUD_TOO_LONG -> R.string.reason_cloud_too_long
        ReasonCode.CLOUD_NO_ON_DEVICE_MODEL -> R.string.reason_cloud_no_on_device_model
        ReasonCode.CLOUD_CHAT -> R.string.reason_cloud_chat
        ReasonCode.CLOUD_MINIMIZED_BOOST -> R.string.reason_cloud_minimized_boost
        ReasonCode.CLOUD_ON_DEVICE_FAILED -> R.string.reason_cloud_on_device_failed
        ReasonCode.CLOUD_UNAVAILABLE -> R.string.reason_cloud_unavailable
        ReasonCode.SCREEN_BEFORE_CLOUD -> R.string.reason_screen_before_cloud
        ReasonCode.RULES_NO_MODEL -> R.string.reason_rules_no_model
        ReasonCode.DEFERRED_TO_FOREGROUND -> R.string.reason_deferred_to_foreground
    }

/**
 * Says what made a piece of output and where it ran. Tapping it explains what was sent, if anything,
 * and why the privacy router ran it there.
 */
@Composable
fun ProvenanceChip(
    source: AiOutputSource,
    modifier: Modifier = Modifier,
) {
    var explaining by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(source.labelRes())
    val description = stringResource(R.string.ai_source_open, label)
    val tone = source.tone()
    Surface(
        onClick = { explaining = true },
        modifier =
            modifier.semantics {
                contentDescription = description
                role = Role.Button
            },
        shape = MuninShape.tag,
        color = tone.wash,
        contentColor = tone.text,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 28.dp).padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).background(tone.mark, CircleShape))
            Text(text = label, style = MaterialTheme.typography.labelMedium)
        }
    }
    if (explaining) ProvenanceExplanation(source, tone, onDismiss = { explaining = false })
}

/** The chip's colors: blue where the work stayed on this device, amber where it left, neutral for rules. */
private class SourceTone(
    val text: Color,
    val mark: Color,
    val wash: Color,
)

@Composable
private fun AiOutputSource.tone(): SourceTone {
    val colors = MuninTheme.colors
    return when (engine) {
        AiEngine.NANO, AiEngine.GEMMA -> SourceTone(colors.stayed, colors.stayedMark, colors.stayedWash)
        AiEngine.CLOUD -> SourceTone(colors.left, colors.leftMark, colors.leftWash)
        AiEngine.RULES -> SourceTone(colors.inkSoft, colors.inkFaint, colors.well)
    }
}

@Composable
private fun ProvenanceExplanation(
    source: AiOutputSource,
    tone: SourceTone,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_source_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(source.labelRes()),
                    style = MaterialTheme.typography.titleSmall,
                    color = tone.text,
                )
                Text(stringResource(source.summaryRes()), color = MuninTheme.colors.inkSoft)
                source.reasons.forEach { reason ->
                    Text(stringResource(reason.sentenceRes()), color = MuninTheme.colors.inkSoft)
                }
            }
        },
        confirmButton = {
            QuietButton(onClick = onDismiss) { Text(stringResource(R.string.ai_source_close)) }
        },
    )
}
