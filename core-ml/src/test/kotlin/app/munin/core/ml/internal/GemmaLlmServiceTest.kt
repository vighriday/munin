package app.munin.core.ml.internal

import app.munin.core.common.MuninLogger
import app.munin.core.ml.LlmBudget
import app.munin.core.model.RunnerTier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Proves the generative rung's orchestration WITHOUT native code: availability gate keyed on the
 * model file, lazy single-load, blank-output handling, and fail-safe on a throwing engine. The real
 * MediaPipe inference is device-gated; everything around it is proven here with a fake engine.
 */
class GemmaLlmServiceTest {
    @get:Rule val tmp = TemporaryFolder()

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

    private class FakeEngine(private val reply: String) : GemmaLlmService.LlmEngine {
        var loads = 0
        var closed = false

        override fun generate(prompt: String): String = reply

        override fun close() {
            closed = true
        }
    }

    private fun service(
        modelFile: File,
        reply: String = "A generated summary.",
        onBuild: (FakeEngine) -> Unit = {},
        factory: ((File, LlmBudget) -> GemmaLlmService.LlmEngine)? = null,
    ): GemmaLlmService =
        GemmaLlmService(
            modelFile = modelFile,
            logger = noopLogger,
            modelId = "gemma-test@litert",
            engineFactory =
                factory ?: { _, _ ->
                    FakeEngine(reply).also {
                        it.loads++
                        onBuild(it)
                    }
                },
        )

    @Test
    fun `unavailable when the model file is absent`() {
        val absent = File(tmp.root, "models/gemma.task")
        assertThat(service(absent).isAvailable).isFalse()
    }

    @Test
    fun `available once the model file exists`() {
        val present = tmp.newFile("gemma.task")
        assertThat(service(present).isAvailable).isTrue()
    }

    @Test
    fun `absent model yields empty result rather than crashing`() =
        runTest {
            val absent = File(tmp.root, "gemma.task")
            val result = service(absent).generate("Summarize.\nEVIDENCE:\nfoo")
            assertThat(result.text).isEmpty()
            assertThat(result.confidence).isEqualTo(0f)
        }

    @Test
    fun `generative output carries the generative confidence`() =
        runTest {
            val present = tmp.newFile("gemma.task")
            val result = service(present, reply = "Toss pasta off the heat.").generate("Summarize.")
            assertThat(result.text).isEqualTo("Toss pasta off the heat.")
            assertThat(result.confidence).isEqualTo(0.7f)
        }

    @Test
    fun `generative output is stamped with the constructor model id and HIGH tier`() =
        runTest {
            // Honesty: the result must carry the EXACT variant id this service was
            // built with (the tier-selected one), not a fixed label — and the HIGH runner tier.
            val present = tmp.newFile("gemma.task")
            val result = service(present, reply = "grounded.").generate("Summarize.")
            assertThat(result.modelId).isEqualTo("gemma-test@litert")
            assertThat(result.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_HIGH)
        }

    @Test
    fun `blank generation is reported as empty zero-confidence`() =
        runTest {
            val present = tmp.newFile("gemma.task")
            val result = service(present, reply = "   ").generate("Summarize.")
            assertThat(result.text).isEmpty()
            assertThat(result.confidence).isEqualTo(0f)
        }

    @Test
    fun `engine is loaded once and reused across calls`() =
        runTest {
            val present = tmp.newFile("gemma.task")
            val built = mutableListOf<FakeEngine>()
            val svc =
                GemmaLlmService(
                    modelFile = present,
                    logger = noopLogger,
                    modelId = "gemma-test@litert",
                    engineFactory = { _, _ -> FakeEngine("ok").also { built += it } },
                )
            svc.generate("one")
            svc.generate("two")
            assertThat(built).hasSize(1)
        }

    @Test
    fun `a throwing engine factory degrades to empty, never propagates`() =
        runTest {
            val present = tmp.newFile("gemma.task")
            val svc =
                service(present, factory = { _, _ -> error("native load blew up") })
            val result = svc.generate("Summarize.")
            assertThat(result.text).isEmpty()
            assertThat(result.confidence).isEqualTo(0f)
        }
}
