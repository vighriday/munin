package app.munin.vault.internal

import app.munin.core.database.dao.MemoryDao
import app.munin.core.database.dao.WatchSpanDao
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpanId
import app.munin.vault.SourceAppContents
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** Room-backed [SourceAppContents]. Source apps are stored by enum name. */
internal class SourceAppContentsImpl
    @Inject
    constructor(
        private val memoryDao: MemoryDao,
        private val watchSpanDao: WatchSpanDao,
    ) : SourceAppContents {
        override fun observeMemoryCount(app: SourceApp): Flow<Int> = memoryDao.observeCountFromSource(app.name)

        override suspend fun watchSpanIds(app: SourceApp): Set<WatchSpanId> =
            watchSpanDao.idsFromSource(app.name).mapTo(mutableSetOf()) { WatchSpanId(it) }
    }
