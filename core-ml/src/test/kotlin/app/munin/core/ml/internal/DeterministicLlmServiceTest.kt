package app.munin.core.ml.internal

import app.munin.core.ml.LlmBudget
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The fallback LLM rung: extractive, never fabricates, honest confidence. */
class DeterministicLlmServiceTest {
    private val svc = DeterministicLlmService()

    @Test
    fun `is always available (needs no model)`() {
        assertThat(svc.isAvailable).isTrue()
    }

    @Test
    fun `summarizes only from provided evidence, inventing nothing`() =
        runTest {
            val evidence = "Boil salted water first. Reserve a cup of pasta water. Toss off the heat."
            val result = svc.generate("Summarize.\nEVIDENCE:\n$evidence", LlmBudget(maxOutputTokens = 20))

            assertThat(result.text).isNotEmpty()
            // Every word of the output comes from the evidence (extractive, no hallucination).
            val evidenceWords = evidence.lowercase().split(Regex("\\W+")).toSet()
            result.text.lowercase().split(Regex("\\W+")).filter { it.isNotBlank() }.forEach {
                assertThat(evidenceWords).contains(it)
            }
        }

    @Test
    fun `blank evidence yields empty, zero-confidence result`() =
        runTest {
            val result = svc.generate("Summarize.\nEVIDENCE:\n   ")
            assertThat(result.text).isEmpty()
            assertThat(result.confidence).isEqualTo(0f)
        }
}
