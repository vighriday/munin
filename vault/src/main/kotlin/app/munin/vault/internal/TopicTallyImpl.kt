package app.munin.vault.internal

import app.munin.core.common.DispatcherProvider
import app.munin.core.database.dao.MemoryDao
import app.munin.core.model.MemoryId
import app.munin.vault.TopicCount
import app.munin.vault.TopicTally
import kotlinx.coroutines.withContext
import javax.inject.Inject

internal class TopicTallyImpl
    @Inject
    constructor(
        private val memoryDao: MemoryDao,
        private val dispatchers: DispatcherProvider,
    ) : TopicTally {
        override suspend fun topicsOf(
            memoryIds: Collection<MemoryId>,
            limit: Int,
        ): List<TopicCount> {
            if (memoryIds.isEmpty() || limit <= 0) return emptyList()
            return withContext(dispatchers.io) {
                // SQLite caps bound parameters, so a large window is counted in chunks and merged.
                memoryIds
                    .map { it.value }
                    .distinct()
                    .chunked(MAX_IDS_PER_QUERY)
                    .flatMap { ids -> memoryDao.topicCountsFor(ids, MAX_IDS_PER_QUERY) }
                    .groupBy({ it.topic }, { it.memories })
                    .map { (topic, counts) -> TopicCount(topic, counts.sum()) }
                    .sortedWith(compareByDescending<TopicCount> { it.memories }.thenBy { it.topic })
                    .take(limit)
            }
        }

        private companion object {
            const val MAX_IDS_PER_QUERY = 500
        }
    }
