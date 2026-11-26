package app.munin.core.database

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import app.munin.core.crypto.VaultLockedException
import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import org.junit.Assert.assertThrows
import org.junit.Test

class DeferredOpenHelperFactoryTest {
    private val database = mockk<SupportSQLiteDatabase>(relaxed = true)
    private var passphraseCalls = 0
    private var delegateCreations = 0
    private var closes = 0
    private val receivedKeys = mutableListOf<ByteArray>()
    private var walSetTo: Boolean? = null

    private val configuration =
        SupportSQLiteOpenHelper.Configuration(
            context = mockk<Context>(relaxed = true),
            name = "munin.db",
            callback =
                object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit

                    override fun onUpgrade(
                        db: SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int,
                    ) = Unit
                },
        )

    private val realHelper =
        object : SupportSQLiteOpenHelper {
            override val databaseName: String = "munin.db"
            override val writableDatabase: SupportSQLiteDatabase = database
            override val readableDatabase: SupportSQLiteDatabase = database

            override fun setWriteAheadLoggingEnabled(enabled: Boolean) {
                walSetTo = enabled
            }

            override fun close() {
                closes++
            }
        }

    private fun factory(passphrase: () -> ByteArray = { ByteArray(32) { 7 } }) =
        DeferredOpenHelperFactory(
            passphrase = {
                passphraseCalls++
                passphrase()
            },
            delegate = { key ->
                receivedKeys += key
                object : SupportSQLiteOpenHelper.Factory {
                    override fun create(
                        configuration: SupportSQLiteOpenHelper.Configuration,
                    ): SupportSQLiteOpenHelper {
                        delegateCreations++
                        return realHelper
                    }
                }
            },
        )

    @Test
    fun `creating the helper does not request the passphrase`() {
        val helper = factory().create(configuration)

        assertThat(passphraseCalls).isEqualTo(0)
        assertThat(helper.databaseName).isEqualTo("munin.db")
    }

    @Test
    fun `the first open requests the passphrase once and opens through the delegate`() {
        val helper = factory().create(configuration)

        val first = helper.writableDatabase
        val second = helper.readableDatabase

        assertThat(first).isSameInstanceAs(database)
        assertThat(second).isSameInstanceAs(database)
        assertThat(passphraseCalls).isEqualTo(1)
        assertThat(delegateCreations).isEqualTo(1)
        assertThat(receivedKeys.single().all { it == 7.toByte() }).isTrue() // the delegate keeps a live copy
    }

    @Test
    fun `the provider's own copy of the key is wiped after the delegate takes its copy`() {
        val providerCopy = ByteArray(32) { 9 }
        val helper = factory { providerCopy }.create(configuration)

        helper.writableDatabase

        assertThat(providerCopy.all { it == 0.toByte() }).isTrue()
        assertThat(receivedKeys.single().all { it == 9.toByte() }).isTrue()
    }

    @Test
    fun `a locked vault fails the open and a later open retries`() {
        var locked = true
        val helper = factory { if (locked) throw VaultLockedException() else ByteArray(32) }.create(configuration)

        assertThrows(VaultLockedException::class.java) { helper.writableDatabase.query("SELECT 1") }
        assertThat(delegateCreations).isEqualTo(0)

        locked = false
        assertThat(helper.writableDatabase).isSameInstanceAs(database)
        assertThat(passphraseCalls).isEqualTo(2)
    }

    @Test
    fun `a refused open reports a closed database instead of throwing from the getter`() {
        val helper = factory { throw VaultLockedException() }.create(configuration)

        val refused = helper.writableDatabase

        assertThat(refused.isOpen).isFalse()
        assertThat(refused.inTransaction()).isFalse()
        refused.close()
        assertThrows(VaultLockedException::class.java) { refused.beginTransaction() }
    }

    @Test
    fun `a reopen is refused while the vault cannot open, without unwrapping the key again`() {
        var phoneLocked = false
        val helper =
            DeferredOpenHelperFactory(
                passphrase = {
                    passphraseCalls++
                    ByteArray(32) { 7 }
                },
                delegate = {
                    object : SupportSQLiteOpenHelper.Factory {
                        override fun create(
                            configuration: SupportSQLiteOpenHelper.Configuration,
                        ): SupportSQLiteOpenHelper = realHelper
                    }
                },
                ensureOpenable = { if (phoneLocked) throw VaultLockedException() },
            ).create(configuration)
        assertThat(helper.writableDatabase).isSameInstanceAs(database)

        phoneLocked = true
        assertThrows(VaultLockedException::class.java) { helper.writableDatabase.query("SELECT 1") }

        phoneLocked = false
        assertThat(helper.writableDatabase).isSameInstanceAs(database)
        assertThat(passphraseCalls).isEqualTo(1)
    }

    @Test
    fun `write-ahead logging set before the open is applied to the real helper`() {
        val helper = factory().create(configuration)

        helper.setWriteAheadLoggingEnabled(true)
        helper.writableDatabase

        assertThat(walSetTo).isTrue()
    }

    @Test
    fun `closing before the first open is a no-op, closing after reaches the real helper`() {
        val helper = factory().create(configuration)

        helper.close()
        assertThat(closes).isEqualTo(0)

        helper.writableDatabase
        helper.close()
        assertThat(closes).isEqualTo(1)
    }
}
