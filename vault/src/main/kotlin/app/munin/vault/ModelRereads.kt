package app.munin.vault

import app.munin.core.model.MemoryId
import app.munin.core.model.WatchSpanId

/** A memory whose summary only Munin's rules have written, with the span to read it again from. */
data class RulesOnlyMemory(
    val memoryId: MemoryId,
    val spanId: WatchSpanId,
)

/** Finds the memories no model has read yet, so Tier 2 can read them once a model may. */
interface ModelRereads {
    /** Each rules-only memory once, with its most recent span. */
    suspend fun rulesOnly(): List<RulesOnlyMemory>
}
