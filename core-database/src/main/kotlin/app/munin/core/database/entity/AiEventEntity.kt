package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One row of the AI ledger: an AI call, or another request Munin made on the network. A row that reached
 * past the phone has [leftDevice] set and names its [destination]. A cloud AI call also keeps the exact
 * [payload] it sent, with its size and digest, so the user can read what left. All of it is inside the
 * encrypted vault.
 */
@Entity(
    tableName = "ai_event",
    indices = [
        Index(value = ["occurred_at"]),
        Index(value = ["left_device", "occurred_at"]),
        Index(value = ["memory_object_id"]),
    ],
)
data class AiEventEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "outcome") val outcome: String,
    @ColumnInfo(name = "task") val task: String?,
    @ColumnInfo(name = "route") val route: String?,
    @ColumnInfo(name = "engine") val engine: String?,
    @ColumnInfo(name = "model_id") val modelId: String?,
    @ColumnInfo(name = "inference_mode") val inferenceMode: String?,
    @ColumnInfo(name = "reason_codes") val reasonCodes: String,
    @ColumnInfo(name = "latency_ms") val latencyMs: Long?,
    @ColumnInfo(name = "estimated_tokens") val estimatedTokens: Int?,
    @ColumnInfo(name = "data_origin") val dataOrigin: String?,
    @ColumnInfo(name = "left_device") val leftDevice: Boolean,
    @ColumnInfo(name = "destination") val destination: String?,
    @ColumnInfo(name = "payload") val payload: String?,
    @ColumnInfo(name = "payload_bytes") val payloadBytes: Long,
    @ColumnInfo(name = "payload_sha256") val payloadSha256: String?,
    @ColumnInfo(name = "memory_object_id") val memoryObjectId: String?,
)

/** How many requests left the phone and how many bytes they carried, for one kind of data. */
data class AiFlightTotal(
    @ColumnInfo(name = "data_origin") val dataOrigin: String?,
    @ColumnInfo(name = "calls") val calls: Int,
    @ColumnInfo(name = "bytes") val bytes: Long,
)

/** One request that left the phone, without its text: enough to add up what was sent. */
data class AiFlightFact(
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "task") val task: String?,
    @ColumnInfo(name = "data_origin") val dataOrigin: String?,
    @ColumnInfo(name = "reason_codes") val reasonCodes: String,
    @ColumnInfo(name = "payload_bytes") val payloadBytes: Long,
)
