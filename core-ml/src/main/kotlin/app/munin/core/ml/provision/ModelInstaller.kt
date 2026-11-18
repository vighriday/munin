package app.munin.core.ml.provision

import app.munin.core.model.DeviceProfile
import app.munin.core.model.DeviceTier
import java.io.InputStream

/** One model this device needs, and whether it is actually installed. */
data class InstallableModel(
    val artifact: ModelArtifact,
    val status: ModelStatus,
) {
    val fileName: String get() = artifact.fileName
}

/** What happened when the user handed over a file. */
enum class InstallOutcome {
    INSTALLED,

    /** The bytes did not match what this model is expected to be — nothing was installed. */
    REJECTED,

    /** The picked file could not be read at all. */
    UNREADABLE,

    /** This device's tier runs no such model, so there is nothing to install. */
    NOT_NEEDED,
}

/**
 * The user-facing model installation surface.
 *
 * Munin has no network permission, so it cannot download its own model. Rather than weakening that
 * guarantee, the user fetches the file themselves and hands it over through the system file picker —
 * this is the seam that makes that possible, and the reason the app can stay completely offline while
 * still running real on-device AI.
 *
 * Everything here is tier-aware: a LOW-tier device runs no model at all, so it is told there is
 * nothing to install rather than being invited to sideload a file that would never load.
 */
interface ModelInstaller {
    /** True when this device runs no on-device model and the whole surface should stay hidden. */
    fun runsNoModels(): Boolean

    /** The models this device's tier needs, with their current on-device status. */
    fun requiredModels(): List<InstallableModel>

    /** Install [fileName] from a user-picked [input]. Verified exactly like any other source. */
    suspend fun install(
        fileName: String,
        input: InputStream,
    ): InstallOutcome
}

/**
 * Default [ModelInstaller]: the device tier selects which artifacts are needed
 * ([ModelArtifacts.forTier]) and the provisioner performs the verified, atomic install.
 */
class DefaultModelInstaller(
    private val provisioner: ModelProvisioner,
    private val deviceProfile: DeviceProfile,
) : ModelInstaller {
    override fun runsNoModels(): Boolean = deviceProfile.tier == DeviceTier.LOW

    override fun requiredModels(): List<InstallableModel> =
        ModelArtifacts.forTier(deviceProfile.tier).map { artifact ->
            InstallableModel(artifact = artifact, status = provisioner.status(artifact))
        }

    override suspend fun install(
        fileName: String,
        input: InputStream,
    ): InstallOutcome {
        // Only a file this device's tier actually needs may be installed — otherwise a user could place
        // a model that no engine here will ever load, and reasonably conclude the app is broken.
        val artifact =
            ModelArtifacts.forTier(deviceProfile.tier).firstOrNull { it.fileName == fileName }
                ?: return InstallOutcome.NOT_NEEDED
        return try {
            when (provisioner.installFrom(artifact, input)) {
                ProvisionOutcome.INSTALLED, ProvisionOutcome.ALREADY_READY -> InstallOutcome.INSTALLED
                else -> InstallOutcome.REJECTED
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            InstallOutcome.UNREADABLE
        }
    }
}
