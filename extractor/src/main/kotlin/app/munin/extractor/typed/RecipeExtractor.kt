package app.munin.extractor.typed

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.model.ExtractionKind
import app.munin.core.model.Modality
import app.munin.extractor.model.FusedSignals
import app.munin.extractor.model.TypedExtraction
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deterministic recipe extractor: ingredient lines carry a measurement; step lines are
 * numbered; servings from a "serves N" phrase. Fields are grounded in the source (they
 * are copied from it), so they pass the hallucination guard by construction.
 */
@Singleton
class RecipeExtractor
    @Inject
    constructor(
        private val clock: MuninClock,
    ) : TypedExtractor {
        override val kind: ExtractionKind = ExtractionKind.RECIPE

        override fun canHandle(signals: FusedSignals): Boolean {
            val text = signals.sourceText.lowercase()
            return MEASUREMENT.containsMatchIn(text) || RECIPE_HINT.containsMatchIn(text)
        }

        override suspend fun extract(signals: FusedSignals): AppResult<TypedExtraction> {
            val now = clock.now()
            val lines = signals.sourceText.split('\n').map { it.trim() }.filter { it.isNotBlank() }
            val ingredients =
                lines.filter { MEASUREMENT.containsMatchIn(it) }
                    .map { assertedText(it, INGREDIENT_CONF, Modality.FUSED, now) }
            val steps =
                lines.filter { STEP.containsMatchIn(it) }
                    .map { assertedText(it, STEP_CONF, Modality.FUSED, now) }
            val servings =
                SERVES.find(signals.sourceText)?.groupValues?.get(1)?.toIntOrNull()
                    ?.let { assertedInt(it, SERVES_CONF, Modality.CAPTION, now) }
            return AppResult.Success(TypedExtraction.Recipe(ingredients, steps, servings))
        }

        private companion object {
            val MEASUREMENT =
                Regex("\\b\\d+([./]\\d+)?\\s?(cups?|tbsp|tsp|g|kg|ml|l|oz|cloves?)\\b", RegexOption.IGNORE_CASE)
            val STEP = Regex("^\\s*(\\d+[.)]|step\\s*\\d+)", RegexOption.IGNORE_CASE)
            val SERVES = Regex("serves\\s+(\\d+)", RegexOption.IGNORE_CASE)
            val RECIPE_HINT = Regex("recipe|ingredient", RegexOption.IGNORE_CASE)
            const val INGREDIENT_CONF = 0.75f
            const val STEP_CONF = 0.72f
            const val SERVES_CONF = 0.8f
        }
    }
