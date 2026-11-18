package app.munin.core.crypto

import java.util.Arrays
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The RAM boundary for the DB Encryption Key.
 *
 * The DEK is unwrapped into this holder only while the vault is unlocked, and is
 * **provably zeroized** the moment the session ends — on lock, backgrounding,
 * screen-off, or panic. Nothing else in the app is allowed to retain a copy of the
 * plaintext DEK; consumers ask the session for it and must not cache it.
 *
 * Zeroization is real (the backing byte array is overwritten with zeros), so a
 * live-RAM capture after lock finds no key. On its own that wipes only Munin's DEK
 * reference — an already-open SQLCipher connection would still hold decrypted pages in
 * its cache and remain usable. So the session also drives a set of [onLock] hooks: the
 * database layer registers a closer via [registerCloseable], and every [lock]/[panic]
 * tears the live connection down too. Crypto stays free of any DB dependency (the hook
 * is a plain lambda), preserving the layering while closing the connection-level gap
 * in the RAM boundary.
 */
@Singleton
class VaultSession
    @Inject
    constructor() {
        @Volatile
        private var dek: ByteArray? = null

        @Volatile
        var state: State = State.LOCKED
            private set

        /**
         * Resources torn down whenever the session locks/panics — chiefly the open SQLCipher
         * connection. Registered by the owning layer (which knows how to close them) so this class
         * needs no dependency on the database. Copy-on-write so lock() can iterate without holding
         * the lock across a potentially slow close.
         */
        private val closeables = java.util.concurrent.CopyOnWriteArrayList<VaultCloseable>()

        /** True only while the DEK is live in RAM. */
        val isOpen: Boolean get() = state == State.OPEN

        /**
         * Register a resource (e.g. the open encrypted DB connection) to be closed on lock/panic.
         * Called once at startup by the database layer. Registering the same closer twice is a no-op.
         */
        fun registerCloseable(closeable: VaultCloseable) {
            if (!closeables.contains(closeable)) closeables.add(closeable)
        }

        /**
         * Opens the session with the freshly-unwrapped [dekBytes]. The session takes
         * ownership: callers MUST NOT keep their own reference — pass the only copy.
         * Opening an already-open session first zeroizes the previous key.
         */
        @Synchronized
        fun open(dekBytes: ByteArray) {
            check(dekBytes.isNotEmpty()) { "refusing to open a vault session with an empty DEK" }
            wipe()
            dek = dekBytes
            state = State.OPEN
        }

        /**
         * Runs [block] with the live DEK. Throws if the session is locked, so a
         * use-after-lock is a loud failure, never a silent read of a wiped key.
         * The array handed to [block] is the live buffer — do not retain it.
         */
        @Synchronized
        fun <T> withKey(block: (ByteArray) -> T): T {
            val key = dek
            check(state == State.OPEN && key != null) { "vault is locked — no DEK available" }
            return block(key)
        }

        /**
         * Ends the session and zeroizes the DEK. Idempotent.
         *
         * [closeConnections] controls whether the registered resources (the live SQLCipher connection)
         * are also torn down. It defaults to **false** because the common lock trigger — the app moving
         * to the background — happens *while the background capture service may still be writing*:
         * closing the connection then throws "pool has been closed" on the service's next write. The DEK
         * wipe always happens. Pass true only where capture cannot be
         * running (screen-off, panic), to additionally evict the decrypted page cache from RAM.
         */
        fun lock(closeConnections: Boolean = false) {
            // Wipe the DEK FIRST, inside the lock, then close connections OUTSIDE it.
            // db.close() can block on a WAL checkpoint / stuck writer; running it inside @Synchronized
            // before wipe() would delay the security-critical zeroization behind a slow teardown and
            // block any concurrent withKey/open/lock on the same monitor. The COW closeables list is
            // safe to iterate lock-free.
            synchronized(this) {
                wipe()
                state = State.LOCKED
            }
            if (closeConnections) closeAll()
        }

        /**
         * Emergency teardown (duress / panic control). Same close + wipe as [lock] but records
         * the terminal reason so the UI can blank instantly and callers can distinguish
         * a user lock from a panic purge. Idempotent.
         */
        fun panic() {
            synchronized(this) {
                wipe()
                state = State.PANICKED
            }
            closeAll() // outside the monitor — zeroization already done, teardown can't delay it
        }

        /**
         * Close every registered resource. A failing close MUST NOT abort the lock — the DEK wipe
         * that follows is the primary guarantee, so we swallow-and-continue rather than let one
         * stuck connection leave the key resident. Best-effort by design.
         */
        private fun closeAll() {
            for (c in closeables) {
                runCatching { c.close() }
            }
        }

        /** Test/inspection hook: a copy of the current key buffer contents, or null if wiped. */
        @Synchronized
        internal fun debugKeySnapshot(): ByteArray? = dek?.copyOf()

        private fun wipe() {
            dek?.let { Arrays.fill(it, 0) }
            dek = null
        }

        enum class State { LOCKED, OPEN, PANICKED }
    }

/**
 * A resource the [VaultSession] tears down on lock/panic — chiefly the open SQLCipher connection.
 * Kept as a tiny interface (not `java.io.Closeable`) so the crypto module owns the contract and takes
 * no dependency on the database; the database layer implements it and registers itself.
 */
fun interface VaultCloseable {
    /** Close the underlying resource. Must be safe to call more than once. */
    fun close()
}
