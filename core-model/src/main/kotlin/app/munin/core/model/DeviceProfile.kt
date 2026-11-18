package app.munin.core.model

/**
 * A resolved snapshot of THIS device's model capability and the [DeviceTier] derived from it, computed
 * once at composition and injected wherever model selection happens (the ML DI providers). The `:app`
 * composition root reads the hardware signals ([DeviceCapability]) from Android system services and
 * binds this; keeping the port here lets the rest of the graph stay Android-service-free and lets tier
 * decisions be tested against fabricated capabilities (mirrors how `:app` owns the DeviceVitalsReader).
 */
interface DeviceProfile {
    val capability: DeviceCapability
    val tier: DeviceTier
}

/**
 * The default [DeviceProfile]: derives [tier] purely from [capability] via [DeviceTierClassifier], so
 * the whole capability→tier decision is one deterministic, JVM-testable step. The Android reader in
 * `:app` only has to populate [capability]; the classification never varies by platform.
 */
data class ResolvedDeviceProfile(
    override val capability: DeviceCapability,
) : DeviceProfile {
    override val tier: DeviceTier = DeviceTierClassifier.classify(capability)
}
