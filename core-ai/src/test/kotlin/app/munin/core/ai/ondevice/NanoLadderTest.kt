package app.munin.core.ai.ondevice

import app.munin.core.routing.EngineAvailability
import app.munin.core.routing.GeminiNanoModel
import com.google.common.truth.Truth.assertThat
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceGenerativeModelFactory
import com.google.firebase.ai.ondevice.interop.GenerateContentRequest
import com.google.firebase.ai.ondevice.interop.GenerationConfig
import com.google.firebase.ai.ondevice.interop.GenerativeModel
import com.google.firebase.ai.ondevice.interop.ModelConfig
import com.google.firebase.ai.ondevice.interop.ModelPreference
import com.google.firebase.ai.ondevice.interop.ModelReleaseStage
import com.google.firebase.ai.ondevice.interop.OnDeviceModelStatusInterop
import com.google.firebase.ai.ondevice.interop.TextPart
import com.google.mlkit.genai.common.GenAiException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

private val AVAILABLE = OnDeviceModelStatusInterop.AVAILABLE
private val DOWNLOADABLE = OnDeviceModelStatusInterop.DOWNLOADABLE
private val DOWNLOADING = OnDeviceModelStatusInterop.DOWNLOADING
private val UNAVAILABLE = OnDeviceModelStatusInterop.UNAVAILABLE

/** A request tries Gemini Nano 4 Full, Nano 4 Fast, the stable Nano, then Gemma, and names what served it. */
@OptIn(ExperimentalCoroutinesApi::class)
class NanoLadderTest {
    private val request = GenerateContentRequest(listOf(TextPart("the easiest weeknight pasta")))
    private val clock = Clock.fixed(Instant.parse("2026-11-22T10:00:00Z"), ZoneOffset.UTC)

    private val fullFailures = ArrayDeque<Throwable>()
    private val fastFailures = ArrayDeque<Throwable>()
    private val full =
        FakeEngine(
            EngineKind.NANO_PREVIEW_FULL,
            status = UNAVAILABLE,
            failures = fullFailures,
            baseModelName = "nano-v4-full",
        )
    private val fast =
        FakeEngine(
            EngineKind.NANO_PREVIEW_FAST,
            status = UNAVAILABLE,
            failures = fastFailures,
            baseModelName = "nano-v4-fast",
        )
    private val stable = FakeEngine(EngineKind.NANO_STABLE, status = UNAVAILABLE, baseModelName = "nano-v3")
    private val gemma = FakeEngine(EngineKind.GEMMA_LITERTLM)

    private val configs = mutableListOf<GenerationConfig?>()
    private val factory =
        object : FirebaseAIOnDeviceGenerativeModelFactory {
            @Deprecated("Use newGenerativeModel(GenerationConfig?) instead")
            override fun newGenerativeModel(): GenerativeModel = newGenerativeModel(null)

            override fun newGenerativeModel(generationConfig: GenerationConfig?): GenerativeModel {
                configs += generationConfig
                return when (generationConfig) {
                    PREVIEW_FULL -> full
                    PREVIEW_FAST -> fast
                    STABLE_FULL -> stable
                    else -> error("Munin never asks for $generationConfig")
                }
            }
        }
    private var nanoEnabled = true
    private val quota = NanoQuotaTracker(clock)
    private val ladder = NanoLadder({ factory }, quota, enabled = { nanoEnabled })

    private fun model(foreground: Boolean = true) =
        MuninOnDeviceModel(ladder.engines(NanoLadder.PREFERRED_CONFIG) + gemma, foreground = { foreground })

    private fun failure(code: Int) = GenAiException("error", null, code)

    @Test
    fun `munin asks for gemini nano 4 full first`() {
        assertThat(NanoLadder.PREFERRED_CONFIG).isEqualTo(PREVIEW_FULL)
        assertThat(NanoLadder.RUNGS.map { it.config })
            .containsExactly(PREVIEW_FULL, PREVIEW_FAST, STABLE_FULL)
            .inOrder()
    }

    @Test
    fun `nano 4 full serves when aicore has it, and the answer says so`() =
        runTest {
            full.status = AVAILABLE
            fast.status = AVAILABLE
            stable.status = AVAILABLE
            val routing = RoutingContext("r1")

            val response = withContext(routing) { model().generateContent(request) }

            assertThat(routing.served?.engine).isEqualTo(EngineKind.NANO_PREVIEW_FULL)
            assertThat(response.modelVersion).isEqualTo("gemini-nano:nano-v4-full")
            assertThat(GeminiNanoModel.displayName(routing.served?.modelId)).isEqualTo("Gemini Nano 4 Full")
            assertThat(fast.calls + stable.calls + gemma.calls).isEqualTo(0)
        }

    @Test
    fun `nano 4 fast serves when full isn't available`() =
        runTest {
            fast.status = AVAILABLE
            stable.status = AVAILABLE
            val routing = RoutingContext("r1")

            withContext(routing) { model().generateContent(request) }

            assertThat(full.calls).isEqualTo(0)
            assertThat(routing.served?.engine).isEqualTo(EngineKind.NANO_PREVIEW_FAST)
            assertThat(GeminiNanoModel.displayName(routing.served?.modelId)).isEqualTo("Gemini Nano 4 Fast")
        }

    @Test
    fun `a phone without nano 4 runs the stable model and it is never called nano 4`() =
        runTest {
            stable.status = AVAILABLE
            val routing = RoutingContext("r1")

            val response = withContext(routing) { model().generateContent(request) }

            assertThat(routing.served?.engine).isEqualTo(EngineKind.NANO_STABLE)
            assertThat(response.modelVersion).isEqualTo("gemini-nano:nano-v3")
            assertThat(GeminiNanoModel.version(routing.served?.modelId)).isEqualTo(3)
            assertThat(GeminiNanoModel.displayName(routing.served?.modelId)).isEqualTo("Gemini Nano 3")
        }

    @Test
    fun `gemma serves when no nano configuration can`() =
        runTest {
            val routing = RoutingContext("r1")

            withContext(routing) { model().generateContent(request) }

            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
            assertThat(full.calls + fast.calls + stable.calls).isEqualTo(0)
        }

    @Test
    fun `a preview request answered by an older model is named for the older model`() =
        runTest {
            val transition =
                FakeEngine(EngineKind.NANO_PREVIEW_FULL, status = AVAILABLE, baseModelName = "nano-v3")
            val engine = NanoEngine(transition, quota, enabled = { true }, kind = EngineKind.NANO_PREVIEW_FULL)
            val routing = RoutingContext("r1")

            withContext(routing) {
                MuninOnDeviceModel(listOf(engine), foreground = { true }).generateContent(request)
            }

            assertThat(routing.served?.engine).isEqualTo(EngineKind.NANO_PREVIEW_FULL)
            assertThat(GeminiNanoModel.version(routing.served?.modelId)).isEqualTo(3)
            assertThat(GeminiNanoModel.displayName(routing.served?.modelId)).isEqualTo("Gemini Nano 3")
        }

    @Test
    fun `a model aicore can't name is recorded as plain gemini nano`() =
        runTest {
            val unnamed =
                FakeEngine(
                    EngineKind.NANO_PREVIEW_FULL,
                    status = AVAILABLE,
                    nameFailure = IllegalStateException("no name"),
                )
            val engine = NanoEngine(unnamed, quota, enabled = { true }, kind = EngineKind.NANO_PREVIEW_FULL)
            val routing = RoutingContext("r1")

            withContext(routing) {
                MuninOnDeviceModel(listOf(engine), foreground = { true }).generateContent(request)
            }

            assertThat(routing.served?.modelId).isEqualTo(GeminiNanoModel.UNIDENTIFIED_ID)
            assertThat(GeminiNanoModel.displayName(routing.served?.modelId)).isEqualTo("Gemini Nano")
        }

    @Test
    fun `a configuration that fails moves to the next one`() =
        runTest {
            full.status = AVAILABLE
            fast.status = AVAILABLE
            fullFailures += failure(GenAiException.ErrorCode.NOT_AVAILABLE)
            val routing = RoutingContext("r1")

            withContext(routing) { model().generateContent(request) }

            assertThat(full.calls).isEqualTo(1)
            assertThat(routing.served?.engine).isEqualTo(EngineKind.NANO_PREVIEW_FAST)
            assertThat(routing.trace.first().outcome).isEqualTo(AttemptOutcome.UNAVAILABLE)
        }

    @Test
    fun `the daily quota ends every nano configuration at once`() =
        runTest {
            full.status = AVAILABLE
            fast.status = AVAILABLE
            stable.status = AVAILABLE
            fullFailures += failure(GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED)
            val routing = RoutingContext("r1")

            withContext(routing) { model().generateContent(request) }

            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
            assertThat(fast.calls + stable.calls).isEqualTo(0)
            assertThat(quota.isExhausted).isTrue()
            assertThat(ladder.engines().map { it.availability() }.toSet())
                .containsExactly(EngineAvailability.EXHAUSTED)
            assertThat(ladder.state().status).isEqualTo(NanoStatus.EXHAUSTED)
        }

    @Test
    fun `busy backs off once and then moves to gemma, not to another nano`() =
        runTest {
            full.status = AVAILABLE
            fast.status = AVAILABLE
            stable.status = AVAILABLE
            repeat(4) { fullFailures += failure(GenAiException.ErrorCode.BUSY) }
            val routing = RoutingContext("r1")

            withContext(routing) { model().generateContent(request) }

            assertThat(currentTime).isEqualTo(3_000)
            assertThat(full.calls).isEqualTo(4)
            assertThat(fast.calls + stable.calls).isEqualTo(0)
            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
        }

    @Test
    fun `aicore's background block moves to gemma without trying another nano`() =
        runTest {
            full.status = AVAILABLE
            fast.status = AVAILABLE
            fullFailures += failure(GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED)
            val routing = RoutingContext("r1")

            withContext(routing) { model().generateContent(request) }

            assertThat(fast.calls).isEqualTo(0)
            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
        }

    @Test
    fun `in the background aicore isn't asked and gemma serves`() =
        runTest {
            full.status = AVAILABLE
            val routing = RoutingContext("r1")

            withContext(routing) { model(foreground = false).generateContent(request) }

            assertThat(full.statusChecks).isEqualTo(0)
            assertThat(full.calls).isEqualTo(0)
            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
        }

    @Test
    fun `a stream walks the same ladder before its first chunk`() =
        runTest {
            full.status = AVAILABLE
            fast.status = AVAILABLE
            fullFailures += failure(GenAiException.ErrorCode.NOT_AVAILABLE)
            val routing = RoutingContext("r1")

            val chunks = withContext(routing) { model().generateContentStream(request).toList() }

            assertThat(chunks.first().modelVersion).isEqualTo("gemini-nano:nano-v4-fast")
            assertThat(routing.served?.engine).isEqualTo(EngineKind.NANO_PREVIEW_FAST)
        }

    @Test
    fun `a streamed quota error skips the other nano configurations`() =
        runTest {
            full.status = AVAILABLE
            fast.status = AVAILABLE
            fullFailures += failure(GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED)
            val routing = RoutingContext("r1")

            withContext(routing) { model().generateContentStream(request).toList() }

            assertThat(fast.calls).isEqualTo(0)
            assertThat(routing.served?.engine).isEqualTo(EngineKind.GEMMA_LITERTLM)
        }

    @Test
    fun `status is ready when nano 4 is, whichever variant`() =
        runTest {
            full.status = DOWNLOADABLE
            fast.status = AVAILABLE

            val state = ladder.state()

            assertThat(state.status).isEqualTo(NanoStatus.READY)
            assertThat(state.availability).isEqualTo(EngineAvailability.READY)
        }

    @Test
    fun `a phone running stable that could fetch nano 4 reports the download of nano 4`() =
        runTest {
            full.status = DOWNLOADABLE
            stable.status = AVAILABLE

            val state = ladder.state()

            assertThat(state.status).isEqualTo(NanoStatus.DOWNLOADABLE)
            assertThat(state.availability).isEqualTo(EngineAvailability.READY)
            assertThat(state.downloadTarget?.kind).isEqualTo(EngineKind.NANO_PREVIEW_FULL)
            assertThat(state.downloadTarget?.modelId()).isEqualTo("gemini-nano:nano-v4-full")
        }

    @Test
    fun `nano 4 downloading is reported while stable keeps serving`() =
        runTest {
            full.status = DOWNLOADING
            stable.status = AVAILABLE

            val state = ladder.state()

            assertThat(state.status).isEqualTo(NanoStatus.DOWNLOADING)
            assertThat(state.availability).isEqualTo(EngineAvailability.READY)
        }

    @Test
    fun `the download falls back to fast and then to stable`() =
        runTest {
            fast.status = DOWNLOADABLE
            stable.status = DOWNLOADABLE
            assertThat(ladder.state().downloadTarget?.kind).isEqualTo(EngineKind.NANO_PREVIEW_FAST)

            fast.status = UNAVAILABLE
            val state = ladder.state()

            assertThat(state.status).isEqualTo(NanoStatus.DOWNLOADABLE)
            assertThat(state.availability).isEqualTo(EngineAvailability.ABSENT)
            assertThat(state.downloadTarget?.kind).isEqualTo(EngineKind.NANO_STABLE)
        }

    @Test
    fun `download fetches nano 4 through the sdk's model`() =
        runTest {
            full.status = DOWNLOADABLE
            stable.status = DOWNLOADABLE

            model().download().toList()

            assertThat(full.downloads).isEqualTo(1)
            assertThat(stable.downloads).isEqualTo(0)
            assertThat(gemma.downloads).isEqualTo(0)
        }

    @Test
    fun `no configuration reports unavailable with nothing to fetch`() =
        runTest {
            val state = ladder.state()

            assertThat(state.status).isEqualTo(NanoStatus.UNAVAILABLE)
            assertThat(state.availability).isEqualTo(EngineAvailability.ABSENT)
            assertThat(state.downloadTarget).isNull()
        }

    @Test
    fun `the remote switch turns off every configuration`() =
        runTest {
            full.status = AVAILABLE
            stable.status = DOWNLOADABLE
            nanoEnabled = false

            val state = ladder.state()

            assertThat(state.status).isEqualTo(NanoStatus.UNAVAILABLE)
            assertThat(state.downloadTarget).isNull()
        }

    @Test
    fun `a build without google's component has no nano`() =
        runTest {
            val absent = NanoLadder({ null }, quota, enabled = { true })

            assertThat(absent.engines()).isEmpty()
            assertThat(absent.state().status).isEqualTo(NanoStatus.UNAVAILABLE)
        }

    @Test
    fun `each configuration's model is built once, because the sdk builds a handle twice`() {
        ladder.engines(NanoLadder.PREFERRED_CONFIG)
        ladder.engines(NanoLadder.PREFERRED_CONFIG)

        assertThat(configs).containsExactly(PREVIEW_FULL, PREVIEW_FAST, STABLE_FULL)
    }

    @Test
    fun `a request for a lower configuration starts there`() {
        assertThat(ladder.engines(PREVIEW_FAST).map { it.kind })
            .containsExactly(EngineKind.NANO_PREVIEW_FAST, EngineKind.NANO_STABLE)
            .inOrder()
        assertThat(ladder.engines(STABLE_FULL).map { it.kind }).containsExactly(EngineKind.NANO_STABLE)
        assertThat(ladder.engines(null).map { it.kind })
            .containsExactly(EngineKind.NANO_PREVIEW_FULL, EngineKind.NANO_PREVIEW_FAST, EngineKind.NANO_STABLE)
            .inOrder()
    }

    private companion object {
        val PREVIEW_FULL = GenerationConfig(ModelConfig(ModelReleaseStage.PREVIEW, ModelPreference.FULL))
        val PREVIEW_FAST = GenerationConfig(ModelConfig(ModelReleaseStage.PREVIEW, ModelPreference.FAST))
        val STABLE_FULL = GenerationConfig(ModelConfig(ModelReleaseStage.STABLE, ModelPreference.FULL))
    }
}
