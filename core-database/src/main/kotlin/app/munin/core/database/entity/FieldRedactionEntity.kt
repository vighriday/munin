package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * The user's rejection of one extracted Card value.
 *
 * A SEPARATE record rather than an edit of the `card_field` row it hides. The extracted value and its
 * provenance are the honest record of what the model actually said, and this app's whole claim rests
 * on that record staying intact — overwriting or deleting it to hide a value would leave an audit
 * trail that quietly disagrees with itself. So the extraction stays; this says the user disagreed.
 *
 * Keyed by the VALUE, not by the row's `list_index`. Two reasons, one of them a bug avoided:
 *  - The card mapper drops rows whose value is absent, so a value's position in the rendered list is
 *    not its `list_index` in the table. Keying on position would hide a different value than the one
 *    the user pointed at.
 *  - The under-claim rule says a rejected insight "suppresses the pattern". If extraction runs again and produces
 *    the same wrong value, the user should not have to reject it a second time.
 *
 * Presence means "do not show this", absence means it renders, so un-rejecting is a row delete and
 * needs no state of its own. The composite key makes rejecting the same value twice idempotent.
 */
@Entity(
    tableName = "field_redaction",
    primaryKeys = ["memory_object_id", "field_key", "value_text"],
    indices = [Index(value = ["memory_object_id"])],
)
data class FieldRedactionEntity(
    @ColumnInfo(name = "memory_object_id") val memoryObjectId: String,
    @ColumnInfo(name = "field_key") val fieldKey: String,
    @ColumnInfo(name = "value_text") val valueText: String,
    @ColumnInfo(name = "redacted_at") val redactedAt: Long,
)
