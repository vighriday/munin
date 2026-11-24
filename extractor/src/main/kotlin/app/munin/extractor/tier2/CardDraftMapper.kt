package app.munin.extractor.tier2

import app.munin.core.ai.inference.CardDraft
import app.munin.core.model.Asserted
import app.munin.core.model.CardKind
import app.munin.core.model.Confidence
import app.munin.core.model.Provenance
import app.munin.core.model.SignalState
import app.munin.extractor.guard.CitationVerifier
import app.munin.extractor.guard.GroundingKind
import app.munin.extractor.model.TypedExtraction

/**
 * Turns a model's [CardDraft] into the [TypedExtraction] the card writer already stores, so AI cards and
 * rule cards share one writer and one Card surface.
 *
 * Every value is checked against the creator's original words. A value found verbatim scores 0.90, the
 * HIGH band; any other grounded value scores 0.75; a value the words don't support is dropped. The
 * draft's own confidence is ignored, because a model's opinion of itself is not evidence.
 */
internal object CardDraftMapper {
    private const val MAX_ENTRIES = 8

    private val PRICE =
        Regex(
            "(?:[₹$€£¥]|\\b(?:rs\\.?|inr|usd|eur)\\s?)\\s?\\d[\\d,]*(?:\\.\\d+)?" +
                "|\\d[\\d,]*(?:\\.\\d+)?\\s?(?:[₹$€£¥]|\\brs\\b|rupees|dollars|euros)",
            RegexOption.IGNORE_CASE,
        )

    fun toTyped(
        draft: CardDraft,
        evidence: String,
        provenance: Provenance,
    ): TypedExtraction {
        val grounding = Grounding(evidence, provenance)
        val title = grounding.one(draft.title)
        val typed =
            when (draft.kind) {
                CardKind.RECIPE ->
                    TypedExtraction.Recipe(
                        ingredients = grounding.many(draft.ingredients),
                        steps = grounding.many(draft.steps),
                        title = title,
                    )
                CardKind.WORKOUT ->
                    TypedExtraction.Workout(exercises = grounding.many(draft.items + draft.steps), title = title)
                CardKind.PRODUCT ->
                    TypedExtraction.Product(
                        name = title ?: grounding.one(draft.items.firstOrNull()?.let(::withoutPrice)),
                        price = grounding.one((draft.items + draft.title).firstNotNullOfOrNull(::priceIn)),
                    )
                CardKind.PLACE -> {
                    val place = grounding.one(draft.places.firstOrNull())
                    TypedExtraction.Place(
                        name = title ?: place,
                        address = place?.takeIf { title != null && it.value != title.value },
                    )
                }
                CardKind.TUTORIAL ->
                    TypedExtraction.Tutorial(
                        steps = grounding.many(draft.steps),
                        toolsNeeded = grounding.many(draft.items),
                        title = title,
                    )
                CardKind.OPINION -> TypedExtraction.Opinion(subject = title, reasons = grounding.many(draft.items))
                CardKind.GENERIC -> TypedExtraction.Untyped
            }
        return if (typed.hasValues()) typed else TypedExtraction.Untyped
    }

    private fun priceIn(text: String): String? = PRICE.find(text)?.value?.trim()

    private fun withoutPrice(text: String): String = PRICE.replace(text, "").trim().trimEnd('-', ':', ',').trim()

    private fun TypedExtraction.hasValues(): Boolean =
        when (this) {
            is TypedExtraction.Recipe -> title != null || ingredients.isNotEmpty() || steps.isNotEmpty()
            is TypedExtraction.Workout -> title != null || exercises.isNotEmpty()
            is TypedExtraction.Product -> name != null || price != null
            is TypedExtraction.Place -> name != null
            is TypedExtraction.Tutorial -> title != null || steps.isNotEmpty() || toolsNeeded.isNotEmpty()
            is TypedExtraction.Opinion -> subject != null || reasons.isNotEmpty()
            TypedExtraction.Untyped -> false
        }

    private class Grounding(
        private val evidence: String,
        private val provenance: Provenance,
    ) {
        fun one(value: String?): Asserted<String>? {
            val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val confidence = CitationVerifier.confidence(text, evidence, GroundingKind.VALUE) ?: return null
            return Asserted(text, Confidence(confidence), SignalState.OK, provenance)
        }

        fun many(values: List<String>): List<Asserted<String>> =
            values
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_ENTRIES)
                .mapNotNull(::one)
    }
}
