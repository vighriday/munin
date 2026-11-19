package app.munin.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper

/**
 * Opens the encrypted database only when it is first used, not when it is built.
 *
 * Room builds its database object during dependency injection, at every process start — including a
 * start by WorkManager while the phone is locked. The SQLCipher helper factory needs the key at
 * construction, so building it there forced a Keystore unwrap at injection time, exactly when the key
 * can't be read. This factory defers the key: [passphrase] runs on the first [writableDatabase] or
 * [readableDatabase] access, and [delegate] builds the real SQLCipher factory from it then.
 *
 * A [passphrase] failure (the vault is locked or its key is lost) propagates to that first query and
 * leaves nothing cached, so the next access tries again. After the first successful open the real
 * helper is kept, so Room's reopen after a lock-driven close needs no second unwrap.
 */
class DeferredOpenHelperFactory(
    private val passphrase: () -> ByteArray,
    private val delegate: (ByteArray) -> SupportSQLiteOpenHelper.Factory,
) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
        DeferredOpenHelper(configuration)

    private inner class DeferredOpenHelper(
        private val configuration: SupportSQLiteOpenHelper.Configuration,
    ) : SupportSQLiteOpenHelper {
        private val lock = Any()

        @Volatile private var real: SupportSQLiteOpenHelper? = null

        private var writeAheadLogging: Boolean? = null

        override val databaseName: String?
            get() = configuration.name

        override val writableDatabase: SupportSQLiteDatabase
            get() = helper().writableDatabase

        override val readableDatabase: SupportSQLiteDatabase
            get() = helper().readableDatabase

        override fun setWriteAheadLoggingEnabled(enabled: Boolean) {
            synchronized(lock) {
                writeAheadLogging = enabled
                real?.setWriteAheadLoggingEnabled(enabled)
            }
        }

        override fun close() {
            synchronized(lock) { real?.close() }
        }

        private fun helper(): SupportSQLiteOpenHelper {
            real?.let { return it }
            synchronized(lock) {
                real?.let { return it }
                val key = passphrase()
                val created =
                    try {
                        // The real factory keeps its own copy (it reopens with it after a lock-driven
                        // close); the provider's copy is wiped as soon as that copy exists.
                        delegate(key.copyOf()).create(configuration)
                    } finally {
                        key.fill(0)
                    }
                writeAheadLogging?.let(created::setWriteAheadLoggingEnabled)
                real = created
                return created
            }
        }
    }
}
