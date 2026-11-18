package app.munin.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The persisted audit line backing Munin's observability trail (a proper,
 * durable audit record). Lives in `:core-database`
 * (not `:observability`) so the encrypted [app.munin.core.database.MuninDatabase] owns
 * every table and no dependency cycle forms; the `:observability` module maps to/from it.
 *
 * Append-only: rows are inserted, never updated. `seq` is a monotonic autoincrement
 * giving a stable total order even when timestamps collide. `attributes` is stored as a
 * single serialized string so the row is self-contained and exports losslessly.
 */
@Entity(
    tableName = "audit_log",
    indices = [
        Index("occurredAt"),
        Index("component"),
        Index("severity"),
        Index("sessionId"),
    ],
)
data class AuditEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val occurredAt: Long,
    val kind: String,
    val component: String,
    val label: String,
    val state: String,
    val severity: String,
    val message: String?,
    val sessionId: String?,
    val correlationId: String?,
    val attributes: String,
)
