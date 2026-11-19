package app.munin.core.ml.provision

import java.io.File

/**
 * The expected identity of one on-device model file. [sha256] is the integrity
 * guarantee — a byte-for-byte match is required before the file is published where the loader can see
 * it. When [sha256] is null the artifact is NOT yet pinned: a present, non-empty file is accepted with a
 * warning (bootstrap only — canonical hashes get pinned once the real `.task`s exist, and MUST be before
 * any network source is enabled). [sizeBytes], when set, is a cheap fail-fast before hashing.
 */
data class ModelArtifact(
    val fileName: String,
    val sha256: String? = null,
    val sizeBytes: Long? = null,
)

/** The on-device state of a [ModelArtifact]'s file in the models dir. */
enum class ModelStatus {
    /** No file at the target path — the engine degrades to its deterministic fallback rung. */
    ABSENT,

    /** Present and integrity-verified (or unpinned-but-present) — ready to load. */
    READY,

    /** Present but fails the pinned hash/size — must NOT be loaded; provisioning purges + reinstalls. */
    CORRUPT,
}

/** The result of a [ModelProvisioner.provision] attempt. */
enum class ProvisionOutcome {
    /** The verified file was already in place — nothing to do. */
    ALREADY_READY,

    /** A source supplied a byte-valid copy and it is now published. */
    INSTALLED,

    /** No source could supply the file — it stays absent and the fallback rung answers. */
    NO_SOURCE,

    /** A source supplied bytes but every copy failed verification — nothing was published. */
    VERIFICATION_FAILED,
}

/**
 * A place a model file can be obtained from. The default sources are **zero-network** (an APK asset, or
 * a directory an `adb push` / MDM / OEM image drops the file into), so provisioning works with no
 * network at all, in Sealed mode too. A network source is a separate, explicitly consent-gated addition that plugs in
 * here without reshaping the provisioner.
 */
interface ModelSource {
    /** Short label for logs/telemetry (e.g. "asset", "staged"). */
    val name: String

    /** Whether this source can currently supply [fileName]. Must not throw; false on any error. */
    suspend fun canProvide(fileName: String): Boolean

    /** Copy the artifact bytes for [fileName] into [dest]; throws on any failure (caller verifies after). */
    suspend fun copyInto(
        fileName: String,
        dest: File,
    )
}
