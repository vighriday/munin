package app.munin.extractor.internal

import app.munin.core.common.MuninClock
import app.munin.core.testing.testCaptureEvent
import app.munin.extractor.classify.KeywordSensitivityClassifier
import app.munin.extractor.guard.HallucinationGuard
import app.munin.extractor.stage.CaptionParser
import app.munin.extractor.typed.ContentTypeClassifier
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.model.TelemetryKind
import app.munin.observability.testing.RecordingTelemetryBus
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

/** Verifies the Extractor reports its work to the observability bus, so the God View can show it. */
class ExtractorTelemetryTest {
    private val clock =
        object : MuninClock {
            override fun now(): Instant = Instant.parse("2026-07-06T00:00:00Z")
        }
    private val bus = RecordingTelemetryBus()

    private fun extractor() =
        ExtractorImpl(
            classifier = ContentTypeClassifier(),
            captionParser = CaptionParser(),
            guard = HallucinationGuard(),
            typedExtractors = emptySet(),
            clock = clock,
            telemetry = bus,
            sensitivityClassifier = KeywordSensitivityClassifier(),
        )

    @Test
    fun `extract emits a lifecycle start and a completion data event`() =
        runTest {
            val event = testCaptureEvent(captionText = "3 ingredient pasta #recipe", onScreenText = "pasta")
            extractor().extract(event)

            val lifecycle = bus.byKind(TelemetryKind.LIFECYCLE)
            assertThat(lifecycle).isNotEmpty()
            assertThat(lifecycle.first().component).isEqualTo(ComponentType.EXTRACTOR_STAGE)
            assertThat(lifecycle.first().state).isEqualTo(HealthState.HEALTHY)

            // A "memory ready" completion event carries the kind + which fields survived.
            val completion = bus.recorded.last { it.label == "realtime" && it.message?.contains("ready") == true }
            assertThat(completion.attributes["kind"]).isNotEmpty()
        }

    @Test
    fun `classification result is reported`() =
        runTest {
            val event = testCaptureEvent(captionText = "preheat oven, add 2 cups flour, bake #recipe")
            extractor().extract(event)
            val classify = bus.recorded.first { it.label == "classify" }
            assertThat(classify.message).contains("kind=")
        }

    @Test
    fun `every emitted event carries the session id for correlation`() =
        runTest {
            val event = testCaptureEvent(captionText = "one pot pasta #recipe")
            extractor().extract(event)
            // The panel groups a run by session; the extractor stamps it on all of its events.
            assertThat(bus.recorded).isNotEmpty()
            assertThat(bus.recorded.all { it.sessionId == event.sessionId.value }).isTrue()
        }

    @Test
    fun `sensitive text sets the memory sensitivity category on-device`() =
        runTest {
            val event = testCaptureEvent(captionText = "my doctor changed my blood pressure medication")
            val result = extractor().extract(event)
            val memory = (result as app.munin.core.common.AppResult.Success).data.memory
            assertThat(memory.sensitivity)
                .isEqualTo(app.munin.core.model.SensitivityCategory.HEALTH)

            // Reported to the God View — category name only, never the classified text.
            val sensitivity = bus.recorded.first { it.label == "sensitivity" }
            assertThat(sensitivity.message).isEqualTo("category=HEALTH")
            assertThat(sensitivity.message).doesNotContain("blood pressure")
        }

    @Test
    fun `benign text leaves sensitivity NONE and emits no sensitivity event`() =
        runTest {
            val event = testCaptureEvent(captionText = "creamy cacio e pepe pasta #recipe")
            val result = extractor().extract(event)
            val memory = (result as app.munin.core.common.AppResult.Success).data.memory
            assertThat(memory.sensitivity).isEqualTo(app.munin.core.model.SensitivityCategory.NONE)
            assertThat(bus.recorded.none { it.label == "sensitivity" }).isTrue()
        }
}
