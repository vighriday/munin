package app.munin.core.ml.internal

import app.munin.core.common.MuninLogger
import app.munin.core.ml.ModelUnavailableException
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Proves the 512-d vision embedder's ORCHESTRATION without native code or a real
 * `android.graphics.Bitmap`: the `dimension` contract, the file-absent → [ModelUnavailableException]
 * degrade, single lazy load + reuse, throwing-factory → [ModelUnavailableException] degrade, and
 * idempotent [MediaPipeVisionEmbedder.releaseNativeMemory]. The real MediaPipe ImageEmbedder call is
 * device-gated (📱); everything around it is proven here against a fake [MediaPipeVisionEmbedder.VisionEngine].
 *
 * No real Context/Bitmap is constructed on the JVM (both throw "not mocked" off-device). The primary
 * constructor takes a `modelFile: File` (mirroring [GemmaLlmService]) so the test needs no Context, and
 * [MediaPipeVisionEmbedder.embedVec] is the `@VisibleForTesting` entry that runs the SAME load/degrade
 * orchestration as `embed(Bitmap)` while accepting the injected engine's input directly.
 */
class MediaPipeVisionEmbedderTest {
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

    private class FakeEngine(val vector: FloatArray) : MediaPipeVisionEmbedder.VisionEngine {
        var closed = false

        // Never invoked on the JVM (constructing a real Bitmap throws "not mocked"); the tests drive
        // orchestration through the injected inference lambda instead. Exposes [vector] directly.
        override fun embed(bitmap: android.graphics.Bitmap): FloatArray = vector

        override fun close() {
            closed = true
        }
    }

    private fun embedder(
        modelFile: File,
        factory: (File) -> MediaPipeVisionEmbedder.VisionEngine = { error("unused") },
    ): MediaPipeVisionEmbedder =
        MediaPipeVisionEmbedder(
            modelFile = modelFile,
            logger = noopLogger,
            embedderFactory = factory,
        )

    @Test
    fun `dimension is 512`() {
        assertThat(embedder(File(tmp.root, "vision_embedder.tflite")).dimension).isEqualTo(512)
    }

    @Test
    fun `embed throws ModelUnavailable when the model file is absent`() {
        val absent = File(tmp.root, "vision_embedder.tflite")
        assertThrows(ModelUnavailableException::class.java) {
            runTest { embedder(absent).embedVec() }
        }
    }

    @Test
    fun `a throwing engine factory degrades to ModelUnavailable, never propagates the raw Throwable`() {
        val present = tmp.newFile("vision_embedder.tflite")
        assertThrows(ModelUnavailableException::class.java) {
            runTest { embedder(present) { error("native load blew up") }.embedVec() }
        }
    }

    @Test
    fun `engine is loaded once and reused across calls`() =
        runTest {
            val present = tmp.newFile("vision_embedder.tflite")
            val built = mutableListOf<FakeEngine>()
            val e =
                embedder(present) { FakeEngine(FloatArray(512) { 1f }).also { built += it } }
            // Inference lambda reads the fake's vector directly — no real Bitmap on the JVM.
            e.embedVec { (it as FakeEngine).vector }
            e.embedVec { (it as FakeEngine).vector }
            assertThat(built).hasSize(1)
        }

    @Test
    fun `embed returns the engine's 512-d vector`() =
        runTest {
            val present = tmp.newFile("vision_embedder.tflite")
            val vec = FloatArray(512) { it.toFloat() }
            val result = embedder(present) { FakeEngine(vec) }.embedVec { (it as FakeEngine).vector }
            assertThat(result).isEqualTo(vec)
        }

    @Test
    fun `releaseNativeMemory is idempotent and safe before load`() {
        val e = embedder(File(tmp.root, "vision_embedder.tflite"))
        e.releaseNativeMemory()
        e.releaseNativeMemory() // second call must not throw
    }

    @Test
    fun `releaseNativeMemory closes the loaded engine and the next call reloads`() =
        runTest {
            val present = tmp.newFile("vision_embedder.tflite")
            val built = mutableListOf<FakeEngine>()
            val e =
                embedder(present) { FakeEngine(FloatArray(512) { 1f }).also { built += it } }
            e.embedVec { (it as FakeEngine).vector }
            assertThat(built).hasSize(1)
            e.releaseNativeMemory()
            assertThat(built.single().closed).isTrue()
            e.embedVec { (it as FakeEngine).vector }
            assertThat(built).hasSize(2) // reloaded lazily
        }
}
