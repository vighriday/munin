package app.munin.feature.recall

import app.munin.core.model.MemoryId
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** RRF combines ranked legs so multi-leg agreement wins and empty legs are harmless. */
class RankFusionTest {
    private fun ids(vararg s: String) = s.map(::MemoryId)

    @Test
    fun `an item ranked by two legs beats one ranked highly by a single leg`() {
        val fused =
            RankFusion.rrf(
                legs =
                    listOf(
                        RankedLeg("semantic", ids("a", "b")),
                        RankedLeg("lexical", ids("b")),
                    ),
                limit = 10,
            )
        // b is #2 semantic + #1 lexical → sum beats a (#1 semantic only).
        assertThat(fused.map { it.id.value }).containsExactly("b", "a").inOrder()
        assertThat(fused.first().legs).containsExactly("semantic", "lexical")
    }

    @Test
    fun `empty legs contribute nothing and never error`() {
        val fused =
            RankFusion.rrf(
                legs =
                    listOf(
                        RankedLeg("semantic", ids("x")),
                        RankedLeg("graph", emptyList()),
                        RankedLeg("behavioral", emptyList()),
                    ),
                limit = 10,
            )
        assertThat(fused.map { it.id.value }).containsExactly("x")
        assertThat(fused.first().legs).containsExactly("semantic")
    }

    @Test
    fun `limit truncates to the top fused items`() {
        val fused =
            RankFusion.rrf(
                legs = listOf(RankedLeg("semantic", ids("a", "b", "c", "d"))),
                limit = 2,
            )
        assertThat(fused).hasSize(2)
        assertThat(fused.map { it.id.value }).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `no legs yields no hits`() {
        assertThat(RankFusion.rrf(emptyList(), limit = 5)).isEmpty()
    }
}
