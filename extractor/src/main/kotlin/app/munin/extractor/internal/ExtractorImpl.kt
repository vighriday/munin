package app.munin.extractor.internal

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.getOrNull
import app.munin.core.model.Asserted
import app.munin.core.model.CaptureEvent
import app.munin.core.model.Confidence
import app.munin.core.model.CreatorId
import app.munin.core.model.CreatorRef
import app.munin.core.model.MediaRef
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SensitivityCategory
import app.munin.core.model.SignalState
import app.munin.extractor.EXTRACTOR_VERSION
import app.munin.extractor.ExtractionResult
import app.munin.extractor.Extractor
import app.munin.extractor.classify.SensitivityClassifier
import app.munin.extractor.guard.HallucinationGuard
import app.munin.extractor.model.ExtractionProgress
import app.munin.extractor.model.FusedSignals
import app.munin.extractor.model.OcrText
import app.munin.extractor.model.TypedExtraction
import app.munin.extractor.stage.CaptionParser
import app.munin.extractor.typed.ContentTypeClassifier
import app.munin.extractor.typed.TypedExtractor
import app.munin.observability.TelemetryBus
import app.munin.observability.data
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deterministic realtime extraction: build fused signals from the capture event,
 * classify the content type, run the matching typed extractor, and assemble a
 * Memory Object whose surfaced fields (summary, topic) are **grounded** by the
 * hallucination guard. Heavy ML stages (Gemma 4 / whisper via `:core-ml`) extend
 * this in the deferred tier.
 */
@Singleton
internal class ExtractorImpl
    @Inject
    constructor(
        private val classifier: ContentTypeClassifier,
        private val captionParser: CaptionParser,
        private val guard: HallucinationGuard,
        private val typedExtractors: Set<@JvmSuppressWildcards TypedExtractor>,
        private val clock: MuninClock,
        private val telemetry: TelemetryBus,
        private val sensitivityClassifier: SensitivityClassifier,
    ) : Extractor {
        private val progress = ConcurrentHashMap<String, MutableStateFlow<ExtractionProgress>>()

        override suspend fun extract(event: CaptureEvent): AppResult<ExtractionResult> {
            val now = clock.now()
            val corr = event.id.value
            telemetry.lifecycle(
                component = ComponentType.EXTRACTOR_STAGE,
                label = "realtime",
                state = HealthState.HEALTHY,
                now = now,
                message = "extract ${event.sourceApp.name}",
                sessionId = event.sessionId.value,
            )
            val signals = buildSignals(event)

            val kind = classifier.classify(signals)
            telemetry.data(
                component = ComponentType.EXTRACTOR_STAGE,
                label = "classify",
                now = now,
                message = "kind=${kind.name}",
                correlationId = corr,
                sessionId = event.sessionId.value,
            )
            val typed =
                typedExtractors
                    .firstOrNull { it.kind == kind && it.canHandle(signals) }
                    ?.extract(signals)?.getOrNull()
                    ?: TypedExtraction.Untyped

            val summary =
                signals.caption
                    ?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
                    ?.let { guarded(it, signals, now, Modality.CAPTION, "summary", corr, event.sessionId.value) }

            val topic =
                signals.caption
                    ?.let { captionParser.parse(it).hashtags.firstOrNull()?.text?.removePrefix("#") }
                    ?.let { guarded(it, signals, now, Modality.CAPTION, "topic", corr, event.sessionId.value) }

            // On-device sensitivity classification over ALL available text (caption + OCR). Before
            // this every memory was NONE and the sensitivity gates in every aggregate/export query
            // excluded nothing; setting it here makes those gates protect real data. Text never leaves
            // the device — the classifier is a pure keyword/pattern pass.
            val sensitivity = sensitivityClassifier.classify(sensitivityText(event))
            if (sensitivity != SensitivityCategory.NONE) {
                telemetry.data(
                    component = ComponentType.EXTRACTOR_STAGE,
                    label = "sensitivity",
                    now = now,
                    // Category name only — never the classified text.
                    message = "category=${sensitivity.name}",
                    correlationId = corr,
                    sessionId = event.sessionId.value,
                    attributes = mapOf("level" to sensitivity.level.name),
                )
            }

            val memory =
                MemoryObject(
                    id = MemoryId.new(),
                    sourceApp = event.sourceApp,
                    capturedAt = event.occurredAt,
                    sessionId = event.sessionId,
                    creator = event.creatorHandle?.let { CreatorRef(CreatorId.new(), it) },
                    summary = summary,
                    onScreenText =
                        event.onScreenText
                            ?.takeIf { it.isNotBlank() }
                            ?.let { field(it, OCR_CONF, Modality.OCR, now) },
                    topic = topic,
                    sensitivity = sensitivity,
                    extractionKind = kind,
                    media = event.mediaBlobId?.let { MediaRef(blobId = it, mimeType = "video/mp4", sizeBytes = 0L) },
                    createdAt = now,
                    updatedAt = now,
                )

            telemetry.data(
                component = ComponentType.EXTRACTOR_STAGE,
                label = "realtime",
                now = clock.now(),
                message = "memory ${memory.id.value} ready",
                correlationId = memory.id.value,
                sessionId = event.sessionId.value,
                attributes =
                    mapOf(
                        "kind" to kind.name,
                        "summary" to (summary != null).toString(),
                        "topic" to (topic != null).toString(),
                    ),
            )
            return AppResult.Success(ExtractionResult(memory, typed))
        }

        override fun observeProgress(itemId: String): Flow<ExtractionProgress> =
            progress.getOrPut(itemId) {
                MutableStateFlow(ExtractionProgress(emptySet(), null, SignalState.OK))
            }

        /** All on-device text a sensitivity decision can draw on: caption + on-screen OCR. */
        private fun sensitivityText(event: CaptureEvent): String =
            listOfNotNull(event.captionText, event.onScreenText)
                .filter { it.isNotBlank() }
                .joinToString("\n")

        private fun buildSignals(event: CaptureEvent): FusedSignals =
            FusedSignals(
                ocr =
                    event.onScreenText
                        ?.takeIf { it.isNotBlank() }
                        ?.let { listOf(OcrText(it, startOffset = 0, confidence = OCR_CONF)) }
                        .orEmpty(),
                caption = event.captionText,
            )

        @Suppress("LongParameterList")
        private fun guarded(
            value: String,
            signals: FusedSignals,
            at: Instant,
            modality: Modality,
            fieldName: String,
            correlationId: String,
            sessionId: String,
        ): Asserted<String>? {
            val verified = guard.verify(field(value, CAPTION_CONF, modality, at), signals)
            if (verified == null) {
                // The honest anti-hallucination signal: an ungrounded field was dropped, not surfaced.
                telemetry.data(
                    component = ComponentType.EXTRACTOR_STAGE,
                    label = "guard",
                    now = at,
                    message = "dropped ungrounded $fieldName",
                    correlationId = correlationId,
                    sessionId = sessionId,
                    attributes = mapOf("field" to fieldName, "grounded" to "false"),
                )
            }
            return verified
        }

        private fun field(
            value: String,
            confidence: Float,
            modality: Modality,
            at: Instant,
        ): Asserted<String> =
            Asserted(
                value = value,
                confidence = Confidence(confidence),
                signalState = SignalState.OK,
                // Realtime extraction is purely deterministic (caption/OCR parsing) — no model runs here,
                // so the honest runner tier is ON_DEVICE_LOW, never HIGH.
                provenance = Provenance(modality, null, RunnerTier.ON_DEVICE_LOW, null, EXTRACTOR_VERSION, at),
            )

        private companion object {
            const val OCR_CONF = 0.8f
            const val CAPTION_CONF = 0.82f
        }
    }
