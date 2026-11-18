package app.munin.core.ml.internal

import app.munin.core.common.MuninLogger
import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmResult
import app.munin.core.ml.LlmService
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Proves the fallback ladder: prefer the generative rung when it can answer, fall to the deterministic
 * rung when the generative rung is unavailable, empty, or throws — always producing a grounded result.
 */
class LadderLlmServiceTest {
    private val noopLogger =
        object : MuninLogger {
            override fun d(
                tag: String,
                message: String,
            ) = Unit

            override fun i(
                tag: String,
                message: String,
            ) = Unit

            override fun w(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit

            override fun e(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit
        }

    /** A configurable rung stand-in. */
    private class FakeRung(
        override val isAvailable: Boolean,
        private val reply: String = "",
        private val throws: Boolean = false,
    ) : LlmService {
        var called = false

        override suspend fun generate(
            prompt: String,
            budget: LlmBudget,
        ): LlmResult {
            called = true
            if (throws) error("rung failure")
            return LlmResult(text = reply, confidence = if (reply.isBlank()) 0f else 0.9f)
        }
    }

    @Test
    fun `uses the generative rung when it is available and answers`() =
        runTest {
            val gen = FakeRung(isAvailable = true, reply = "generated")
            val fb = FakeRung(isAvailable = true, reply = "extractive")
            val result = LadderLlmService(gen, fb, noopLogger).generate("p")

            assertThat(result.text).isEqualTo("generated")
            assertThat(fb.called).isFalse()
        }

    @Test
    fun `falls to deterministic rung when the generative rung is unavailable`() =
        runTest {
            val gen = FakeRung(isAvailable = false, reply = "generated")
            val fb = FakeRung(isAvailable = true, reply = "extractive")
            val result = LadderLlmService(gen, fb, noopLogger).generate("p")

            assertThat(result.text).isEqualTo("extractive")
            assertThat(gen.called).isFalse()
        }

    @Test
    fun `falls to deterministic rung when the generative rung returns blank`() =
        runTest {
            val gen = FakeRung(isAvailable = true, reply = "")
            val fb = FakeRung(isAvailable = true, reply = "extractive")
            val result = LadderLlmService(gen, fb, noopLogger).generate("p")

            assertThat(result.text).isEqualTo("extractive")
            assertThat(gen.called).isTrue()
            assertThat(fb.called).isTrue()
        }

    @Test
    fun `a throwing generative rung is caught and demoted to the fallback`() =
        runTest {
            val gen = FakeRung(isAvailable = true, throws = true)
            val fb = FakeRung(isAvailable = true, reply = "extractive")
            val result = LadderLlmService(gen, fb, noopLogger).generate("p")

            assertThat(result.text).isEqualTo("extractive")
        }

    @Test
    fun `ladder is always available because the floor rung needs no model`() {
        val ladder = LadderLlmService(FakeRung(isAvailable = false), FakeRung(isAvailable = true), noopLogger)
        assertThat(ladder.isAvailable).isTrue()
    }
}
