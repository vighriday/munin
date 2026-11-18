package app.munin.vault.internal

import app.munin.vault.ContextFact
import app.munin.vault.ExportConsent
import app.munin.vault.KnowledgeRepository
import app.munin.vault.PersonalContextApi
import javax.inject.Inject

/**
 * Consented, derived-only [PersonalContextApi]. Kept `internal` — bound to the interface
 * via Hilt so callers see only the safe surface.
 *
 * The safety posture is enforced by construction, not by discipline at each call site:
 *  - Every call is fronted by the [ExportConsent] gate; when it is not granted we return an empty list
 *    BEFORE any query runs — no consent, no read.
 *  - The ONLY fact source is [KnowledgeRepository.highConfidenceFacts], whose SQL is already HIGH-band
 *    (>= 0.85) AND sensitivity-excluded (HEALTH / FINANCIAL / SEXUAL / MINOR filtered out). This impl
 *    never touches a raw memory / OCR / caption query.
 *  - A **field allowlist** ([SAFE_FIELDS]) is applied on top: only short, taxonomy-like *interest*
 *    fields (an ingredient, a tool, a subject) may cross. A new fact field defaults to EXCLUDED, so a
 *    future extractor can never silently widen the surface — the same fail-closed allowlist discipline
 *    as `AuditJsonExporter.SAFE_KEYS`. This is what keeps pointer/PII-ish fields (a product `url`, a
 *    place `address`/`geo`, a raw-caption `name`) — which are HIGH-confidence and would otherwise pass
 *    the band gate — out of a [ContextFact].
 *  - The [QuizFact] → [ContextFact] mapping DROPS the source-memory id and sibling values: only the
 *    field kind, key, and grounded value survive. There is no receipt back into the vault.
 */
internal class PersonalContextApiImpl
    @Inject
    constructor(
        private val consent: ExportConsent,
        private val knowledge: KnowledgeRepository,
    ) : PersonalContextApi {
        override suspend fun facts(
            query: String,
            limit: Int,
        ): List<ContextFact> {
            // Fail-closed: no consent → nothing, and we do not even run the query. Empty (not error) so
            // "no consent" is indistinguishable from "no facts".
            if (!consent.isGranted()) return emptyList()
            if (limit <= 0) return emptyList()

            val needle = query.trim().lowercase()
            // Draw from the already HIGH-band + sensitivity-gated pool, then apply the field allowlist
            // BEFORE anything else so a non-safe field never even becomes a ContextFact.
            return knowledge
                .highConfidenceFacts()
                .asSequence()
                .filter { it.fieldKey.lowercase() in SAFE_FIELDS }
                .map { ContextFact(kind = it.cardKind, key = it.fieldKey, value = it.value) }
                .filter { needle.isEmpty() || it.matches(needle) }
                .take(limit)
                .toList()
        }

        /** Case-insensitive substring over the exposed fields only (value / key / kind). */
        private fun ContextFact.matches(needle: String): Boolean =
            value.lowercase().contains(needle) ||
                key.lowercase().contains(needle) ||
                kind.lowercase().contains(needle)

        private companion object {
            /**
             * The ONLY field keys that may cross the boundary — short, taxonomy-like interest signals.
             * Deliberately EXCLUDES every pointer / PII / free-prose field even when it is HIGH-band:
             * product `url` + `name` (raw caption line), place `address` + `geo`, and any `price`. A key
             * absent here is redacted by default (fail-closed). Keys match the flattened field keys in
             * `CardFieldWriter` (lowercased).
             */
            val SAFE_FIELDS =
                setOf(
                    // recipe: "flour", "basil"
                    "ingredient",
                    // recipe: a number
                    "servings",
                    // workout: "squats"
                    "exercise",
                    // workout: a number
                    "sets",
                    // workout: a number
                    "durationmin",
                    // tutorial: "drill"
                    "tool",
                    // opinion: "the new iPhone"
                    "subject",
                    // opinion: "recommends"
                    "stance",
                )
        }
    }
