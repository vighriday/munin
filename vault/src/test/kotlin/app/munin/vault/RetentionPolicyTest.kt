package app.munin.vault

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The retention sweep.
 *
 * This is the only code in Munin that deletes a user's memories while they are not present, so what
 * is pinned here is the boundaries: that it removes strictly what is older than the cutoff, that it
 * stays bounded per pass, and that repeated passes drain a backlog instead of re-reading it.
 *
 * Exercised through `MemoryDao.deleteCapturedBefore`, which is where the logic lives —
 * `RetentionEngine.purgeCapturedBefore` around it is a `runCatching` and a telemetry line, and
 * constructing it would need a real `MediaBlobStore` (Context, Keystore) for no added coverage.
 */
class RetentionPolicyTest {
    private fun dao(vararg captureTimes: Pair<String, Long>) =
        FakeMemoryDao().apply {
            captureTimes.forEach { (id, at) ->
                seed(RevisitFakes.memoryEntity(id, summary = null, creator = null).copy(capturedAt = at))
            }
        }

    private suspend fun FakeMemoryDao.remainingIds() = idsCapturedBefore(Long.MAX_VALUE, Int.MAX_VALUE)

    @Test
    fun `only memories strictly older than the cutoff are removed`() =
        runTest {
            val dao = dao("old" to 100L, "boundary" to 500L, "new" to 900L)

            val removed = dao.deleteCapturedBefore(cutoffMs = 500, limit = 100)

            // A memory captured exactly AT the cutoff is inside the window, not outside it. Off by
            // one in this direction is a memory the user still expected to have.
            assertThat(removed).isEqualTo(1)
            assertThat(dao.remainingIds()).containsExactly("boundary", "new")
        }

    @Test
    fun `nothing old enough means nothing is touched`() =
        runTest {
            val dao = dao("a" to 900L, "b" to 950L)

            val removed = dao.deleteCapturedBefore(cutoffMs = 500, limit = 100)

            assertThat(removed).isEqualTo(0)
            assertThat(dao.remainingIds()).hasSize(2)
        }

    @Test
    fun `a single pass is bounded by its limit`() =
        runTest {
            // A first sweep over a vault that predates the policy must not become one transaction
            // holding thousands of cascaded deletes open on a phone in the background.
            val dao = FakeMemoryDao()
            repeat(250) { dao.seed(RevisitFakes.memoryEntity("m$it", null, null).copy(capturedAt = it.toLong())) }

            val removed = dao.deleteCapturedBefore(cutoffMs = Long.MAX_VALUE, limit = 200)

            assertThat(removed).isEqualTo(200)
            assertThat(dao.remainingIds()).hasSize(50)
        }

    @Test
    fun `repeated passes drain the backlog rather than re-reading it`() =
        runTest {
            // The bound only works because each pass takes the OLDEST rows. Taking an arbitrary
            // window would let a backlog sit for ever while the sweep reported progress every day.
            val dao = FakeMemoryDao()
            repeat(410) { dao.seed(RevisitFakes.memoryEntity("m$it", null, null).copy(capturedAt = it.toLong())) }

            var drained = 0
            repeat(3) { drained += dao.deleteCapturedBefore(cutoffMs = Long.MAX_VALUE, limit = 200) }

            assertThat(drained).isEqualTo(410)
            assertThat(dao.remainingIds()).isEmpty()
        }

    @Test
    fun `the oldest memories go first`() =
        runTest {
            val dao = dao("newest" to 300L, "oldest" to 100L, "middle" to 200L)

            dao.deleteCapturedBefore(cutoffMs = Long.MAX_VALUE, limit = 1)

            assertThat(dao.remainingIds()).containsExactly("middle", "newest")
        }

    @Test
    fun `an empty vault is not an error`() =
        runTest {
            assertThat(FakeMemoryDao().deleteCapturedBefore(cutoffMs = 500, limit = 100)).isEqualTo(0)
        }
}
