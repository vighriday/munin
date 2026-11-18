package app.munin.extractor.eval

import javax.inject.Inject
import javax.inject.Singleton

/** One evaluation case: the expected field set vs the extractor's predicted set. */
data class EvalCase(val expected: Set<String>, val predicted: Set<String>)

data class EvalMetrics(
    val precision: Double,
    val recall: Double,
    val f1: Double,
    val cases: Int,
)

/**
 * Precision / recall / F1 over a golden set — the gate for the extraction-quality target
 * (extraction precision ≥ 0.90 at HIGH confidence). Micro-averaged
 * over all fields across cases.
 */
@Singleton
class ExtractionEvaluator
    @Inject
    constructor() {
        fun evaluate(cases: List<EvalCase>): EvalMetrics {
            var truePositives = 0
            var falsePositives = 0
            var falseNegatives = 0
            for (case in cases) {
                truePositives += case.expected.intersect(case.predicted).size
                falsePositives += (case.predicted - case.expected).size
                falseNegatives += (case.expected - case.predicted).size
            }
            val precision = ratio(truePositives, truePositives + falsePositives)
            val recall = ratio(truePositives, truePositives + falseNegatives)
            val f1 = if (precision + recall == 0.0) 0.0 else 2 * precision * recall / (precision + recall)
            return EvalMetrics(precision, recall, f1, cases.size)
        }

        /** The extraction-precision gate. */
        fun meetsPrecisionKpi(
            metrics: EvalMetrics,
            minPrecision: Double = KPI_PRECISION,
        ): Boolean = metrics.precision >= minPrecision

        private fun ratio(
            numerator: Int,
            denominator: Int,
        ): Double = if (denominator == 0) 0.0 else numerator.toDouble() / denominator

        companion object {
            const val KPI_PRECISION = 0.90
        }
    }
