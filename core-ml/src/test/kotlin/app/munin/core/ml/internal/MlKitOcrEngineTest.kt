package app.munin.core.ml.internal

import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninLogger
import app.munin.core.ml.RecognizedText
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Proves the OCR engine's ORCHESTRATION without native code: any Throwable (incl. OutOfMemoryError on a
 * low-RAM device) degrades to an empty list, structured cancellation propagates, and a successful
 * recognizer passes its lines through. The real ML Kit call is device-gated (📱); everything around it
 * is proven here against an injected recognizer. No real android.graphics.Bitmap is constructed on the
 * JVM — the test drives the shared orchestration via [MlKitOcrEngine.runRecognizer].
 */
class MlKitOcrEngineTest {
    private val dispatchers =
        object : DispatcherProvider {
            override val io: CoroutineDispatcher = Dispatchers.Unconfined
            override val default: CoroutineDispatcher = Dispatchers.Unconfined
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
        }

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

    private fun engine() = MlKitOcrEngine(dispatchers, noopLogger)

    @Test
    fun `recognizer OutOfMemoryError degrades to empty list, never throws`() =
        runTest {
            val result = engine().runRecognizer { throw OutOfMemoryError("simulated low-RAM device") }
            assertThat(result).isEmpty()
        }

    @Test
    fun `arbitrary recognizer failure degrades to empty list`() =
        runTest {
            val result = engine().runRecognizer { throw RuntimeException("ML Kit blew up") }
            assertThat(result).isEmpty()
        }

    @Test
    fun `recognizer success passes recognized lines through`() =
        runTest {
            val result =
                engine().runRecognizer {
                    listOf(RecognizedText("cacio e pepe", 0.9f))
                }
            assertThat(result.single().text).isEqualTo("cacio e pepe")
            assertThat(result.single().confidence).isEqualTo(0.9f)
        }

    @Test
    fun `cancellation propagates and is not swallowed as a degrade`() =
        runTest {
            val thrown =
                try {
                    engine().runRecognizer { throw CancellationException("cancelled") }
                    null
                } catch (e: CancellationException) {
                    e
                }
            assertThat(thrown).isNotNull()
        }
}
