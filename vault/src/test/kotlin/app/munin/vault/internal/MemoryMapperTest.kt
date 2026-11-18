package app.munin.vault.internal

import app.munin.core.model.Asserted
import app.munin.core.model.Confidence
import app.munin.core.model.ExtractionKind
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SignalState
import app.munin.core.model.SourceApp
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

/**
 * Proves per-field provenance is PERSISTED and read back truthfully — the fix for
 * a bug where the Vault discarded provenance on write and fabricated a fixed
 * `persisted@1` stub on read. A round-trip must preserve the real modality/model/tier/version.
 */
class MemoryMapperTest {
    private val capturedAt = Instant.parse("2026-07-13T10:00:00Z")

    private fun asserted(
        value: String,
        modality: Modality,
        confidence: Float,
        version: String,
        modelId: String?,
    ) = Asserted(
        value = value,
        confidence = Confidence(confidence),
        signalState = SignalState.OK,
        provenance =
            Provenance(
                modality = modality,
                modelId = modelId,
                runnerTier = RunnerTier.ON_DEVICE_LOW,
                evidenceSpan = null,
                extractorVersion = version,
                capturedAt = capturedAt,
            ),
    )

    @Test
    fun `field provenance round-trips truthfully, not as a fabricated stub`() {
        val original =
            MemoryObject(
                id = MemoryId("mem-1"),
                sourceApp = SourceApp.INSTAGRAM_REELS,
                capturedAt = capturedAt,
                extractionKind = ExtractionKind.RECIPE,
                summary = asserted("pasta in 3 steps", Modality.CAPTION, 0.82f, "caption_parser@2", null),
                onScreenText = asserted("BUY NOW", Modality.OCR, 0.71f, "mlkit_ocr@1", "mlkit_ocr"),
            )

        val restored = original.toEntity().toDomain()

        // summary provenance survives exactly — no persisted@1 stub.
        val summary = restored.summary!!
        assertThat(summary.value).isEqualTo("pasta in 3 steps")
        assertThat(summary.confidence.value).isEqualTo(0.82f)
        assertThat(summary.provenance.modality).isEqualTo(Modality.CAPTION)
        assertThat(summary.provenance.extractorVersion).isEqualTo("caption_parser@2")
        assertThat(summary.provenance.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_LOW)
        assertThat(summary.provenance.capturedAt).isEqualTo(capturedAt)

        // on-screen text keeps its OWN distinct provenance (real modelId), proving it's per-field.
        val ocr = restored.onScreenText!!
        assertThat(ocr.provenance.modality).isEqualTo(Modality.OCR)
        assertThat(ocr.provenance.modelId).isEqualTo("mlkit_ocr")
        assertThat(ocr.confidence.value).isEqualTo(0.71f)
    }

    @Test
    fun `absent fields stay absent and claim no provenance`() {
        val original =
            MemoryObject(
                id = MemoryId("mem-2"),
                sourceApp = SourceApp.YOUTUBE_SHORTS,
                capturedAt = capturedAt,
            )

        val restored = original.toEntity().toDomain()

        assertThat(restored.summary).isNull()
        assertThat(restored.transcript).isNull()
        assertThat(restored.onScreenText).isNull()
        assertThat(restored.topic).isNull()
    }
}
