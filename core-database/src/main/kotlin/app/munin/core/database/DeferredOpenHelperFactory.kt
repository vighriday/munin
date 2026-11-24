package app.munin.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.lang.reflect.Proxy

/**
 * Opens the encrypted database only when it is first used, not when it is built, and refuses to open
 * it while the vault can't be opened.
 *
 * Room builds its database object during dependency injection, at every process start — including a
 * start by WorkManager while the phone is locked. The SQLCipher helper factory needs the key at
 * construction, so building it there forced a Keystore unwrap at injection time, exactly when the key
 * can't be read. This factory defers the key: [passphrase] runs on the first [writableDatabase] or
 * [readableDatabase] access, and [delegate] builds the real SQLCipher factory from it then.
 *
 * Room's auto-closer asks this helper for a database only when it holds no open one, so every access
 * is a real open or reopen, and [ensureOpenable] runs before each. After the first successful open the
 * real helper is kept, so a reopen needs no second Keystore unwrap, and a locked phone still can't
 * reopen the database.
 *
 * A refused open does not throw from the getter. Room's auto-closer counts a reference before it
 * opens, and its `beginTransaction` does not release that reference if the open throws, which would
 * keep the connection open for good. A refused open instead returns a closed database that fails each
 * call with the original error, inside the code that releases the reference. Nothing is cached, so the
 * next access tries again.
 */
class DeferredOpenHelperFactory(
    private val passphrase: () -> ByteArray,
    private val delegate: (ByteArray) -> SupportSQLiteOpenHelper.Factory,
    private val ensureOpenable: () -> Unit = {},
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
            get() = open { it.writableDatabase }

        override val readableDatabase: SupportSQLiteDatabase
            get() = open { it.readableDatabase }

        override fun setWriteAheadLoggingEnabled(enabled: Boolean) {
            synchronized(lock) {
                writeAheadLogging = enabled
                real?.setWriteAheadLoggingEnabled(enabled)
            }
        }

        override fun close() {
            synchronized(lock) { real?.close() }
        }

        private fun open(select: (SupportSQLiteOpenHelper) -> SupportSQLiteDatabase): SupportSQLiteDatabase =
            try {
                ensureOpenable()
                select(helper())
            } catch (e: Exception) {
                RefusedDatabase(e)
            }

        private fun helper(): SupportSQLiteOpenHelper {
            real?.let { return it }
            synchronized(lock) {
                real?.let { return it }
                val key = passphrase()
                val created =
                    try {
                        // The real factory keeps its own copy (it reopens with it after an idle close);
                        // the provider's copy is wiped as soon as that copy exists.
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

/** A database that could not be opened. Reports itself closed and fails every call with [failure]. */
private class RefusedDatabase(
    failure: Exception,
) : SupportSQLiteDatabase by alwaysFailing(failure) {
    override val isOpen: Boolean get() = false

    override fun inTransaction(): Boolean = false

    override fun close() = Unit
}

private fun alwaysFailing(failure: Exception): SupportSQLiteDatabase =
    Proxy.newProxyInstance(
        SupportSQLiteDatabase::class.java.classLoader,
        arrayOf(SupportSQLiteDatabase::class.java),
    ) { _, _, _ -> throw failure } as SupportSQLiteDatabase
