package app.munin.recorder.service

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Guards the channel configurations used by [MuninAccessibilityService] against the on-device crash
 * where the service failed to construct with:
 *
 *   IllegalArgumentException: CONFLATED capacity cannot be used with non-default onBufferOverflow
 *
 * The service's field initializers run only when Android instantiates the service, so a bad channel
 * spec is invisible to every unit test that doesn't build the exact channels — it surfaced only on a
 * real device. These tests construct the SAME channel shapes so a regression fails here, on the JVM,
 * instead of crash-looping the a11y service on a phone.
 */
class CaptureChannelConfigTest {
    @Test
    fun `finalize signal channel constructs (CONFLATED alone, no explicit overflow)`() =
        runTest {
            // CONFLATED already implies capacity-1 + drop-oldest; pairing it with an explicit
            // onBufferOverflow throws. This is the exact spec the service uses for finalizeSignal.
            val ch = Channel<Unit>(capacity = Channel.CONFLATED)
            // And it behaves as intended: bursts coalesce to the latest single value.
            ch.trySend(Unit)
            ch.trySend(Unit)
            ch.close()
            var count = 0
            for (item in ch) count++
            assert(count == 1) { "CONFLATED must retain exactly one buffered value, got $count" }
        }

    @Test
    fun `snapshot channel constructs (explicit buffered capacity WITH drop-oldest is valid)`() {
        // The other service channel: an explicit positive capacity MAY carry an onBufferOverflow.
        // This pairing is legal (only CONFLATED + explicit-overflow is not), so it must not throw.
        val ch =
            Channel<Int>(
                capacity = 64,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )
        ch.close()
    }
}
