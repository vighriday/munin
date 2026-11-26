package app.munin.vault.internal

import app.munin.core.database.entity.CardFieldEntity
import app.munin.core.model.Asserted
import app.munin.core.model.Card
import app.munin.core.model.CardField
import app.munin.core.model.CardKind
import app.munin.core.model.CardTranslation
import app.munin.core.model.Confidence
import app.munin.core.model.ConfidenceBand
import app.munin.core.model.MemoryId
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SignalState
import java.time.Instant

// Boundary mapping between the persisted `card_field` rows and the domain `Card` read-model. Mirrors
// MemoryMapper's per-field provenance rehydration: each row's flattened prov columns are rebuilt into a
// real `Asserted<String>`, so the Card UI honors the under-claim discipline per field
// instead of fabricating a fixed provenance stub.

/** Joins the router's reason codes in the columns that store them. */
internal const val REASON_SEPARATOR = ","

/**
 * Fold a memory's `card_field` rows into a [Card], or null when there are none (an honest absence — the
 * memory has no persisted typed structure). The Card's [Card.kind] is the single dominant `card_kind`
 * across the rows; a mix (or an unrecognized kind) collapses to [CardKind.GENERIC]. Rows are grouped by
 * `field_key` into a [CardField], and each field's values are ordered by `list_index`.
 */
internal fun List<CardFieldEntity>.toCard(memoryId: MemoryId): Card? {
    // A translation sits beside the card: it is never a field and never decides the card's kind.
    val (translationRows, typed) = partition { it.cardKind == CardFieldEntity.TRANSLATION_KIND }
    if (typed.isEmpty()) return null

    val kind = typed.dominantKind()
    val fields =
        typed
            .groupBy { it.fieldKey }
            .map { (key, rows) ->
                CardField(
                    key = key,
                    values = rows.sortedBy { it.listIndex }.mapNotNull { it.toAssertedOrNull() },
                )
            }
            .filter { it.values.isNotEmpty() }

    if (fields.isEmpty()) return null // every row's value was absent — nothing to assert

    return Card(
        memoryId = memoryId,
        kind = kind,
        title = fields.titleOrNull(),
        fields = fields,
        translation = translationRows.toTranslationOrNull(),
    )
}

/** The `card_field` keys of a translation's rows. */
internal object TranslationKeys {
    const val ENGLISH = "english"
    const val LANGUAGE = "language"
    const val ORIGINAL = "original"
}

/** A stored translation, or null when its rows are incomplete. */
private fun List<CardFieldEntity>.toTranslationOrNull(): CardTranslation? {
    val byKey = associateBy { it.fieldKey }
    val english = byKey[TranslationKeys.ENGLISH]?.toAssertedOrNull() ?: return null
    val language = byKey[TranslationKeys.LANGUAGE]?.valueText ?: return null
    val original = byKey[TranslationKeys.ORIGINAL]?.valueText ?: return null
    return CardTranslation(english, language, original)
}

/** The dominant `card_kind` as a [CardKind]; GENERIC when the rows disagree or name no known kind. */
private fun List<CardFieldEntity>.dominantKind(): CardKind {
    val top = groupingBy { it.cardKind }.eachCount().maxByOrNull { it.value }?.key ?: return CardKind.GENERIC
    return runCatching { CardKind.valueOf(top) }.getOrDefault(CardKind.GENERIC)
}

/**
 * An honest, non-fabricated title: a HIGH-confidence `name` value if one is present, else null. The
 * title renders as a plain bold headline with no confidence chip, so it must itself be a fact —
 * promoting a MEDIUM/LOW `name` here would assert a non-HIGH claim as fact and break the under-claim
 * discipline. A richer title heuristic is later work;
 * absence is rendered as absence, never a guessed headline.
 */
private fun List<CardField>.titleOrNull(): String? =
    firstOrNull { it.key == "name" }
        ?.values
        ?.firstOrNull { it.confidence.band == ConfidenceBand.HIGH }
        ?.value

/** Rebuild the row's stored value + provenance into an [Asserted], or null when the value is absent. */
private fun CardFieldEntity.toAssertedOrNull(): Asserted<String>? {
    val value = valueText ?: return null
    return Asserted(
        value = value,
        confidence = Confidence(provConfidence.toFloat()),
        signalState = enumOr(provSignalState, SignalState.OK),
        provenance =
            Provenance(
                modality = enumOr(provModality ?: Modality.FUSED.name, Modality.FUSED),
                modelId = provModelId,
                // A row from before the tier was stored came from the deterministic rules.
                runnerTier = enumOr(provRunnerTier ?: RunnerTier.ON_DEVICE_LOW.name, RunnerTier.ON_DEVICE_LOW),
                evidenceSpan = null,
                extractorVersion = provExtractorVersion,
                capturedAt = provCapturedAt?.let(Instant::ofEpochMilli) ?: Instant.EPOCH,
                routingReasons = provReasonCodes?.split(REASON_SEPARATOR).orEmpty(),
            ),
    )
}

private inline fun <reified T : Enum<T>> enumOr(
    name: String,
    default: T,
): T = runCatching { enumValueOf<T>(name) }.getOrDefault(default)
