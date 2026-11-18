package app.munin.core.testing

import app.munin.core.model.Asserted
import app.munin.core.model.CaptureEvent
import app.munin.core.model.CaptureEventId
import app.munin.core.model.Confidence
import app.munin.core.model.ExtractionKind
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SensitivityCategory
import app.munin.core.model.SessionId
import app.munin.core.model.SignalState
import app.munin.core.model.SourceApp
import java.time.Instant

private val FIXED_TIME: Instant = Instant.parse("2026-01-01T00:00:00Z")

fun testProvenance(modality: Modality = Modality.FUSED): Provenance =
    Provenance(
        modality = modality,
        modelId = "test-engine@1",
        runnerTier = RunnerTier.ON_DEVICE_HIGH,
        evidenceSpan = null,
        extractorVersion = "test@1",
        capturedAt = FIXED_TIME,
    )

fun <T> asserted(
    value: T,
    confidence: Float = 0.9f,
): Asserted<T> = Asserted(value, Confidence(confidence), SignalState.OK, testProvenance())

fun testMemoryObject(
    id: MemoryId = MemoryId.new(),
    sourceApp: SourceApp = SourceApp.TIKTOK,
    capturedAt: Instant = FIXED_TIME,
    summary: String? = null,
    topic: String? = null,
    extractionKind: ExtractionKind = ExtractionKind.OTHER,
    sensitivity: SensitivityCategory = SensitivityCategory.NONE,
): MemoryObject =
    MemoryObject(
        id = id,
        sourceApp = sourceApp,
        capturedAt = capturedAt,
        summary = summary?.let { asserted(it) },
        topic = topic?.let { asserted(it) },
        extractionKind = extractionKind,
        sensitivity = sensitivity,
    )

fun testCaptureEvent(
    id: CaptureEventId = CaptureEventId.new(),
    sessionId: SessionId = SessionId.new(),
    sourceApp: SourceApp = SourceApp.TIKTOK,
    onScreenText: String? = null,
    captionText: String? = null,
    creatorHandle: String? = null,
): CaptureEvent =
    CaptureEvent(
        id = id,
        sourceApp = sourceApp,
        occurredAt = FIXED_TIME,
        sessionId = sessionId,
        onScreenText = onScreenText,
        captionText = captionText,
        creatorHandle = creatorHandle,
    )
