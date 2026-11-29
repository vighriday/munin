package app.munin.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.munin.core.model.Asserted
import app.munin.core.model.CardField
import app.munin.core.model.CardKind
import app.munin.core.model.CardTranslation
import app.munin.core.model.ConfidenceBand
import app.munin.core.model.MemoryId
import app.munin.core.ui.R
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.theme.MuninTheme
import java.util.Locale
import app.munin.core.model.Card as CardModel

/**
 * The shared Card surface: a reel's typed knowledge rendered under the under-claim discipline
 * HIGH values read plain, MEDIUM values read soft with an "inferred" chip, LOW values
 * are quarantined behind an expandable "low confidence" disclosure (never inline), and SUPPRESSED
 * values are dropped defensively. A [ProvenanceChip] says what made the card and where it ran, and a
 * [ProvenanceLink] at the bottom taps back to where the reel was watched, so every claim keeps a receipt.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KnowledgeCard(
    card: CardModel,
    /** Opens the card's source. Null shows no link, for a card whose source can't be opened. */
    onOpenSource: ((MemoryId) -> Unit)?,
    modifier: Modifier = Modifier,
    /** The link's words, saying where it goes. */
    sourceLabel: String? = null,
    /**
     * Reject one extracted value as wrong (the user can always confirm or reject a value).
     * Null (the default) renders the Card read-only, so the surfaces that merely display a Card
     * are unchanged and only the screen that owns the memory offers to change it.
     */
    onRejectValue: ((fieldKey: String, value: String) -> Unit)? = null,
    /** The Translate button, for a card whose caption isn't English and has no translation yet. */
    translate: TranslateOffer? = null,
) {
    Panel(modifier = modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (card.title != null) {
                Text(
                    text = kindLabel(card.kind),
                    style = MaterialTheme.typography.labelMedium,
                    color = MuninTheme.colors.inkFaint,
                )
            }
            Text(
                text = card.title ?: kindLabel(card.kind),
                style = MaterialTheme.typography.headlineSmall,
                color = MuninTheme.colors.ink,
            )
        }

        card.fields.forEach { field -> FieldBlock(field, onRejectValue) }

        val sources = card.outputSources()
        if (sources.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sources.forEach { source -> ProvenanceChip(source) }
            }
        }

        val translation = card.translation
        if (translation != null) {
            TranslationBlock(translation)
        } else if (translate != null) {
            TranslateAction(translate)
        }

        if (onOpenSource != null) {
            ProvenanceLink(
                onClick = { onOpenSource(card.memoryId) },
                modifier = Modifier.offset(x = (-12).dp),
                label = sourceLabel ?: stringResource(R.string.provenance_from_this_reel),
            )
        }
    }
}

/** What the card's Translate button shows and does. */
@Immutable
data class TranslateOffer(
    val translating: Boolean,
    /** The last attempt found no engine that could translate it. */
    val unavailable: Boolean,
    val onTranslate: () -> Unit,
)

/** The caption in English beside the creator's original words, with the engine that translated it. */
@Composable
private fun TranslationBlock(translation: CardTranslation) {
    val language = remember(translation.sourceLanguage) { languageName(translation.sourceLanguage) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Hairline()
        Text(
            text = stringResource(R.string.card_translated_from, language),
            modifier = Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.titleMedium,
        )
        translation.english.value?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MuninTheme.colors.inkSoft)
        }
        Text(
            text = stringResource(R.string.card_original_caption),
            style = MaterialTheme.typography.labelMedium,
            color = MuninTheme.colors.inkFaint,
        )
        Text(
            text = translation.original,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(MuninTheme.colors.well, MuninShape.control)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MuninTheme.colors.inkSoft,
        )
        ProvenanceChip(translation.english.provenance.outputSource())
    }
}

@Composable
private fun TranslateAction(offer: TranslateOffer) {
    if (offer.translating) {
        Text(
            text = stringResource(R.string.card_translating),
            style = MaterialTheme.typography.labelMedium,
            color = MuninTheme.colors.inkSoft,
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SecondaryButton(onClick = offer.onTranslate) { Text(stringResource(R.string.card_translate)) }
        if (offer.unavailable) {
            Text(
                text = stringResource(R.string.card_translate_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MuninTheme.colors.inkFaint,
            )
        }
    }
}

/** A BCP 47 code as a language name in the reader's own language, such as "Hindi" or "hindi". */
private fun languageName(code: String): String =
    Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault()).ifBlank { code }

/**
 * One field's key + its values. Values split by band: HIGH/MEDIUM render inline (MEDIUM soft +
 * "inferred" chip), LOW values are collected into a collapsed disclosure, SUPPRESSED are dropped.
 */
@Composable
private fun FieldBlock(
    field: CardField,
    onRejectValue: ((fieldKey: String, value: String) -> Unit)?,
) {
    val inline = field.values.filter { it.band == ConfidenceBand.HIGH || it.band == ConfidenceBand.MEDIUM }
    val low = field.values.filter { it.band == ConfidenceBand.LOW }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Hairline()
        Text(
            text = field.key,
            modifier = Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.titleMedium,
            color = MuninTheme.colors.ink,
        )
        inline.forEach { value -> ValueRow(value, field.key, onRejectValue) }
        if (low.isNotEmpty()) {
            LowConfidenceDisclosure(low, field.key, onRejectValue)
        }
    }
}

/** A single asserted value with its confidence chip after it (HIGH plain, MEDIUM soft + chip). */
@Composable
private fun ValueRow(
    value: Asserted<String>,
    fieldKey: String,
    onRejectValue: ((fieldKey: String, value: String) -> Unit)?,
) {
    val text = value.value ?: return
    val soft = value.band == ConfidenceBand.MEDIUM
    val rejectDescription = stringResource(R.string.card_value_reject_description, text)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyMedium,
            color = if (soft) MuninTheme.colors.inkFaint else MuninTheme.colors.inkSoft,
        )
        ConfidenceChip(value.band)
        if (onRejectValue != null) {
            // Labelled with the value it acts on. A row of identical "Wrong" buttons down a Card
            // would leave a screen-reader user unable to tell which claim they were rejecting —
            // the same defect the Revisit queue had, where the ambiguous action was destructive.
            Text(
                text = stringResource(R.string.card_value_reject),
                modifier =
                    Modifier
                        .clickable { onRejectValue(fieldKey, text) }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .semantics {
                            contentDescription = rejectDescription
                        }
                        .testTag(rejectTag(text)),
                style = MaterialTheme.typography.labelMedium,
                color = MuninTheme.colors.danger,
                textDecoration = TextDecoration.Underline,
            )
        }
    }
}

/** Test handle for the per-value reject action. */
fun rejectTag(value: String) = "reject_$value"

/**
 * The LOW-confidence quarantine: values below the assert threshold are hidden by default behind a
 * tappable "low confidence" header, surfaced only on explicit expand (never inline).
 */
@Composable
private fun LowConfidenceDisclosure(
    values: List<Asserted<String>>,
    fieldKey: String,
    onRejectValue: ((fieldKey: String, value: String) -> Unit)?,
) {
    // Saveable so the disclosure does not silently re-close on every rotation or fold.
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = if (expanded) "Hide low confidence" else "Show ${values.size} low confidence",
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MuninTheme.colors.inkFaint,
            textDecoration = TextDecoration.Underline,
        )
        if (expanded) {
            values.forEach { value -> ValueRow(value, fieldKey, onRejectValue) }
        }
    }
}

private fun kindLabel(kind: CardKind): String =
    when (kind) {
        CardKind.RECIPE -> "Recipe"
        CardKind.WORKOUT -> "Workout"
        CardKind.PRODUCT -> "Product"
        CardKind.PLACE -> "Place"
        CardKind.TUTORIAL -> "Tutorial"
        CardKind.OPINION -> "Opinion"
        CardKind.GENERIC -> "Note"
    }
