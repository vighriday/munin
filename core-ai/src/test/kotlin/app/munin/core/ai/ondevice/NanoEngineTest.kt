package app.munin.core.ai.ondevice

import app.munin.core.routing.EngineAvailability
import com.google.common.truth.Truth.assertThat
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceUnknownException
import com.google.firebase.ai.ondevice.interop.OnDeviceModelStatusInterop
import com.google.mlkit.genai.common.GenAiException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class NanoEngineTest {
    private fun genAi(code: Int) = GenAiException("error", null, code)

    /** How Firebase's wrapper delivers the codes it has no exception type for. */
    private fun wrapped(code: Int) = FirebaseAIOnDeviceUnknownException("wrapped", genAi(code))

    @Test
    fun `the aicore code is read through firebase's wrapper`() {
        assertThat(NanoFailures.classify(wrapped(GenAiException.ErrorCode.BUSY))).isEqualTo(AttemptOutcome.BUSY)
        assertThat(NanoFailures.classify(wrapped(GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED)))
            .isEqualTo(AttemptOutcome.QUOTA_EXHAUSTED)
        assertThat(NanoFailures.classify(wrapped(GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED)))
            .isEqualTo(AttemptOutcome.BLOCKED_IN_BACKGROUND)
    }

    @Test
    fun `codes meaning no nano on this phone are unavailable`() {
        listOf(
            GenAiException.ErrorCode.NOT_AVAILABLE,
            GenAiException.ErrorCode.NOT_SUPPORTED,
            GenAiException.ErrorCode.AICORE_INCOMPATIBLE,
            GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE,
        ).forEach { code ->
            assertThat(NanoFailures.classify(genAi(code))).isEqualTo(AttemptOutcome.UNAVAILABLE)
        }
    }

    @Test
    fun `anything else is a plain failure`() {
        assertThat(NanoFailures.classify(genAi(GenAiException.ErrorCode.REQUEST_TOO_LARGE)))
            .isEqualTo(AttemptOutcome.FAILED)
        assertThat(NanoFailures.classify(IllegalStateException("no code"))).isEqualTo(AttemptOutcome.FAILED)
    }

    @Test
    fun `quota lasts until the next local midnight and no longer`() {
        val zone = ZoneId.of("Asia/Kolkata")
        val clock = MutableClock(Instant.parse("2026-11-22T10:00:00Z"), zone)
        val quota = NanoQuotaTracker(clock)
        assertThat(quota.isExhausted).isFalse()

        quota.markExhausted()
        assertThat(quota.isExhausted).isTrue()

        // 18:29:59 UTC is 23:59:59 in Kolkata, one second before its midnight.
        clock.now = Instant.parse("2026-11-22T18:29:59Z")
        assertThat(quota.isExhausted).isTrue()

        clock.now = clock.now.plus(Duration.ofSeconds(1))
        assertThat(quota.isExhausted).isFalse()
    }

    @Test
    fun `availability reflects aicore, quota and the remote switch`() =
        runTest {
            val model = FakeEngine(EngineKind.NANO_STABLE, status = OnDeviceModelStatusInterop.AVAILABLE)
            var enabled = true
            val clock = MutableClock(Instant.parse("2026-11-22T10:00:00Z"), ZoneOffset.UTC)
            val quota = NanoQuotaTracker(clock)
            val engine = NanoEngine(model, quota, enabled = { enabled })

            assertThat(engine.availability()).isEqualTo(EngineAvailability.READY)

            model.status = OnDeviceModelStatusInterop.DOWNLOADING
            assertThat(engine.availability()).isEqualTo(EngineAvailability.DOWNLOADING)

            model.status = OnDeviceModelStatusInterop.DOWNLOADABLE
            assertThat(engine.availability()).isEqualTo(EngineAvailability.ABSENT)

            model.status = OnDeviceModelStatusInterop.AVAILABLE
            engine.onQuotaExhausted()
            assertThat(engine.availability()).isEqualTo(EngineAvailability.EXHAUSTED)

            enabled = false
            assertThat(engine.availability()).isEqualTo(EngineAvailability.ABSENT)
        }

    @Test
    fun `the model id names nano even when aicore cannot say which version`() =
        runTest {
            val clock = MutableClock(Instant.parse("2026-11-22T10:00:00Z"), ZoneOffset.UTC)
            val named =
                NanoEngine(
                    FakeEngine(EngineKind.NANO_STABLE, baseModelName = "nano-v3"),
                    NanoQuotaTracker(clock),
                    enabled = { true },
                )
            val unnamed =
                NanoEngine(
                    FakeEngine(EngineKind.NANO_STABLE, nameFailure = IllegalStateException("no name")),
                    NanoQuotaTracker(clock),
                    enabled = { true },
                )

            assertThat(named.modelId()).isEqualTo("gemini-nano:nano-v3")
            assertThat(unnamed.modelId()).isEqualTo("gemini-nano")
        }

    private class MutableClock(
        var now: Instant,
        private val clockZone: ZoneId,
    ) : Clock() {
        override fun getZone(): ZoneId = clockZone

        override fun withZone(zone: ZoneId): Clock = MutableClock(now, zone)

        override fun instant(): Instant = now
    }
}
