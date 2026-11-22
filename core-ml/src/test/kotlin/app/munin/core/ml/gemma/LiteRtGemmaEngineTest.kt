package app.munin.core.ml.gemma

import app.munin.core.common.MuninLogger
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class LiteRtGemmaEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private val logger =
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

    private class FakeRuntime(
        private val respond: (GemmaRequest) -> Flow<String> = { flowOf("hello ", "world") },
    ) : GemmaRuntime {
        var closed = false

        override fun stream(request: GemmaRequest): Flow<String> = respond(request)

        override fun close() {
            closed = true
        }
    }

    private fun modelFile(): File = tmp.newFile("model.litertlm").also { it.writeText("weights") }

    private fun engine(
        file: File,
        load: (File, Boolean) -> GemmaRuntime,
    ) = LiteRtGemmaEngine(file, "gemma-test", logger, load)

    @Test
    fun `generate joins the streamed text`() =
        runTest {
            val subject = engine(modelFile()) { _, _ -> FakeRuntime() }

            assertThat(subject.generate(GemmaRequest("hi"))).isEqualTo("hello world")
        }

    @Test
    fun `the model loads once and is reused`() =
        runTest {
            val loads = AtomicInteger()
            val subject =
                engine(modelFile()) { _, _ ->
                    loads.incrementAndGet()
                    FakeRuntime()
                }

            subject.generate(GemmaRequest("one"))
            subject.generate(GemmaRequest("two"))

            assertThat(loads.get()).isEqualTo(1)
        }

    @Test
    fun `a text request loads no vision backend`() =
        runTest {
            val visions = mutableListOf<Boolean>()
            val subject =
                engine(modelFile()) { _, vision ->
                    visions += vision
                    FakeRuntime()
                }

            subject.generate(GemmaRequest("text only"))

            assertThat(visions).containsExactly(false)
        }

    @Test
    fun `an image reloads with vision, which then serves text too`() =
        runTest {
            val runtimes = mutableListOf<FakeRuntime>()
            val visions = mutableListOf<Boolean>()
            val subject =
                engine(modelFile()) { _, vision ->
                    visions += vision
                    FakeRuntime().also { runtimes += it }
                }

            subject.generate(GemmaRequest("text"))
            subject.generate(GemmaRequest("describe", image = byteArrayOf(1, 2, 3)))
            subject.generate(GemmaRequest("more text"))

            assertThat(visions).containsExactly(false, true).inOrder()
            assertThat(runtimes.first().closed).isTrue()
            assertThat(runtimes.last().closed).isFalse()
        }

    @Test
    fun `a model that cannot load reports not installed until the file changes`() =
        runTest {
            val file = modelFile()
            var loads = 0
            val subject =
                engine(file) { _, _ ->
                    loads++
                    throw OutOfMemoryError("no room")
                }
            assertThat(subject.isInstalled).isTrue()

            val thrown = runCatching { subject.generate(GemmaRequest("hi")) }.exceptionOrNull()

            assertThat(generateSequence(thrown) { it.cause }.any { it is GemmaUnavailableException }).isTrue()
            assertThat(subject.isInstalled).isFalse()
            assertThat(loads).isEqualTo(1)

            file.setLastModified(file.lastModified() + 5_000)
            assertThat(subject.isInstalled).isTrue()
        }

    @Test
    fun `a missing file is not installed and fails clearly`() =
        runTest {
            val missing = File(tmp.root, "missing.litertlm")
            val subject = engine(missing) { _, _ -> FakeRuntime() }

            assertThat(subject.isInstalled).isFalse()
            val thrown = runCatching { subject.generate(GemmaRequest("hi")) }.exceptionOrNull()
            assertThat(generateSequence(thrown) { it.cause }.any { it is GemmaUnavailableException }).isTrue()
        }

    @Test
    fun `memory pressure releases the model and the next request reloads it`() =
        runTest {
            val runtimes = mutableListOf<FakeRuntime>()
            val subject = engine(modelFile()) { _, _ -> FakeRuntime().also { runtimes += it } }
            subject.generate(GemmaRequest("one"))

            subject.releaseNativeMemory()

            assertThat(runtimes.single().closed).isTrue()
            subject.generate(GemmaRequest("two"))
            assertThat(runtimes).hasSize(2)
        }

    @Test
    fun `memory pressure during a request waits for it to finish`() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val proceed = CompletableDeferred<Unit>()
            val runtime =
                FakeRuntime {
                    flow {
                        started.complete(Unit)
                        proceed.await()
                        emit("done")
                    }
                }
            val subject = engine(modelFile()) { _, _ -> runtime }

            val running = async(Dispatchers.Default) { subject.generate(GemmaRequest("slow")) }
            withContext(Dispatchers.Default) { started.await() }

            subject.releaseNativeMemory()
            assertThat(runtime.closed).isFalse()

            proceed.complete(Unit)
            assertThat(running.await()).isEqualTo("done")
            assertThat(runtime.closed).isTrue()
        }

    @Test
    fun `requests never overlap`() =
        runTest {
            val inFlight = AtomicInteger()
            val maxInFlight = AtomicInteger()
            val runtime =
                FakeRuntime {
                    flow {
                        val now = inFlight.incrementAndGet()
                        maxInFlight.updateAndGet { maxOf(it, now) }
                        Thread.sleep(5)
                        emit("x")
                        inFlight.decrementAndGet()
                    }
                }
            val subject = engine(modelFile()) { _, _ -> runtime }

            withContext(Dispatchers.Default) {
                List(8) { async { subject.generate(GemmaRequest("r$it")) } }.forEach { it.await() }
            }

            assertThat(maxInFlight.get()).isEqualTo(1)
        }

    @Test
    fun `streaming passes chunks through in order`() =
        runTest {
            val subject = engine(modelFile()) { _, _ -> FakeRuntime() }

            assertThat(subject.stream(GemmaRequest("hi")).toList()).containsExactly("hello ", "world").inOrder()
        }

    @Test
    fun `a request can be copied with new text or a schema`() {
        val request = GemmaRequest("first", system = "sys", maxOutputTokens = 64, temperature = 0.2f)

        val repaired = request.withText("second")
        assertThat(repaired.text).isEqualTo("second")
        assertThat(repaired.system).isEqualTo("sys")
        assertThat(repaired.maxOutputTokens).isEqualTo(64)

        val typed = request.withJsonSchema("{}")
        assertThat(typed.jsonSchema).isEqualTo("{}")
        assertThat(typed.text).isEqualTo("first")
        assertThat(request.jsonSchema).isNull()
    }
}
