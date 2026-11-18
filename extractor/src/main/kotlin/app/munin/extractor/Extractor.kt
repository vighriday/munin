package app.munin.extractor

import app.munin.core.common.AppResult
import app.munin.core.model.CaptureEvent
import app.munin.core.model.MemoryObject
import app.munin.extractor.model.ExtractionProgress
import app.munin.extractor.model.TypedExtraction
import kotlinx.coroutines.flow.Flow

/**
 * The Extractor's public façade — turns a captured item into a structured,
 * confidence-scored [MemoryObject].
 *
 * NB: the result is an [ExtractionResult] (Memory Object + typed payload) rather than
 * a bare `MemoryObject`, because [TypedExtraction] is defined in `:extractor` and the
 * framework-free `MemoryObject` (`:core-model`) cannot depend on it.
 */
interface Extractor {
    /** Run the deterministic (realtime) extraction now; returns a partial, typed object. */
    suspend fun extract(event: CaptureEvent): AppResult<ExtractionResult>

    /** Observe per-item pipeline progress for "why is this still processing?" UI. */
    fun observeProgress(itemId: String): Flow<ExtractionProgress>
}

data class ExtractionResult(
    val memory: MemoryObject,
    val typed: TypedExtraction,
)
