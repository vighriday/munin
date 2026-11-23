package app.munin.core.ai.ondevice

import app.munin.core.routing.DetectedLanguage
import app.munin.core.routing.EngineAvailability
import com.google.common.truth.Truth.assertThat
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceNotAvailableException
import com.google.firebase.ai.ondevice.interop.GenerateContentRequest
import com.google.firebase.ai.ondevice.interop.GenerateContentResponse
import com.google.firebase.ai.ondevice.interop.OnDeviceModelStatusInterop
import com.google.firebase.ai.ondevice.interop.TextPart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertThrows
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MuninOnDeviceModelTest {
    private val request = GenerateContentRequest(listOf(TextPart("the easiest weeknight pasta")))

    private fun failures(vararg outcomes: AttemptOutcome) = ArrayDeque<Throwable>(outcomes.map { FakeFailure(it) })

    private fun model(
        vararg engines: FakeEngine,
        foreground: Boolean = true,
    ) = MuninOnDeviceModel(engines.toList(), foreground = { foreground })

    private fun GenerateContentResponse.text(): String? = candidates.first().text

    @Test
    fun `the best engine serves and the response names it`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE)
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)
            val routing = RoutingContext("r1")

            val response = withContext(routing) { model(nano, gemma).generateContent(request) }

            assertThat(response.text()).isEqualTo("answer from ${nano.id}")
            assertThat(response.modelVersion).isEqualTo(nano.id)
            assertThat(gemma.calls).isEqualTo(0)
            assertThat(routing.served?.engine).isEqualTo(EngineKind.NANO_STABLE)
            assertThat(routing.served?.modelId).isEqualTo(nano.id)
        }

    @Test
    fun `busy is retried at 200, 800 and 2000 ms, then the next engine serves`() =
        runTest {
            val nano =
                FakeEngine(
                    EngineKind.NANO_STABLE,
                    failures =
                        failures(
                            AttemptOutcome.BUSY,
                            AttemptOutcome.BUSY,
                            AttemptOutcome.BUSY,
                            AttemptOutcome.BUSY,
                        ),
                )
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)
            val routing = RoutingContext("r1")

            val response = withContext(routing) { model(nano, gemma).generateContent(request) }

            assertThat(currentTime).isEqualTo(3_000)
            assertThat(nano.calls).isEqualTo(4)
            assertThat(response.modelVersion).isEqualTo(gemma.id)
            assertThat(routing.trace.map { it.outcome })
                .containsExactly(
                    AttemptOutcome.BUSY,
                    AttemptOutcome.BUSY,
                    AttemptOutcome.BUSY,
                    AttemptOutcome.BUSY,
                    AttemptOutcome.SERVED,
                ).inOrder()
        }

    @Test
    fun `busy that clears stays on the same engine`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, failures = failures(AttemptOutcome.BUSY))
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)

            val response = model(nano, gemma).generateContent(request)

            assertThat(currentTime).isEqualTo(200)
            assertThat(response.modelVersion).isEqualTo(nano.id)
            assertThat(gemma.calls).isEqualTo(0)
        }

    @Test
    fun `a quota error marks the engine and moves on without waiting`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, failures = failures(AttemptOutcome.QUOTA_EXHAUSTED))
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)

            val response = model(nano, gemma).generateContent(request)

            assertThat(nano.quotaExhausted).isTrue()
            assertThat(nano.calls).isEqualTo(1)
            assertThat(currentTime).isEqualTo(0)
            assertThat(response.modelVersion).isEqualTo(gemma.id)
        }

    @Test
    fun `every engine failing reports not available with the last cause`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, failures = failures(AttemptOutcome.FAILED))
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM, failures = failures(AttemptOutcome.UNAVAILABLE))
            val routing = RoutingContext("r1")

            val thrown =
                runCatching { withContext(routing) { model(nano, gemma).generateContent(request) } }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(FirebaseAIOnDeviceNotAvailableException::class.java)
            // Coroutines may rethrow a copy with the original as its cause, so read the root of the chain.
            val root = generateSequence(thrown) { it.cause }.last()
            assertThat((root as FakeFailure).outcome).isEqualTo(AttemptOutcome.UNAVAILABLE)
            assertThat(routing.served).isNull()
            assertThat(routing.trace.map { it.engine })
                .containsExactly(EngineKind.NANO_STABLE, EngineKind.GEMMA_LITERTLM)
                .inOrder()
        }

    @Test
    fun `the trace never carries the failure's message`() =
        runTest {
            val secret = IllegalStateException("prompt text about my health")
            val nano = FakeEngine(EngineKind.NANO_STABLE, failures = ArrayDeque(listOf(secret)))
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)
            val routing = RoutingContext("r1")

            withContext(routing) { model(nano, gemma).generateContent(request) }

            assertThat(routing.trace.first().detail).isEqualTo("IllegalStateException")
        }

    @Test
    fun `no usable engine is reported before any call`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, available = EngineAvailability.ABSENT)
            val subject = model(nano)

            assertThat(subject.isAvailable()).isFalse()
            val thrown = runCatching { subject.generateContent(request) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(FirebaseAIOnDeviceNotAvailableException::class.java)
            assertThat(nano.calls).isEqualTo(0)
        }

    @Test
    fun `nano is not available in the background without gemma`() =
        runTest {
            assertThat(model(FakeEngine(EngineKind.NANO_STABLE), foreground = false).isAvailable()).isFalse()
        }

    @Test
    fun `objects go through the same selection`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, available = EngineAvailability.EXHAUSTED)
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)
            val routing = RoutingContext("r1")

            val response = withContext(routing) { model(nano, gemma).generateObject(request, String::class) }

            assertThat(response.instances).containsExactly("object from ${gemma.id}")
            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
        }

    @Test
    fun `the router's language outranks the prompt's own text`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE)
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)
            // The prompt's instructions are English, but the caption inside it is Hindi.
            val routing = RoutingContext("r1", language = DetectedLanguage.of("hi"))

            val response = withContext(routing) { model(nano, gemma).generateContent(request) }

            assertThat(response.modelVersion).isEqualTo(gemma.id)
        }

    @Test
    fun `a stream fails over before its first chunk`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, failures = failures(AttemptOutcome.FAILED))
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)
            val routing = RoutingContext("r1")

            val chunks = withContext(routing) { model(nano, gemma).generateContentStream(request).toList() }

            assertThat(chunks.map { it.text() })
                .containsExactly("first from ${gemma.id}", "second from ${gemma.id}")
                .inOrder()
            assertThat(chunks.map { it.modelVersion }.toSet()).containsExactly(gemma.id)
            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
        }

    @Test
    fun `a stream retries while busy`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, failures = failures(AttemptOutcome.BUSY))
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)

            val chunks = model(nano, gemma).generateContentStream(request).toList()

            assertThat(currentTime).isEqualTo(200)
            assertThat(chunks.first().modelVersion).isEqualTo(nano.id)
            assertThat(gemma.calls).isEqualTo(0)
        }

    @Test
    fun `a stream that already produced text never switches engines`() =
        runTest {
            val nano =
                FakeEngine(
                    EngineKind.NANO_STABLE,
                    failures = failures(AttemptOutcome.FAILED),
                    streamedBeforeFailure = 1,
                )
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)
            val seen = mutableListOf<String?>()
            var failure: Throwable? = null

            model(nano, gemma)
                .generateContentStream(request)
                .onEach { seen += it.text() }
                .catch { failure = it }
                .collect()

            assertThat(seen).containsExactly("partial 0 from ${nano.id}")
            assertThat(failure).isInstanceOf(FakeFailure::class.java)
            assertThat(gemma.calls).isEqualTo(0)
        }

    @Test
    fun `a failure in the collector is not mistaken for an engine failure`() {
        val nano = FakeEngine(EngineKind.NANO_STABLE)
        val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.test.runTest {
                model(nano, gemma)
                    .generateContentStream(request)
                    .collect { throw IllegalArgumentException("collector") }
            }
        }
        assertThat(nano.calls).isEqualTo(1)
        assertThat(gemma.calls).isEqualTo(0)
    }

    @Test
    fun `concurrent requests keep separate traces`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, failures = failures(AttemptOutcome.BUSY))
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)
            val subject = model(nano, gemma)
            val first = RoutingContext("first")
            val second = RoutingContext("second", language = DetectedLanguage.of("hi"))

            val a = async(first) { subject.generateContent(request) }
            val b = async(second) { subject.generateContent(request) }
            a.await()
            b.await()

            assertThat(first.trace.map { it.engine }.toSet()).containsExactly(EngineKind.NANO_STABLE)
            assertThat(second.trace.map { it.engine }).containsExactly(EngineKind.GEMMA_LITERTLM)
        }

    @Test
    fun `status is ready if any engine is, otherwise the most hopeful`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, status = OnDeviceModelStatusInterop.DOWNLOADABLE)
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM, status = OnDeviceModelStatusInterop.AVAILABLE)
            assertThat(model(nano, gemma).checkStatus()).isEqualTo(OnDeviceModelStatusInterop.AVAILABLE)

            gemma.status = OnDeviceModelStatusInterop.DOWNLOADING
            assertThat(model(nano, gemma).checkStatus()).isEqualTo(OnDeviceModelStatusInterop.DOWNLOADING)

            gemma.status = OnDeviceModelStatusInterop.UNAVAILABLE
            assertThat(model(nano, gemma).checkStatus()).isEqualTo(OnDeviceModelStatusInterop.DOWNLOADABLE)

            nano.status = OnDeviceModelStatusInterop.UNAVAILABLE
            assertThat(model(nano, gemma).checkStatus()).isEqualTo(OnDeviceModelStatusInterop.UNAVAILABLE)
        }

    @Test
    fun `download goes to the engine that can be downloaded`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, status = OnDeviceModelStatusInterop.UNAVAILABLE)
            val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM, status = OnDeviceModelStatusInterop.DOWNLOADABLE)

            model(nano, gemma).download().toList()

            assertThat(nano.downloads).isEqualTo(0)
            assertThat(gemma.downloads).isEqualTo(1)
        }

    @Test
    fun `download with nothing to fetch fails clearly`() =
        runTest {
            val nano = FakeEngine(EngineKind.NANO_STABLE, status = OnDeviceModelStatusInterop.AVAILABLE)

            val thrown = runCatching { model(nano).download().toList() }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(FirebaseAIOnDeviceNotAvailableException::class.java)
        }
}
