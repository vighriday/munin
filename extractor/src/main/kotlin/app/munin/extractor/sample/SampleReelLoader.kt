package app.munin.extractor.sample

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninError
import app.munin.core.common.MuninLogger
import app.munin.core.common.asSuccess
import app.munin.core.model.MemoryId
import app.munin.core.model.SourceApp
import app.munin.extractor.catchup.CatchUpQueue
import app.munin.recorder.service.SpanOutcome
import app.munin.recorder.service.SpanPipeline
import app.munin.segmenter.AttentionScorer
import app.munin.segmenter.SegmenterConfig
import app.munin.vault.MemoryRepository
import app.munin.vault.RetentionEngine
import app.munin.vault.SampleReels
import app.munin.vault.SessionRepository
import app.munin.vault.SourceAppContents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Loads the sample reels through the capture spine's own [SpanPipeline]: each becomes a saved watch
 * span, a Tier-1 memory with its vector, graph edges and card, and an ingestion job for Tier-2. Then
 * it wakes the foreground catch-up, which reads those jobs through hybrid inference while the person
 * watches the cards fill in. Nothing here is a second path; a sample differs from a captured reel only
 * in its source app.
 *
 * Loading skips every sample whose span is already stored, so loading twice adds nothing. Removing
 * goes through [RetentionEngine.deleteFrom], the cascade a user's own delete takes. Both hold one
 * lock, so a double tap can't run two loads side by side.
 */
@Singleton
class SampleReelLoader internal constructor(
    private val source: SampleMemorySource,
    private val contents: SourceAppContents,
    private val memories: MemoryRepository,
    private val sessions: SessionRepository,
    private val pipeline: SpanPipeline,
    private val retention: RetentionEngine,
    private val onLoaded: () -> Unit,
    private val sittings: SampleSittings,
    private val clock: MuninClock,
    private val logger: MuninLogger,
) : SampleReels {
    @Inject
    constructor(
        source: SampleMemorySource,
        contents: SourceAppContents,
        memories: MemoryRepository,
        sessions: SessionRepository,
        pipeline: SpanPipeline,
        retention: RetentionEngine,
        catchUp: CatchUpQueue,
        clock: MuninClock,
        logger: MuninLogger,
    ) : this(
        source = source,
        contents = contents,
        memories = memories,
        sessions = sessions,
        pipeline = pipeline,
        retention = retention,
        onLoaded = catchUp::wake,
        sittings = SampleSittings(AttentionScorer(SegmenterConfig.DEFAULT), ZoneId.systemDefault()),
        clock = clock,
        logger = logger,
    )

    private val lock = Mutex()

    override val count: Flow<Int> get() = contents.observeMemoryCount(SourceApp.SAMPLE)

    override suspend fun isSample(memoryId: MemoryId): Boolean =
        memories.getById(memoryId)?.sourceApp == SourceApp.SAMPLE

    override suspend fun load(): AppResult<Int> =
        lock.withLock {
            try {
                store()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.e(TAG, "sample reels failed to load", e)
                AppResult.Failure(MuninError.Storage("failed to load the sample reels", e))
            }
        }

    override suspend fun remove(): AppResult<Int> = lock.withLock { retention.deleteFrom(SourceApp.SAMPLE) }

    private suspend fun store(): AppResult<Int> {
        val file = SampleMemoryFile.parse(source.read())
        val stored = contents.watchSpanIds(SourceApp.SAMPLE)
        val missing =
            sittings
                .build(file, clock.now(), source.packageName)
                .map { sitting -> sitting.copy(spans = sitting.spans.filterNot { it.id in stored }) }
                .filter { it.spans.isNotEmpty() }
        var added = 0
        var dropped = 0
        for (sitting in missing) {
            // Insert-if-absent: a day some samples of which are still stored keeps its session and tally.
            val started = sessions.start(sitting.session)
            if (started is AppResult.Failure) return started
            for (span in sitting.spans) {
                when (pipeline.process(span)) {
                    SpanOutcome.STORED -> added++
                    SpanOutcome.EXCLUDED -> Unit
                    SpanOutcome.DROPPED_VAULT_UNAVAILABLE, SpanOutcome.DROPPED_STORAGE -> dropped++
                }
            }
        }
        if (added > 0) onLoaded()
        logger.i(TAG, "sample reels: $added added, ${stored.size} already stored, $dropped dropped")
        // A dropped span saved nothing, so trying again adds exactly the ones that are missing.
        return if (dropped > 0) {
            AppResult.Failure(MuninError.Storage("$dropped sample reels could not be saved"))
        } else {
            added.asSuccess()
        }
    }

    private companion object {
        const val TAG = "SampleReels"
    }
}
