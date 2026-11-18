package app.munin.core.crypto

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Proves the DEK RAM boundary: the key is live only while the
 * session is open, and is provably ZEROIZED — the backing bytes overwritten with 0 —
 * on lock and on panic. Pure JVM, no Android, no Keystore.
 */
class VaultSessionTest {
    @Test
    fun `open makes the key available`() {
        val session = VaultSession()
        session.open(byteArrayOf(1, 2, 3, 4))

        assertThat(session.isOpen).isTrue()
        val seen = session.withKey { it.copyOf() }
        assertThat(seen).isEqualTo(byteArrayOf(1, 2, 3, 4))
    }

    @Test
    fun `lock zeroizes the backing key bytes, not just drops the reference`() {
        val session = VaultSession()
        val dek = byteArrayOf(9, 9, 9, 9, 9, 9, 9, 9)
        session.open(dek)

        session.lock()

        // The ORIGINAL array we handed in must be wiped in place — a live-RAM capture
        // that still holds this reference finds only zeros.
        assertThat(dek).isEqualTo(ByteArray(8))
        assertThat(session.isOpen).isFalse()
        assertThat(session.state).isEqualTo(VaultSession.State.LOCKED)
    }

    @Test
    fun `panic zeroizes and records the terminal state`() {
        val session = VaultSession()
        val dek = byteArrayOf(7, 7, 7, 7)
        session.open(dek)

        session.panic()

        assertThat(dek).isEqualTo(ByteArray(4))
        assertThat(session.state).isEqualTo(VaultSession.State.PANICKED)
        assertThat(session.debugKeySnapshot()).isNull()
    }

    @Test
    fun `withKey after lock throws instead of reading a wiped key`() {
        val session = VaultSession()
        session.open(byteArrayOf(1, 2, 3))
        session.lock()

        val threw =
            try {
                session.withKey { it.size }
                false
            } catch (_: IllegalStateException) {
                true
            }
        assertThat(threw).isTrue()
    }

    @Test
    fun `re-open zeroizes the previous key first`() {
        val session = VaultSession()
        val first = byteArrayOf(1, 1, 1, 1)
        session.open(first)
        session.open(byteArrayOf(2, 2, 2, 2))

        assertThat(first).isEqualTo(ByteArray(4)) // old key wiped on re-open
        assertThat(session.withKey { it.copyOf() }).isEqualTo(byteArrayOf(2, 2, 2, 2))
    }

    @Test
    fun `open refuses an empty DEK`() {
        val session = VaultSession()
        val threw =
            try {
                session.open(ByteArray(0))
                false
            } catch (_: IllegalStateException) {
                true
            }
        assertThat(threw).isTrue()
    }

    @Test
    fun `lock with closeConnections=true closes registered resources as well as wiping`() {
        val session = VaultSession()
        var closes = 0
        session.registerCloseable { closes++ }
        session.open(byteArrayOf(4, 4, 4, 4))

        session.lock(closeConnections = true)

        assertThat(closes).isEqualTo(1) // the DB connection was torn down (screen-off/panic path)
    }

    @Test
    fun `default lock does NOT close the connection (background path — capture may still write)`() {
        val session = VaultSession()
        var closes = 0
        session.registerCloseable { closes++ }
        val dek = byteArrayOf(4, 4, 4, 4)
        session.open(dek)

        session.lock() // default: closeConnections = false

        assertThat(closes).isEqualTo(0) // connection stays open → background capture keeps working
        assertThat(dek).isEqualTo(ByteArray(4)) // but the DEK is STILL wiped (the security guarantee)
        assertThat(session.state).isEqualTo(VaultSession.State.LOCKED)
    }

    @Test
    fun `panic also closes registered resources`() {
        val session = VaultSession()
        var closed = false
        session.registerCloseable { closed = true }
        session.open(byteArrayOf(5, 5, 5, 5))

        session.panic()

        assertThat(closed).isTrue()
    }

    @Test
    fun `a throwing closer never aborts the lock — the DEK is still wiped`() {
        val session = VaultSession()
        val dek = byteArrayOf(6, 6, 6, 6)
        session.registerCloseable { error("connection stuck") }
        session.open(dek)

        session.lock(closeConnections = true) // must not throw even though the closer throws

        assertThat(dek).isEqualTo(ByteArray(4)) // wipe still happened despite the close failure
        assertThat(session.state).isEqualTo(VaultSession.State.LOCKED)
    }

    @Test
    fun `registering the same closer twice invokes it once`() {
        val session = VaultSession()
        var closes = 0
        val closer = VaultCloseable { closes++ }
        session.registerCloseable(closer)
        session.registerCloseable(closer)
        session.open(byteArrayOf(1, 2, 3, 4))

        session.lock(closeConnections = true)

        assertThat(closes).isEqualTo(1)
    }
}
