package app.munin.core.model

/**
 * The on-device model tier for a phone, decided once at first run from hardware capability
 * (a device-tiered model strategy). It selects which
 * model variant loads and whether the generative LLM runs at all.
 *
 * The honest floor: EVERY tier still gets a real Memory Object + lexical Recall — capture and
 * keyword search are non-negotiable on every device. Only the *intelligence depth* scales with the
 * hardware, so a 3GB phone degrades gracefully instead of failing.
 */
enum class DeviceTier {
    /**
     * Weak / old device (< ~4GB RAM, the low-RAM flag set, or a 32-bit ABI): the bundled tiny embedder
     * + deterministic extractive summaries. NO generative LLM — a 7B-class model thermally throttles to
     * uselessness on such a SoC (PalmBench: ~0.6 tok/s at 78°C), so we honestly don't run it.
     */
    LOW,

    /** Mid device (~4–8GB, 64-bit): EmbeddingGemma + a small quantized generative rung (E2B-class), deferred. */
    MID,

    /** Capable device (8GB+, 64-bit): EmbeddingGemma + the larger generative rung (E4B-class), deferred. */
    HIGH,
}

/**
 * The hardware signals the tier decision draws on. Pure data — the Android reader (in `:app`) populates
 * it from `ActivityManager`/`Build`; this type stays JVM-testable with no Android dependency.
 */
data class DeviceCapability(
    val totalRamMb: Int,
    /** `ActivityManager.isLowRamDevice()` — the OS's own "this is a constrained device" signal. */
    val isLowRamDevice: Boolean,
    /** True when the primary ABI is 64-bit (`arm64-v8a`/`x86_64`). 32-bit devices can't run the rungs. */
    val is64Bit: Boolean,
)

/**
 * Pure, deterministic tier decision. Fail-safe DOWNWARD: any constraint signal picks the
 * lower tier, so a device is never handed a model heavier than it can run. The low-RAM flag and a 32-bit
 * ABI force [DeviceTier.LOW] regardless of the reported RAM figure.
 */
object DeviceTierClassifier {
    /** ≥ this much RAM (MB) is required to run any generative rung at all (the MID floor). */
    const val MID_MIN_RAM_MB = 4_000

    /** ≥ this much RAM (MB) unlocks the larger generative rung (the HIGH floor). */
    const val HIGH_MIN_RAM_MB = 8_000

    fun classify(cap: DeviceCapability): DeviceTier =
        when {
            cap.isLowRamDevice || !cap.is64Bit || cap.totalRamMb < MID_MIN_RAM_MB -> DeviceTier.LOW
            cap.totalRamMb >= HIGH_MIN_RAM_MB -> DeviceTier.HIGH
            else -> DeviceTier.MID
        }
}
