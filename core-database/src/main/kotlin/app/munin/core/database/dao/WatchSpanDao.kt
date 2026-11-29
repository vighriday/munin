package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.WatchSpanEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchSpanDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: WatchSpanEntity)

    @Query("SELECT * FROM watch_span WHERE id = :id")
    suspend fun getById(id: String): WatchSpanEntity?

    @Query("SELECT * FROM watch_span WHERE session_id = :sessionId ORDER BY enter_at ASC")
    suspend fun forSession(sessionId: String): List<WatchSpanEntity>

    @Query("SELECT * FROM watch_span WHERE memory_id = :memoryId ORDER BY enter_at ASC")
    suspend fun forMemory(memoryId: String): List<WatchSpanEntity>

    @Query("SELECT * FROM watch_span ORDER BY enter_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<WatchSpanEntity>>

    /**
     * Spans whose enter time falls in [fromMs, toMs) — inclusive start, exclusive end (weekly
     * comparison). Uses the `enter_at` index. Bounded by [limit] so a huge window can't OOM.
     */
    @Query(
        "SELECT * FROM watch_span WHERE enter_at >= :fromMs AND enter_at < :toMs " +
            "ORDER BY enter_at DESC LIMIT :limit",
    )
    suspend fun spansBetween(
        fromMs: Long,
        toMs: Long,
        limit: Int,
    ): List<WatchSpanEntity>

    @Query("SELECT COUNT(*) FROM watch_span")
    suspend fun count(): Long

    /** Ids of every span whose source app is [sourceApp] (an enum name). */
    @Query("SELECT id FROM watch_span WHERE source_app = :sourceApp")
    suspend fun idsFromSource(sourceApp: String): List<String>

    /**
     * Behavioral ranking leg (Recall): the memory ids the user engaged with most, ranked by
     * summed attention score then recency. Only linked spans (those that produced a Memory Object)
     * participate. This is the "what mattered to you" signal, independent of query text.
     */
    @Query(
        "SELECT memory_id FROM watch_span WHERE memory_id IS NOT NULL " +
            "GROUP BY memory_id ORDER BY SUM(attention_score) DESC, MAX(enter_at) DESC LIMIT :limit",
    )
    suspend fun topByAttention(limit: Int): List<String>

    /** Link a span to the Memory Object extraction later minted from it. */
    @Query("UPDATE watch_span SET memory_id = :memoryId WHERE id = :spanId")
    suspend fun linkToMemory(
        spanId: String,
        memoryId: String,
    )

    /** Cascade helper — remove all spans belonging to a memory (used inside a transaction). */
    @Query("DELETE FROM watch_span WHERE memory_id = :memoryId")
    suspend fun deleteForMemory(memoryId: String)

    @Query("DELETE FROM watch_span WHERE id = :id")
    suspend fun deleteById(id: String)

    /**
     * Spans of the memories whose summary no model has written, newest first: none at all (no model id),
     * or one from Munin's rules, whose runner tier is ON_DEVICE_LOW. A memory with several spans appears
     * once per span.
     */
    @Query(
        "SELECT ws.id AS spanId, ws.memory_id AS memoryId FROM watch_span ws " +
            "JOIN memory_object mo ON mo.id = ws.memory_id " +
            "WHERE mo.summary_prov_model_id IS NULL OR mo.summary_prov_runner_tier = 'ON_DEVICE_LOW' " +
            "ORDER BY ws.enter_at DESC",
    )
    suspend fun spansOfRulesOnlyMemories(): List<SpanOfMemory>
}

/** A span and the memory it is linked to. */
data class SpanOfMemory(
    val spanId: String,
    val memoryId: String,
)
