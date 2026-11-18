package app.munin.vault.internal

import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.database.dao.MemoryDao
import app.munin.core.database.dao.RevisitDao
import app.munin.core.database.dao.WatchSpanDao
import app.munin.core.database.entity.RevisitStateEntity
import app.munin.core.model.MemoryId
import app.munin.vault.RevisitItem
import app.munin.vault.RevisitQueue
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Room-backed [RevisitQueue] (automation T2). Candidate ids come from [RevisitDao.revisitCandidates] (already
 * sensitivity-gated + dismiss-aware); this maps each to a [RevisitItem] with an honest reason derived
 * from the reel's strongest real signal. All Vault-side — no external app is touched.
 */
internal class RevisitQueueImpl
    @Inject
    constructor(
        private val revisitDao: RevisitDao,
        private val memoryDao: MemoryDao,
        private val watchSpanDao: WatchSpanDao,
        private val clock: MuninClock,
        private val dispatchers: DispatcherProvider,
    ) : RevisitQueue {
        override suspend fun candidates(limit: Int): List<RevisitItem> =
            withContext(dispatchers.io) {
                revisitDao.revisitCandidates(RevisitQueue.MIN_ATTENTION, limit).mapNotNull { memoryId ->
                    val memory = memoryDao.getById(memoryId) ?: return@mapNotNull null
                    val spans = watchSpanDao.forMemory(memoryId)
                    val dwellMs = spans.maxOfOrNull { it.dwellMs } ?: 0L
                    RevisitItem(
                        memoryId = MemoryId(memoryId),
                        title = memory.summary ?: memory.topic ?: "(reel)",
                        creator = memory.creatorHandle,
                        reason = reasonFor(spans),
                        dwellMs = dwellMs,
                    )
                }
            }

        /** The honest headline reason this reel qualified — the strongest real signal on its spans. */
        private fun reasonFor(spans: List<app.munin.core.database.entity.WatchSpanEntity>): String =
            when {
                spans.any { it.wasReplayed } -> "You rewatched this"
                spans.any { it.interacted } -> "You interacted with this"
                spans.any { it.dwellBucket == "DEEP" } -> "You lingered on this"
                else -> "You gave this your attention"
            }

        override suspend fun dismiss(id: MemoryId) =
            withContext(dispatchers.io) {
                revisitDao.setState(RevisitStateEntity(id.value, STATUS_DISMISSED, clock.now().toEpochMilli()))
            }

        override suspend fun markReviewed(id: MemoryId) =
            withContext(dispatchers.io) {
                revisitDao.setState(RevisitStateEntity(id.value, STATUS_REVIEWED, clock.now().toEpochMilli()))
            }

        private companion object {
            const val STATUS_DISMISSED = "DISMISSED"
            const val STATUS_REVIEWED = "REVIEWED"
        }
    }
