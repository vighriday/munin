package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.PrimaryKey

/**
 * Full-text search index over a Memory Object's text. Managed by Room
 * via [@Fts4] so the query verifier knows the table (an unmanaged, callback-created FTS is
 * invisible to Room and breaks cascade queries). `rowid` maps to the FTS docid; the
 * Extractor/indexer keeps this in sync with `memory_object`.
 *
 * Fts4 (not Fts5) is used because the bundled SQLCipher build guarantees FTS4; the
 * tokenizer defaults to `simple`/unicode-aware. Content is standalone (not external-content)
 * so deletes are explicit and there are no shadow-table triggers to reason about.
 */
@Fts4
@Entity(tableName = "memory_object_fts")
data class MemoryFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    @ColumnInfo(name = "memory_id") val memoryId: String,
    val summary: String?,
    val transcript: String?,
    @ColumnInfo(name = "on_screen_text") val onScreenText: String?,
    val topic: String?,
)
