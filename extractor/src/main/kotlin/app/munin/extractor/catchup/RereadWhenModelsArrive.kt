package app.munin.extractor.catchup

import app.munin.core.ai.ondevice.GemmaModelManager
import app.munin.core.ai.ondevice.GemmaState
import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.model.Uuid
import app.munin.core.routing.PrivacyMode
import app.munin.vault.IngestionJob
import app.munin.vault.IngestionQueue
import app.munin.vault.ModelRereads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Queues the memories only Munin's rules have read for Tier 2 again. Their first Tier-2 job ended with
 * the rules, because nothing else could run, so without this a reel captured or loaded in Sealed mode,
 * or before Gemma 4 was installed, would keep its rules-only card after a model became allowed.
 */
class ModelRereadScheduler
    @Inject
    constructor(
        private val rereads: ModelRereads,
        private val queue: IngestionQueue,
        private val clock: MuninClock,
        private val logger: MuninLogger,
    ) {
        /** Queues one Tier-2 job per rules-only memory and returns how many were queued. */
        suspend fun queueRulesOnly(): Int {
            // A fresh key per pass, so a memory whose earlier job already finished is queued again.
            val pass = clock.now().toEpochMilli()
            var queued = 0
            for (memory in rereads.rulesOnly()) {
                val job =
                    IngestionJob(
                        id = Uuid.v7(),
                        idempotencyKey = "reread:$pass:${memory.spanId.value}",
                        watchSpanId = memory.spanId.value,
                        memoryId = memory.memoryId.value,
                    )
                if (queue.enqueue(job) is AppResult.Success) queued++
            }
            logger.i(TAG, "rules-only memories queued for a model: $queued")
            return queued
        }

        private companion object {
            const val TAG = "ModelReread"
        }
    }

/** True while a model may read a creator's words: the cloud outside Sealed mode, or Gemma 4 on the phone. */
internal fun modelMayRead(
    mode: Flow<PrivacyMode>,
    gemma: Flow<GemmaState>,
): Flow<Boolean> = combine(mode, gemma) { m, g -> m != PrivacyMode.SEALED || g == GemmaState.Ready }

/**
 * Follows the privacy mode and Gemma 4 for the life of the process. Each time a model becomes able to
 * read creator text, the rules-only memories are queued again and the foreground catch-up is woken, so
 * their cards fill in while Munin is open. The state at launch only sets the baseline.
 */
@Singleton
class RereadWhenModelsArrive
    @Inject
    constructor(
        private val settings: SettingsDataStore,
        private val gemma: GemmaModelManager,
        private val scheduler: ModelRereadScheduler,
        private val catchUp: CatchUpQueue,
        private val logger: MuninLogger,
    ) {
        suspend fun follow() {
            modelMayRead(settings.privacyMode, gemma.state)
                .distinctUntilChanged()
                .drop(1)
                .filter { it }
                .collect {
                    try {
                        if (scheduler.queueRulesOnly() > 0) catchUp.wake()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // A locked vault can't be read; the next change, or a capture, tries again.
                        logger.w(TAG, "could not queue rules-only memories: ${e.message}")
                    }
                }
        }

        private companion object {
            const val TAG = "ModelReread"
        }
    }
