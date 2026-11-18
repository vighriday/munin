plugins {
    alias(libs.plugins.munin.kotlin.library)
}

// :core-model is pure Kotlin/JVM — zero Android deps. This is
// what lets the domain invariants (confidence banding, sensitivity mapping,
// UUIDv7, the closed edge vocabulary) be unit-tested on the JVM without a device.
