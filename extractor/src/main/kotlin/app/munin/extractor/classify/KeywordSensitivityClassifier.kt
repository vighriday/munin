package app.munin.extractor.classify

import app.munin.core.model.SensitivityCategory
import javax.inject.Inject

/**
 * Deterministic keyword/pattern [SensitivityClassifier]. Scans the text for word-boundary signal
 * matches per category and returns the HIGHEST-severity category that matches (MINOR > SEXUAL >
 * FINANCIAL > HEALTH > PERSONAL > NONE) — fail-safe toward more protection. Pure + on-device; no
 * network, no model. Intentionally conservative wordlists: a real classifier is a follow-on behind the
 * [SensitivityClassifier] interface, but this makes the on-device safety posture real today.
 */
class KeywordSensitivityClassifier
    @Inject
    constructor() : SensitivityClassifier {
        override fun classify(text: String): SensitivityCategory {
            if (text.isBlank()) return SensitivityCategory.NONE
            val lower = text.lowercase()
            // Highest severity first — the first category whose signal set matches wins.
            return when {
                matches(lower, MINOR_SIGNALS) -> SensitivityCategory.MINOR
                matches(lower, SEXUAL_SIGNALS) -> SensitivityCategory.SEXUAL
                matches(lower, FINANCIAL_SIGNALS) -> SensitivityCategory.FINANCIAL
                matches(lower, HEALTH_SIGNALS) -> SensitivityCategory.HEALTH
                matches(lower, PERSONAL_SIGNALS) -> SensitivityCategory.PERSONAL
                else -> SensitivityCategory.NONE
            }
        }

        private fun matches(
            lower: String,
            signals: List<Regex>,
        ): Boolean = signals.any { it.containsMatchIn(lower) }

        private companion object {
            /** Build a case-insensitive word-boundary regex for each phrase. */
            private fun words(vararg phrases: String): List<Regex> =
                phrases.map { Regex("\\b" + Regex.escape(it) + "\\b") }

            val HEALTH_SIGNALS =
                words(
                    "blood pressure", "diagnosis", "diagnosed", "prescription", "prescribed", "symptoms",
                    "chemotherapy", "depression", "anxiety disorder", "medication", "insulin", "chronic illness",
                    "mental health", "therapy session", "std", "hiv", "pregnancy test",
                )

            val FINANCIAL_SIGNALS =
                words(
                    "bank account", "credit card", "debit card", "routing number", "salary", "net worth",
                    "credit score", "loan balance", "mortgage payment", "social security number", "tax return",
                    "investment portfolio", "crypto wallet", "seed phrase",
                )

            val SEXUAL_SIGNALS =
                words(
                    "explicit", "nsfw", "nude", "nudes", "onlyfans", "porn", "sexual", "fetish", "escort",
                )

            val MINOR_SIGNALS =
                words(
                    "my child", "my kid", "my son", "my daughter", "my toddler", "my baby",
                    "her homework", "his homework", "kindergarten", "elementary school", "middle schooler",
                )

            val PERSONAL_SIGNALS =
                words(
                    "my home address",
                    "my phone number",
                    "my email address",
                    "my full name",
                    "my password",
                    "my location",
                    "where i live",
                    "my apartment number",
                )
        }
    }
