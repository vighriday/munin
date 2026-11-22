package app.munin.extractor.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.ml.provision.ModelArtifacts
import app.munin.core.ml.provision.ModelProvisioner
import app.munin.core.ml.provision.ProvisionOutcome
import app.munin.core.model.DeviceProfile
import app.munin.observability.TelemetryBus
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Provisions this device's tier-selected on-device models — copies + integrity-verifies
 * each model file from a zero-network source (a bundled APK asset, or a file staged via `adb push` /
 * MDM / OEM image) into app-private storage so the real EmbeddingGemma / Gemma engines can load it.
 *
 * Honest by construction: LOW tier provisions nothing (it runs the deterministic rung); a missing model
 * is a DEGRADED God-View signal, not a crash or an infinite retry — the deterministic fallback keeps
 * answering, and the next launch (or a freshly staged file) re-runs provisioning. Scheduled by
 * [ModelProvisioningScheduler]; runs off the main thread under light constraints.
 *
 * This worker is deliberately network-free: there is no download source here. The download the user
 * asks for in Settings is a separate job, `GemmaDownloadWorker` in `:core-ai`.
 */
@HiltWorker
class ModelProvisioningWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val provisioner: ModelProvisioner,
        private val deviceProfile: DeviceProfile,
        private val logger: MuninLogger,
        private val telemetry: TelemetryBus,
        private val clock: MuninClock,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun doWork(): Result {
            val tier = deviceProfile.tier
            val artifacts = ModelArtifacts.forTier(tier)
            if (artifacts.isEmpty()) {
                logger.i(TAG, "tier $tier runs no on-device model — nothing to provision")
                emit(HealthState.HEALTHY, "tier $tier: deterministic rung (no model to provision)")
                return Result.success()
            }

            var installed = 0
            var ready = 0
            var absent = 0
            for (artifact in artifacts) {
                when (provisioner.provision(artifact)) {
                    ProvisionOutcome.INSTALLED -> installed++
                    ProvisionOutcome.ALREADY_READY -> ready++
                    ProvisionOutcome.NO_SOURCE -> absent++
                    ProvisionOutcome.VERIFICATION_FAILED -> absent++
                }
            }

            val available = installed + ready
            val state = if (available == artifacts.size) HealthState.HEALTHY else HealthState.DEGRADED
            val message =
                "tier $tier models: $available/${artifacts.size} ready " +
                    "($installed installed, $ready already, $absent absent)"
            emit(state, message)
            logger.i(TAG, message)
            // Absence is honest degrade, not a retryable failure: retrying now won't conjure a source,
            // and the deterministic rung already answers. Provisioning re-runs on the next launch.
            return Result.success()
        }

        private fun emit(
            state: HealthState,
            message: String,
        ) = telemetry.lifecycle(
            component = ComponentType.ML_ENGINE,
            label = "model-provisioning",
            state = state,
            now = clock.now(),
            message = message,
        )

        private companion object {
            const val TAG = "ModelProvisioningWorker"
        }
    }
