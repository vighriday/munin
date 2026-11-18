package app.munin.extractor.typed

import app.munin.core.model.ExtractionKind
import app.munin.extractor.model.FusedSignals
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Rules-based content-type routing — picks the [ExtractionKind]
 * whose keyword set best matches the fused source text, driving which typed extractor
 * runs. The on-device LLM/LangExtract path can refine this; the rules are the
 * deterministic fallback and the fast realtime-tier router.
 */
@Singleton
class ContentTypeClassifier
    @Inject
    constructor() {
        fun classify(signals: FusedSignals): ExtractionKind {
            val text = signals.sourceText.lowercase()
            if (text.isBlank()) return ExtractionKind.OTHER
            val best =
                KEYWORDS
                    .mapValues { (_, keywords) -> keywords.count { text.contains(it) } }
                    .maxByOrNull { it.value }
            return if (best == null || best.value == 0) ExtractionKind.OTHER else best.key
        }

        private companion object {
            val KEYWORDS: Map<ExtractionKind, List<String>> =
                mapOf(
                    ExtractionKind.RECIPE to
                        listOf("ingredient", "recipe", "tbsp", "tsp", "preheat", "bake", "serves", "cups"),
                    ExtractionKind.WORKOUT to
                        listOf("reps", "sets", "workout", "exercise", "warm up", "squat", "push-up"),
                    ExtractionKind.PRODUCT to
                        listOf("price", "buy", "link in bio", "discount", "shop", "$"),
                    ExtractionKind.PLACE to
                        listOf("located", "address", "open hours", "directions", "neighborhood"),
                    ExtractionKind.TUTORIAL to
                        listOf("step 1", "how to", "tutorial", "first,", "next,", "finally,"),
                    ExtractionKind.OPINION to
                        listOf("i think", "imo", "in my opinion", "unpopular opinion", "hot take"),
                )
        }
    }
