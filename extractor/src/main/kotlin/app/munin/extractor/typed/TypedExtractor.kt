package app.munin.extractor.typed

import app.munin.core.common.AppResult
import app.munin.core.model.Asserted
import app.munin.core.model.Confidence
import app.munin.core.model.ExtractionKind
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SignalState
import app.munin.extractor.EXTRACTOR_VERSION
import app.munin.extractor.model.FusedSignals
import app.munin.extractor.model.TypedExtraction
import java.time.Instant

/**
 * Routes fused signals to a typed schema and fills it with span-anchored evidence
 * One impl per [ExtractionKind], bound `@IntoMap`. Rule-based
 * impls are the deterministic path; a LangExtract-backed impl can supersede them.
 */
interface TypedExtractor {
    val kind: ExtractionKind

    fun canHandle(signals: FusedSignals): Boolean

    suspend fun extract(signals: FusedSignals): AppResult<TypedExtraction>
}

/** Builds an [Asserted] field with extractor provenance. Shared by rule-based extractors. */
internal fun assertedText(
    value: String,
    confidence: Float,
    modality: Modality,
    at: Instant,
): Asserted<String> =
    Asserted(
        value = value,
        confidence = Confidence(confidence),
        signalState = SignalState.OK,
        // Rule-based typed extraction is deterministic (no model) → honest tier is LOW.
        provenance = Provenance(modality, null, RunnerTier.ON_DEVICE_LOW, null, EXTRACTOR_VERSION, at),
    )

internal fun assertedInt(
    value: Int,
    confidence: Float,
    modality: Modality,
    at: Instant,
): Asserted<Int> =
    Asserted(
        value = value,
        confidence = Confidence(confidence),
        signalState = SignalState.OK,
        // Rule-based typed extraction is deterministic (no model) → honest tier is LOW.
        provenance = Provenance(modality, null, RunnerTier.ON_DEVICE_LOW, null, EXTRACTOR_VERSION, at),
    )
