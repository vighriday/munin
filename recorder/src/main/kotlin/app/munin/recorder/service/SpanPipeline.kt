package app.munin.recorder.service

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.crypto.isVaultUnavailable
import app.munin.core.model.WatchSpan
import app.munin.observability.TelemetryBus
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.recorder.ExtractionOutcome
import app.munin.recorder.ExtractionScheduler
import app.munin.recorder.RealtimeExtractionSink
import app.munin.vault.SpanIngestor
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

/** What happened to a closed watch span. */
enum class SpanOutcome {
    /** Saved and queued for deeper extraction, with a memory if one could be extracted now. */
    STORED,

    /** Dropped because the vault could not open (phone locked, app-locked, or key lost). */
    DROPPED_VAULT_UNAVAILABLE,

    /** Dropped because the save itself failed, for example on a full disk. */
    DROPPED_STORAGE,

    /** Its content is excluded, so only the fact that a reel was watched was saved. */
    EXCLUDED,
}

/**
 * Takes a closed watch span through storage and extraction: classify it, save it, turn it into a
 * memory now, and queue deeper extraction. Excluded content is recognised before the save, so it never
 * reaches the database.
 *
 * A failed save is dropped and reported, never counted as stored and never allowed to fail the capture
 * service. That's the fail-closed choice: a reel watched in the instant the phone locked is lost, and
 * nothing else is.
 */
class SpanPipeline
    @Inject
    constructor(
        private val spanIngestor: SpanIngestor,
        private val realtimeExtractionSink: RealtimeExtractionSink,
        private val extractionScheduler: ExtractionScheduler,
        private val telemetry: TelemetryBus,
        private val clock: MuninClock,
    ) {
        suspend fun process(span: WatchSpan): SpanOutcome =
            try {
                if (realtimeExtractionSink.isExcluded(span)) storeWithoutContent(span) else storeAndExtract(span)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e)
            }

        private suspend fun storeWithoutContent(span: WatchSpan): SpanOutcome =
            when (val saved = spanIngestor.ingestWithoutContent(span)) {
                is AppResult.Failure -> failed(saved.error.cause)
                is AppResult.Success -> SpanOutcome.EXCLUDED
            }

        private suspend fun storeAndExtract(span: WatchSpan): SpanOutcome {
            val saved = spanIngestor.ingest(span)
            if (saved is AppResult.Failure) return failed(saved.error.cause)
            return when (realtimeExtractionSink.onSpanClosed(span)) {
                ExtractionOutcome.SAVED, ExtractionOutcome.NOT_EXTRACTED -> {
                    extractionScheduler.schedule(span.id.value)
                    SpanOutcome.STORED
                }
                ExtractionOutcome.VAULT_UNAVAILABLE -> dropped(SpanOutcome.DROPPED_VAULT_UNAVAILABLE)
                ExtractionOutcome.STORAGE_FAILED -> dropped(SpanOutcome.DROPPED_STORAGE)
            }
        }

        /** Room may wrap the vault failure, so this looks through the whole cause chain. */
        private fun failed(cause: Throwable?): SpanOutcome =
            dropped(
                if (cause?.isVaultUnavailable() == true) {
                    SpanOutcome.DROPPED_VAULT_UNAVAILABLE
                } else {
                    SpanOutcome.DROPPED_STORAGE
                },
            )

        private fun dropped(outcome: SpanOutcome): SpanOutcome {
            telemetry.lifecycle(
                component = ComponentType.ACCESSIBILITY_SERVICE,
                label = "span-pipeline",
                state = HealthState.DEGRADED,
                now = clock.now(),
                message =
                    if (outcome == SpanOutcome.DROPPED_VAULT_UNAVAILABLE) {
                        "span dropped: vault locked"
                    } else {
                        "span dropped: save failed"
                    },
            )
            return outcome
        }
    }
