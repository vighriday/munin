package app.munin.extractor.eval

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExtractionEvaluatorTest {
    private val evaluator = ExtractionEvaluator()

    @Test
    fun `perfect prediction scores 1`() {
        val metrics = evaluator.evaluate(listOf(EvalCase(setOf("a", "b"), setOf("a", "b"))))
        assertThat(metrics.precision).isEqualTo(1.0)
        assertThat(metrics.recall).isEqualTo(1.0)
        assertThat(metrics.f1).isEqualTo(1.0)
    }

    @Test
    fun `computes micro-averaged precision recall f1`() {
        // Case: expected {a,b,c}, predicted {a,b,d} → tp=2, fp=1 (d), fn=1 (c).
        val metrics = evaluator.evaluate(listOf(EvalCase(setOf("a", "b", "c"), setOf("a", "b", "d"))))
        assertThat(metrics.precision).isWithin(1e-9).of(2.0 / 3.0)
        assertThat(metrics.recall).isWithin(1e-9).of(2.0 / 3.0)
        assertThat(metrics.f1).isWithin(1e-9).of(2.0 / 3.0)
    }

    @Test
    fun `empty prediction yields zero precision without dividing by zero`() {
        val metrics = evaluator.evaluate(listOf(EvalCase(setOf("a"), emptySet())))
        assertThat(metrics.precision).isEqualTo(0.0)
        assertThat(metrics.recall).isEqualTo(0.0)
    }

    @Test
    fun `precision KPI gate reflects the 0_90 threshold`() {
        val pass =
            evaluator.evaluate(
                List(10) { i -> EvalCase(setOf("x$i"), setOf("x$i")) } +
                    EvalCase(setOf("y"), setOf("wrong")),
            )
        // 10 correct, 1 wrong → precision ~0.909 ≥ 0.90.
        assertThat(evaluator.meetsPrecisionKpi(pass)).isTrue()

        val fail = evaluator.evaluate(listOf(EvalCase(setOf("a", "b"), setOf("a", "z"))))
        assertThat(evaluator.meetsPrecisionKpi(fail)).isFalse()
    }
}
