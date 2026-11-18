package app.munin.feature.mirror

import app.munin.vault.WatchSpanRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * The Attention-Analysis pillar's use case: turns the live stream of persisted [WatchSpan]s into
 * a descriptive [MirrorReport]. Reactive — the Mirror updates as new spans land. The window is
 * bounded by [WINDOW] spans (a first honest longitudinal slice; the full multi-month rollup is
 * follow-on work and is labelled as such in the UI).
 */
class Mirror
    @Inject
    constructor(
        private val watchSpans: WatchSpanRepository,
    ) {
        fun observe(): Flow<MirrorReport> =
            watchSpans.observeRecent(WINDOW)
                .map { spans ->
                    // Knowledge yield = spans that produced a Memory Object (⚠️ honest proxy: a
                    // Card-level yield would need a per-memory card_field count; deferred). memoryId is
                    // non-null once extraction linked the span to a persisted Memory Object.
                    val yield = spans.count { it.memoryId != null }
                    MirrorMetrics.compute(spans, knowledgeYield = yield)
                }
                // MirrorMetrics.compute is a multi-pass groupBy/histogram/sort with per-span timezone
                // conversions over up to WINDOW spans — CPU-bound. Without flowOn it runs on the
                // collector's dispatcher (stateIn's Main.immediate), dropping frames on a hot capture
                // stream. Move the compute off the main thread before the collector sees it.
                .flowOn(Dispatchers.Default)

        private companion object {
            const val WINDOW = 500
        }
    }
