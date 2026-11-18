package app.munin.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ResolvedDeviceProfileTest {
    @Test
    fun `tier is the classifier's verdict over the capability`() {
        val high = DeviceCapability(totalRamMb = 12_000, isLowRamDevice = false, is64Bit = true)
        val low = DeviceCapability(totalRamMb = 2_000, isLowRamDevice = false, is64Bit = true)

        assertThat(ResolvedDeviceProfile(high).tier)
            .isEqualTo(DeviceTierClassifier.classify(high))
        assertThat(ResolvedDeviceProfile(high).tier).isEqualTo(DeviceTier.HIGH)
        assertThat(ResolvedDeviceProfile(low).tier).isEqualTo(DeviceTier.LOW)
    }

    @Test
    fun `capability is passed through unchanged`() {
        val cap = DeviceCapability(totalRamMb = 6_000, isLowRamDevice = false, is64Bit = true)
        assertThat(ResolvedDeviceProfile(cap).capability).isEqualTo(cap)
    }

    @Test
    fun `the OS low-RAM flag drags an otherwise-capable device to LOW`() {
        // A high-RAM device the OS itself flags as constrained must resolve to LOW, not HIGH.
        val flagged = DeviceCapability(totalRamMb = 16_000, isLowRamDevice = true, is64Bit = true)
        assertThat(ResolvedDeviceProfile(flagged).tier).isEqualTo(DeviceTier.LOW)
    }
}
