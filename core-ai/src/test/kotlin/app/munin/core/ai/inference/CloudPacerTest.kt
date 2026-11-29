package app.munin.core.ai.inference

import app.munin.core.common.MuninClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

/** Cloud requests past the minute's allowance wait for a turn instead of failing on the quota. */
class CloudPacerTest {
    private fun clockOf(scheduler: TestCoroutineScheduler) =
        object : MuninClock {
            override fun now(): Instant = Instant.ofEpochMilli(scheduler.currentTime)
        }

    @Test
    fun `requests within the allowance go at once`() =
        runTest {
            val pacer = CloudPacer(clockOf(testScheduler), perMinute = 3)

            repeat(3) { pacer.awaitTurn() }

            assertThat(testScheduler.currentTime).isEqualTo(0)
        }

    @Test
    fun `the request past the allowance waits for the oldest to leave the window`() =
        runTest {
            val pacer = CloudPacer(clockOf(testScheduler), perMinute = 3)

            repeat(3) { pacer.awaitTurn() }
            pacer.awaitTurn()

            assertThat(testScheduler.currentTime).isEqualTo(CloudPacer.WINDOW_MS)
        }

    @Test
    fun `requests spread over more than a minute never wait`() =
        runTest {
            val pacer = CloudPacer(clockOf(testScheduler), perMinute = 2)

            pacer.awaitTurn()
            testScheduler.advanceTimeBy(CloudPacer.WINDOW_MS)
            pacer.awaitTurn()
            pacer.awaitTurn()

            assertThat(testScheduler.currentTime).isEqualTo(CloudPacer.WINDOW_MS)
        }
}
