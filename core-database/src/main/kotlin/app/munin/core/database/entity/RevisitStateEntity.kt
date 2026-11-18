package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * The user's override of a memory's presence in the auto-built Revisit queue (automation T2). Absent = the
 * memory is eligible if its behavioral signals qualify; DISMISSED = the user removed it (it never
 * re-surfaces); REVIEWED = the user handled it. Keyed by memory so it's a per-memory decision, and
 * every T2 automation is user-reversible + recorded — never silent.
 */
@Entity(tableName = "revisit_state")
data class RevisitStateEntity(
    @PrimaryKey @ColumnInfo(name = "memory_object_id") val memoryObjectId: String,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
