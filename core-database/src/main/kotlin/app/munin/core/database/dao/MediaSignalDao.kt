package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.MediaSignalEntity

/**
 * Derived content signals for a memory: OCR lines, object/scene tags, etc. Written
 * post-capture by the pixel tier; no raw frame is ever stored here — only the derived text/tags.
 */
@Dao
interface MediaSignalDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(signals: List<MediaSignalEntity>)

    @Query("SELECT * FROM media_signal WHERE memory_object_id = :memoryObjectId")
    suspend fun forMemory(memoryObjectId: String): List<MediaSignalEntity>

    @Query("DELETE FROM media_signal WHERE memory_object_id = :memoryObjectId")
    suspend fun deleteByMemory(memoryObjectId: String)
}
