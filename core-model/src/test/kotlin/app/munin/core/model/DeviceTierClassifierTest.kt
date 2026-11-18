package app.munin.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DeviceTierClassifierTest {
    private fun cap(
        ramMb: Int,
        lowRam: Boolean = false,
        is64: Boolean = true,
    ) = DeviceCapability(totalRamMb = ramMb, isLowRamDevice = lowRam, is64Bit = is64)

    @Test
    fun `8GB or more 64-bit is HIGH`() {
        assertThat(DeviceTierClassifier.classify(cap(8_000))).isEqualTo(DeviceTier.HIGH)
        assertThat(DeviceTierClassifier.classify(cap(12_000))).isEqualTo(DeviceTier.HIGH)
    }

    @Test
    fun `4GB to under 8GB 64-bit is MID`() {
        assertThat(DeviceTierClassifier.classify(cap(4_000))).isEqualTo(DeviceTier.MID)
        assertThat(DeviceTierClassifier.classify(cap(6_000))).isEqualTo(DeviceTier.MID)
        assertThat(DeviceTierClassifier.classify(cap(7_999))).isEqualTo(DeviceTier.MID)
    }

    @Test
    fun `under 4GB is LOW`() {
        assertThat(DeviceTierClassifier.classify(cap(3_999))).isEqualTo(DeviceTier.LOW)
        assertThat(DeviceTierClassifier.classify(cap(2_000))).isEqualTo(DeviceTier.LOW)
    }

    @Test
    fun `the low-RAM flag forces LOW even with lots of RAM`() {
        // A device the OS itself flags as constrained must never be handed a generative rung.
        assertThat(DeviceTierClassifier.classify(cap(16_000, lowRam = true))).isEqualTo(DeviceTier.LOW)
    }

    @Test
    fun `a 32-bit ABI forces LOW regardless of RAM`() {
        assertThat(DeviceTierClassifier.classify(cap(8_000, is64 = false))).isEqualTo(DeviceTier.LOW)
    }

    @Test
    fun `boundaries are inclusive at the tier floors`() {
        // Exactly at a floor promotes; one MB below stays down. Fail-safe DOWNWARD everywhere else.
        assertThat(DeviceTierClassifier.classify(cap(DeviceTierClassifier.MID_MIN_RAM_MB))).isEqualTo(DeviceTier.MID)
        assertThat(
            DeviceTierClassifier.classify(cap(DeviceTierClassifier.MID_MIN_RAM_MB - 1)),
        ).isEqualTo(DeviceTier.LOW)
        assertThat(DeviceTierClassifier.classify(cap(DeviceTierClassifier.HIGH_MIN_RAM_MB))).isEqualTo(DeviceTier.HIGH)
        assertThat(
            DeviceTierClassifier.classify(cap(DeviceTierClassifier.HIGH_MIN_RAM_MB - 1)),
        ).isEqualTo(DeviceTier.MID)
    }
}
