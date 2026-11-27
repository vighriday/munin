package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.munin.core.database.entity.AiEventEntity
import app.munin.core.database.entity.AiFlightFact
import app.munin.core.database.entity.AiFlightTotal
import kotlinx.coroutines.flow.Flow

/** The AI ledger: one row per AI call or network request. */
@Dao
interface AiEventDao {
    /** Stores a row and returns its sequence number. */
    @Insert
    suspend fun insert(event: AiEventEntity): Long

    /**
     * Completes a row written before its request ran. With [stayedOnDevice] an on-device engine answered
     * and nothing was sent, so the row stops counting as a flight and its stored payload is erased.
     * Returns how many rows changed.
     */
    @Query(
        "UPDATE ai_event SET outcome = :outcome, engine = :engine, model_id = :modelId, " +
            "inference_mode = :inferenceMode, reason_codes = :reasonCodes, latency_ms = :latencyMs, " +
            "left_device = CASE WHEN :stayedOnDevice THEN 0 ELSE left_device END, " +
            "destination = CASE WHEN :stayedOnDevice THEN NULL ELSE destination END, " +
            "payload = CASE WHEN :stayedOnDevice THEN NULL ELSE payload END, " +
            "payload_bytes = CASE WHEN :stayedOnDevice THEN 0 ELSE payload_bytes END, " +
            "payload_sha256 = CASE WHEN :stayedOnDevice THEN NULL ELSE payload_sha256 END " +
            "WHERE seq = :seq",
    )
    suspend fun finish(
        seq: Long,
        outcome: String,
        engine: String?,
        modelId: String?,
        inferenceMode: String?,
        reasonCodes: String,
        latencyMs: Long,
        stayedOnDevice: Boolean,
    ): Int

    /** Everything that left the phone, newest first. */
    @Query("SELECT * FROM ai_event WHERE left_device = 1 ORDER BY seq DESC LIMIT :limit")
    fun observeFlights(limit: Int): Flow<List<AiEventEntity>>

    /** AI calls an on-device engine or the rules answered, which sent nothing, newest first. */
    @Query(
        "SELECT * FROM ai_event WHERE left_device = 0 AND kind = 'AI_CALL' ORDER BY seq DESC LIMIT :limit",
    )
    fun observeStayedOnDevice(limit: Int): Flow<List<AiEventEntity>>

    /** Every request that left the phone, without the text it carried: what the Flights totals add up. */
    @Query(
        "SELECT occurred_at, kind, task, data_origin, reason_codes, payload_bytes FROM ai_event " +
            "WHERE left_device = 1",
    )
    fun observeFlightFacts(): Flow<List<AiFlightFact>>

    /** Requests and bytes that left the phone since [sinceMs], per kind of data. */
    @Query(
        "SELECT data_origin, COUNT(*) AS calls, COALESCE(SUM(payload_bytes), 0) AS bytes FROM ai_event " +
            "WHERE left_device = 1 AND occurred_at >= :sinceMs GROUP BY data_origin",
    )
    fun observeFlightTotals(sinceMs: Long): Flow<List<AiFlightTotal>>

    /**
     * Removes old rows for work that stayed on the phone. A row that left the phone stays until the user
     * erases the vault, because it is the record of what was sent.
     */
    @Query("DELETE FROM ai_event WHERE left_device = 0 AND occurred_at < :cutoffMs")
    suspend fun purgeOnDeviceBefore(cutoffMs: Long): Int
}
