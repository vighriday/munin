package app.munin.recorder.service

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.crypto.isVaultUnavailable
import app.munin.core.model.WatchSpan
import app.munin.observability.TelemetryBus
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.recorder.ExtractionScheduler
import app.munin.recorder.RealtimeExtractionSink
import app.munin.vault.SpanIngestor
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

/** What happened to a closed watch span. */
enum class SpanOutcome {
    /** Saved, extracted into a memory, and queued for deeper extraction. */
    STORED,

    /** Dropped because the vault could not open (phone locked, app-locked, or key lost). */
    DROPPED_VAULT_UNAVAILABLE,
}

/**
 * Takes a closed watch span through storage and extraction: save it, turn it into a memory now, and
 * queue deeper extraction.
 *
 * If the vault can't open, the span is dropped and the drop is reported, instead of failing the
 * capture service. That's the fail-closed choice: a reel watched in the instant the phone locked is
 * lost, and nothing else is.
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
        suspend fun process(span: WatchSpan): SpanOutcome {
            try {
                val saved = spanIngestor.ingest(span)
                if (saved is AppResult.Failure && saved.error.cause?.isVaultUnavailable() == true) {
                    return dropped()
                }
                realtimeExtractionSink.onSpanClosed(span) // span → deterministic Memory Object, persisted now
                extractionScheduler.schedule(span.id.value)
                return SpanOutcome.STORED
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Room may wrap the vault failure; look through the cause chain.
                if (!e.isVaultUnavailable()) throw e
                return dropped()
            }
        }

        private fun dropped(): SpanOutcome {
            telemetry.lifecycle(
                component = ComponentType.ACCESSIBILITY_SERVICE,
                label = "span-pipeline",
                state = HealthState.DEGRADED,
                now = clock.now(),
                message = "span dropped: vault locked",
            )
            return SpanOutcome.DROPPED_VAULT_UNAVAILABLE
        }
    }
