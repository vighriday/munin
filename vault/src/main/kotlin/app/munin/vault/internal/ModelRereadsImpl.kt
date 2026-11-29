package app.munin.vault.internal

import app.munin.core.database.dao.WatchSpanDao
import app.munin.core.model.MemoryId
import app.munin.core.model.WatchSpanId
import app.munin.vault.ModelRereads
import app.munin.vault.RulesOnlyMemory
import javax.inject.Inject

internal class ModelRereadsImpl
    @Inject
    constructor(
        private val spans: WatchSpanDao,
    ) : ModelRereads {
        // The query orders spans newest first, so the first span kept for each memory is its latest.
        override suspend fun rulesOnly(): List<RulesOnlyMemory> =
            spans
                .spansOfRulesOnlyMemories()
                .distinctBy { it.memoryId }
                .map { RulesOnlyMemory(MemoryId(it.memoryId), WatchSpanId(it.spanId)) }
    }
