package app.munin.core.database.di

import android.content.Context
import androidx.room.ExperimentalRoomApi
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import app.munin.core.crypto.DeviceLockProbe
import app.munin.core.crypto.PassphraseProvider
import app.munin.core.crypto.VaultLockedException
import app.munin.core.database.DeferredOpenHelperFactory
import app.munin.core.database.MuninDatabase
import app.munin.core.database.dao.AiEventDao
import app.munin.core.database.dao.AuditDao
import app.munin.core.database.dao.CaptureEventDao
import app.munin.core.database.dao.CaptureSessionDao
import app.munin.core.database.dao.CardFieldDao
import app.munin.core.database.dao.EmbeddingDao
import app.munin.core.database.dao.FieldRedactionDao
import app.munin.core.database.dao.GraphEdgeDao
import app.munin.core.database.dao.GraphNodeDao
import app.munin.core.database.dao.IngestionJobDao
import app.munin.core.database.dao.MediaSignalDao
import app.munin.core.database.dao.MemoryDao
import app.munin.core.database.dao.RevisitDao
import app.munin.core.database.dao.UnlinkedSpanDao
import app.munin.core.database.dao.VectorEmbeddingDao
import app.munin.core.database.dao.WatchSpanDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    /** How long the decrypted connection may stay open after its last query. Stated in PRIVACY.md. */
    private const val VAULT_IDLE_CLOSE_MS = 15_000L

    @Volatile private var sqlCipherLoaded = false

    /**
     * Load the SQLCipher native lib exactly once. The modern `net.zetetic:sqlcipher-android`
     * artifact does NOT auto-load (unlike legacy `android-database-sqlcipher`), so without this the
     * first DB open throws UnsatisfiedLinkError on `nativeOpen`. Guarded so it runs a single time
     * regardless of how many times the provider is exercised. An UnsatisfiedLinkError here means the
     * `.so` is missing for this device's ABI (a packaging fault) — surfaced clearly, not silenced.
     */
    private fun ensureSqlCipherLoaded() {
        if (sqlCipherLoaded) return
        synchronized(this) {
            if (sqlCipherLoaded) return
            System.loadLibrary("sqlcipher")
            sqlCipherLoaded = true
        }
    }

    @Provides
    @Singleton
    fun provideDatabase(
        @ApplicationContext context: Context,
        passphraseProvider: PassphraseProvider,
        deviceLock: DeviceLockProbe,
    ): MuninDatabase {
        // The key is NOT unwrapped here. Hilt builds this database at every process start, including a
        // start by WorkManager while the phone is locked, when the Keystore refuses the key. The deferred
        // factory unwraps on the first real query instead, and a locked or lost key fails that query
        // (callers check VaultGate first) rather than the whole process.
        //
        // SupportOpenHelperFactory retains its own copy of the key so Room can reopen the connection
        // after an idle close; the provider's copy is wiped once that copy exists. That retained copy
        // never opens the database on a locked phone, because every reopen checks the lock first.
        val factory =
            DeferredOpenHelperFactory(
                passphrase = passphraseProvider::getOrCreatePassphrase,
                delegate = { key ->
                    ensureSqlCipherLoaded()
                    SupportOpenHelperFactory(key)
                },
                ensureOpenable = { if (deviceLock.isDeviceLocked()) throw VaultLockedException() },
            )
        // The FTS index is now a Room-managed @Fts4 entity (created automatically on fresh
        // install, migrated in MIGRATION_2_3), so no onCreate callback is needed here.
        return vaultDatabaseBuilder(context, MuninDatabase.NAME, factory).build()
    }

    /**
     * The vault's Room configuration, shared with the file-backed lock and reopen tests.
     *
     * The connection closes after [idleCloseMs] without a query, which drops SQLCipher's decrypted page
     * cache. Room's auto-close is used because it is the only close Room can come back from: since
     * Room 2.7 `RoomDatabase.close()` is final, and closing the open helper underneath Room leaves its
     * pool holding a dead connection. So a lock does not close the connection at once. It closes
     * [idleCloseMs] after the last query, and from then on it can't reopen until the phone is unlocked.
     * Room counts that time on the uptime clock, so if the phone sleeps first, the close waits for it
     * to wake.
     */
    @OptIn(ExperimentalRoomApi::class)
    internal fun vaultDatabaseBuilder(
        context: Context,
        name: String,
        factory: SupportSQLiteOpenHelper.Factory,
        idleCloseMs: Long = VAULT_IDLE_CLOSE_MS,
    ): RoomDatabase.Builder<MuninDatabase> =
        Room.databaseBuilder(context, MuninDatabase::class.java, name)
            .openHelperFactory(factory)
            .setAutoCloseTimeout(idleCloseMs, TimeUnit.MILLISECONDS)
            .addCallback(pragmaCallback)
            .addMigrations(
                MuninDatabase.MIGRATION_1_2,
                MuninDatabase.MIGRATION_2_3,
                MuninDatabase.MIGRATION_3_4,
                MuninDatabase.MIGRATION_4_5,
                MuninDatabase.MIGRATION_5_6,
                MuninDatabase.MIGRATION_6_7,
                MuninDatabase.MIGRATION_7_8,
                MuninDatabase.MIGRATION_8_9,
                MuninDatabase.MIGRATION_9_10,
                MuninDatabase.MIGRATION_10_11,
                MuninDatabase.MIGRATION_11_12,
            )

    /**
     * Applies the mandatory PRAGMAs on every open, BEFORE any query runs.
     * - `foreign_keys = ON` — Room does NOT enable this by default, so without it every
     *   `ON DELETE CASCADE` / `SET NULL` is silently a no-op and cascade deletes leave orphans.
     *   This is the switch that makes referential integrity real (see cascade-delete test).
     * - `journal_mode = WAL` + `synchronous = NORMAL` — unlimited concurrent readers (timeline /
     *   search never block the single writer) at a safe durability point for a local cache DB.
     * - `cipher_memory_security = ON` — SQLCipher zeroes sensitive buffers after use (defense in
     *   depth for a privacy-critical vault). Applied via execSQL; harmless if the build ignores it.
     *
     * `PRAGMA foreign_keys` cannot be changed inside a transaction, and Room's `onOpen` runs
     * outside one, so this is the correct place. Failures here are intentionally NOT swallowed —
     * a vault that can't enforce its own integrity constraints must surface loudly, not run degraded.
     */
    private val pragmaCallback =
        object : RoomDatabase.Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                // `foreign_keys` / `synchronous` / `cipher_memory_security` are setter pragmas → execSQL.
                db.execSQL("PRAGMA foreign_keys = ON;")
                db.execSQL("PRAGMA synchronous = NORMAL;")
                db.execSQL("PRAGMA cipher_memory_security = ON;")
                // `journal_mode = WAL` RETURNS the resulting mode as a row, so it must be run as a
                // query (execSQL throws on a statement that yields rows on some SQLite builds).
                db.query("PRAGMA journal_mode = WAL;").use { it.moveToFirst() }
            }
        }

    @Provides
    fun provideMemoryDao(db: MuninDatabase): MemoryDao = db.memoryDao()

    @Provides
    fun provideCaptureEventDao(db: MuninDatabase): CaptureEventDao = db.captureEventDao()

    @Provides
    fun provideGraphEdgeDao(db: MuninDatabase): GraphEdgeDao = db.graphEdgeDao()

    @Provides
    fun provideGraphNodeDao(db: MuninDatabase): GraphNodeDao = db.graphNodeDao()

    @Provides
    fun provideAuditDao(db: MuninDatabase): AuditDao = db.auditDao()

    @Provides
    fun provideWatchSpanDao(db: MuninDatabase): WatchSpanDao = db.watchSpanDao()

    @Provides
    fun provideIngestionJobDao(db: MuninDatabase): IngestionJobDao = db.ingestionJobDao()

    @Provides
    fun provideEmbeddingDao(db: MuninDatabase): EmbeddingDao = db.embeddingDao()

    @Provides
    fun provideCaptureSessionDao(db: MuninDatabase): CaptureSessionDao = db.captureSessionDao()

    @Provides
    fun provideVectorEmbeddingDao(db: MuninDatabase): VectorEmbeddingDao = db.vectorEmbeddingDao()

    @Provides
    fun provideMediaSignalDao(db: MuninDatabase): MediaSignalDao = db.mediaSignalDao()

    @Provides
    fun provideCardFieldDao(db: MuninDatabase): CardFieldDao = db.cardFieldDao()

    @Provides
    fun provideRevisitDao(db: MuninDatabase): RevisitDao = db.revisitDao()

    @Provides
    fun provideFieldRedactionDao(db: MuninDatabase): FieldRedactionDao = db.fieldRedactionDao()

    @Provides
    fun provideAiEventDao(db: MuninDatabase): AiEventDao = db.aiEventDao()

    @Provides
    fun provideUnlinkedSpanDao(db: MuninDatabase): UnlinkedSpanDao = db.unlinkedSpanDao()
}
