package app.munin.core.database.entity

import androidx.room.ColumnInfo

/** A stored topic and how many memories in a set carry it. A query result, not a table. */
data class TopicCountRow(
    @ColumnInfo(name = "topic") val topic: String,
    @ColumnInfo(name = "memories") val memories: Int,
)
