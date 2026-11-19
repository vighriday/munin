package app.munin.recorder.service

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninError
import app.munin.core.crypto.VaultLockedException
import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.observability.TelemetryBus
import app.munin.observability.model.TelemetryEvent
import app.munin.recorder.ExtractionScheduler
import app.munin.recorder.RealtimeExtractionSink
import app.munin.vault.SpanIngestor
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

class SpanPipelineTest {
    private val ingestor = mockk<SpanIngestor>()
    private val closedSpans = mutableListOf<WatchSpan>()
    private var sinkFailure: Exception? = null
    private val sink =
        object : RealtimeExtractionSink {
            override suspend fun onSpanClosed(span: WatchSpan) {
                sinkFailure?.let { throw it }
                closedSpans += span
            }
        }
    private val scheduled = mutableListOf<String>()
    private val scheduler =
        object : ExtractionScheduler {
            override fun schedule(itemId: String) {
                scheduled += itemId
            }
        }
    private val emitted = mutableListOf<TelemetryEvent>()
    private val telemetry =
        object : TelemetryBus {
            override fun emit(event: TelemetryEvent) {
                emitted += event
            }

            override val events: Flow<TelemetryEvent> = emptyFlow()
        }
    private val clock =
        object : MuninClock {
            override fun now(): Instant = Instant.EPOCH
        }

    private val span =
        WatchSpan(
            id = WatchSpanId("01980001-0000-7000-8000-000000000000"),
            sessionId = SessionId.new(),
            sourceApp = SourceApp.TIKTOK,
            enterAt = Instant.EPOCH,
            exitAt = Instant.ofEpochMilli(3_000),
            dwellMs = 3_000,
            loopCount = 0,
            wasReplayed = false,
            interacted = false,
            interactions = emptySet(),
            exitVelocity = 900f,
            contentHash = "h",
            attention =
                AttentionSignals(
                    dwellBucket = DwellBucket.BRIEF,
                    wasReplayed = false,
                    interacted = false,
                    deviceStillness = 0.5f,
                    exitVelocity = 900f,
                    score = 0.3f,
                ),
        )

    private val pipeline = SpanPipeline(ingestor, sink, scheduler, telemetry, clock)

    @Test
    fun `stores, extracts and schedules a span`() =
        runTest {
            coEvery { ingestor.ingest(span) } returns AppResult.Success(Unit)

            assertThat(pipeline.process(span)).isEqualTo(SpanOutcome.STORED)

            assertThat(closedSpans).containsExactly(span)
            assertThat(scheduled).containsExactly(span.id.value)
            assertThat(emitted).isEmpty()
        }

    @Test
    fun `drops the span when the vault is locked, reporting it once`() =
        runTest {
            coEvery { ingestor.ingest(span) } returns
                AppResult.Failure(MuninError.Storage("save failed", VaultLockedException()))

            assertThat(pipeline.process(span)).isEqualTo(SpanOutcome.DROPPED_VAULT_UNAVAILABLE)

            assertThat(closedSpans).isEmpty()
            assertThat(scheduled).isEmpty()
            assertThat(emitted).hasSize(1)
            assertThat(emitted.single().message).contains("vault locked")
        }

    @Test
    fun `drops the span when extraction hits the locked vault`() =
        runTest {
            coEvery { ingestor.ingest(span) } returns AppResult.Success(Unit)
            sinkFailure = IllegalStateException("open failed", VaultLockedException())

            assertThat(pipeline.process(span)).isEqualTo(SpanOutcome.DROPPED_VAULT_UNAVAILABLE)

            assertThat(scheduled).isEmpty()
        }

    @Test
    fun `other storage failures keep the existing behaviour and still extract`() =
        runTest {
            coEvery { ingestor.ingest(span) } returns AppResult.Failure(MuninError.Storage("disk full"))

            assertThat(pipeline.process(span)).isEqualTo(SpanOutcome.STORED)

            assertThat(closedSpans).containsExactly(span)
        }
}
