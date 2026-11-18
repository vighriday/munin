package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.FieldRedactionEntity

/** Reads and writes the user's per-field rejections. */
@Dao
interface FieldRedactionDao {
    /** REPLACE, so rejecting an already-rejected field is a no-op rather than a constraint failure. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun redact(entity: FieldRedactionEntity)

    @Query(
        "DELETE FROM field_redaction WHERE memory_object_id = :memoryId " +
            "AND field_key = :fieldKey AND value_text = :valueText",
    )
    suspend fun restore(
        memoryId: String,
        fieldKey: String,
        valueText: String,
    )

    @Query("SELECT * FROM field_redaction WHERE memory_object_id = :memoryId")
    suspend fun forMemory(memoryId: String): List<FieldRedactionEntity>

    /**
     * Every rejection, for read paths that span memories (recent Cards, the quiz pool).
     *
     * Unbounded on purpose: this table holds only what a user explicitly rejected by hand, so it is
     * small by construction, and a LIMIT here would silently let rejected values back onto a screen.
     */
    @Query("SELECT * FROM field_redaction")
    suspend fun all(): List<FieldRedactionEntity>

    @Query("SELECT COUNT(*) FROM field_redaction WHERE memory_object_id = :memoryId")
    suspend fun countForMemory(memoryId: String): Int

    /** Undo every rejection on this memory. The route back for a mistaken tap. */
    @Query("DELETE FROM field_redaction WHERE memory_object_id = :memoryId")
    suspend fun restoreAll(memoryId: String)
}
