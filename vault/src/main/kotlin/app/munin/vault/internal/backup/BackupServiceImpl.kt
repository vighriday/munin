package app.munin.vault.internal.backup

import app.munin.core.common.MuninLogger
import app.munin.core.crypto.backup.BackupArchive
import app.munin.core.crypto.backup.BackupArchiveException
import app.munin.core.database.dao.MemoryDao
import app.munin.core.database.entity.MemoryFtsEntity
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.vault.BackupException
import app.munin.vault.BackupResult
import app.munin.vault.BackupService
import app.munin.vault.RestoreResult
import app.munin.vault.internal.ftsRowId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ties the three backup pieces together: read memories out of the database in pages,
 * serialize them with [MemoryBackupCodec], and seal the result with
 * [app.munin.core.crypto.backup.BackupArchive].
 *
 * Restore is a **merge**: a memory whose id already exists is skipped, never overwritten. Restoring
 * onto a device that has kept capturing since the backup was taken must not destroy the newer
 * memories, and re-running a restore must not duplicate or clobber anything.
 *
 * The restored FTS row is rebuilt from the restored text, so lexical Recall works over restored
 * memories immediately rather than silently returning nothing for them.
 */
@Singleton
internal class BackupServiceImpl
    @Inject
    constructor(
        private val memoryDao: MemoryDao,
        private val logger: MuninLogger,
    ) : BackupService {
        override suspend fun memoryCount(): Int = withContext(Dispatchers.IO) { memoryDao.countAll() }

        override suspend fun export(
            destination: OutputStream,
            passphrase: CharArray,
        ): BackupResult =
            withContext(Dispatchers.IO) {
                try {
                    val all = mutableListOf<MemoryObjectEntity>()
                    var offset = 0
                    while (true) {
                        val page = memoryDao.pageForBackup(limit = PAGE_SIZE, offset = offset)
                        if (page.isEmpty()) break
                        all += page
                        offset += page.size
                        // A short page means the table is exhausted — stop without a second query.
                        if (page.size < PAGE_SIZE) break
                    }
                    val body = MemoryBackupCodec.encode(all)
                    // Sealed in one shot: GCM authenticates the whole payload, so a streaming writer
                    // would have to emit unverified plaintext-shaped bytes before the tag is known.
                    destination.write(BackupArchive.seal(body.toByteArray(Charsets.UTF_8), passphrase))
                    destination.flush()
                    logger.i(TAG, "exported ${all.size} memories")
                    BackupResult(memoryCount = all.size)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Throwable: encoding a very large corpus can OutOfMemoryError (an Error), which must
                    // surface as a clean failure the user can act on, not a crash mid-export.
                    throw BackupException("Backup failed: ${e.message}", e)
                }
            }

        override suspend fun restore(
            source: InputStream,
            passphrase: CharArray,
        ): RestoreResult =
            withContext(Dispatchers.IO) {
                val body =
                    try {
                        String(BackupArchive.open(source.readBytes(), passphrase), Charsets.UTF_8)
                    } catch (e: BackupArchiveException) {
                        // Already a user-facing message ("wrong passphrase, or this backup has been altered").
                        throw BackupException(e.message ?: "This backup could not be opened.", e)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        throw BackupException("This file could not be read: ${e.message}", e)
                    }

                val memories =
                    try {
                        MemoryBackupCodec.decode(body)
                    } catch (e: BackupFormatException) {
                        throw BackupException(e.message ?: "Unrecognised backup format.", e)
                    }

                var restored = 0
                var skipped = 0
                for (memory in memories) {
                    // Merge, never overwrite: a memory already here is newer or equal by definition.
                    if (memoryDao.getById(memory.id) != null) {
                        skipped++
                        continue
                    }
                    try {
                        memoryDao.upsertWithFts(memory, memory.toFtsEntity())
                        restored++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        // One bad record must not abort the whole restore — the rest of the corpus is
                        // still recoverable, and the count reported back stays truthful.
                        logger.w(TAG, "skipped a memory during restore: ${e.message}")
                        skipped++
                    }
                }
                logger.i(TAG, "restored $restored memories, skipped $skipped")
                RestoreResult(restored = restored, skipped = skipped)
            }

        /** Rebuild the lexical index row so restored memories are searchable immediately. */
        private fun MemoryObjectEntity.toFtsEntity() =
            MemoryFtsEntity(
                rowId = ftsRowId(id),
                memoryId = id,
                summary = summary,
                transcript = transcript,
                onScreenText = onScreenText,
                topic = topic,
            )

        private companion object {
            const val TAG = "BackupService"

            /** Page size for the export read. Bounds peak memory on a low-RAM device. */
            const val PAGE_SIZE = 500
        }
    }
