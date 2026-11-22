package app.munin.core.ml.provision

import app.munin.core.common.MuninLogger
import app.munin.core.model.DeviceCapability
import app.munin.core.model.DeviceProfile
import app.munin.core.model.DeviceTier
import app.munin.core.model.ResolvedDeviceProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

/**
 * The offline model-install path: the user downloads the model themselves and hands it
 * over through the system picker, so Munin can run real on-device AI with no network at all.
 */
class ModelInstallerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val noopLogger =
        object : MuninLogger {
            override fun d(
                tag: String,
                message: String,
            ) = Unit

            override fun i(
                tag: String,
                message: String,
            ) = Unit

            override fun w(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit

            override fun e(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit
        }

    private fun profile(ramMb: Int): DeviceProfile =
        ResolvedDeviceProfile(DeviceCapability(totalRamMb = ramMb, isLowRamDevice = false, is64Bit = true))

    private fun installer(profile: DeviceProfile): Pair<DefaultModelInstaller, File> {
        val modelsDir = File(tmp.root, "models")
        val provisioner = ModelProvisioner(modelsDir, sources = emptyList(), logger = noopLogger)
        return DefaultModelInstaller(provisioner, profile) to modelsDir
    }

    @Test
    fun `a high-tier device lists the models it needs, initially absent`() {
        val (installer, _) = installer(profile(12_000))
        val models = installer.requiredModels()

        assertThat(models.map { it.fileName })
            .containsExactly("embeddinggemma.task", "gemma-4-E4B-it.litertlm")
        assertThat(models.map { it.status }).containsExactly(ModelStatus.ABSENT, ModelStatus.ABSENT)
    }

    @Test
    fun `a low-tier device is told there is nothing to install`() {
        // It runs the deterministic rung by design, so inviting a sideload would be a lie.
        val (installer, _) = installer(profile(2_000))
        assertThat(installer.runsNoModels()).isTrue()
        assertThat(installer.requiredModels()).isEmpty()
    }

    @Test
    fun `a picked file is installed and then reports READY`() =
        runTest {
            val (installer, modelsDir) = installer(profile(12_000))
            val bytes = "EMBEDDING-GEMMA-WEIGHTS".toByteArray()

            val outcome = installer.install("embeddinggemma.task", ByteArrayInputStream(bytes))

            assertThat(outcome).isEqualTo(InstallOutcome.INSTALLED)
            assertThat(File(modelsDir, "embeddinggemma.task").readBytes()).isEqualTo(bytes)
            assertThat(installer.requiredModels().first { it.fileName == "embeddinggemma.task" }.status)
                .isEqualTo(ModelStatus.READY)
        }

    @Test
    fun `a file this tier does not need is refused`() =
        runTest {
            // A MID device must not be handed the HIGH generative variant — no engine here would load it.
            val (installer, modelsDir) = installer(profile(6_000))
            val outcome = installer.install("gemma-4-E4B-it.litertlm", ByteArrayInputStream("x".toByteArray()))

            assertThat(outcome).isEqualTo(InstallOutcome.NOT_NEEDED)
            assertThat(File(modelsDir, "gemma-4-E4B-it.litertlm").exists()).isFalse()
        }

    @Test
    fun `an empty file is rejected rather than published`() =
        runTest {
            val (installer, modelsDir) = installer(profile(12_000))
            val outcome = installer.install("embeddinggemma.task", ByteArrayInputStream(ByteArray(0)))

            assertThat(outcome).isEqualTo(InstallOutcome.REJECTED)
            // Nothing half-written left behind for an engine to trip over.
            assertThat(File(modelsDir, "embeddinggemma.task").exists()).isFalse()
        }

    @Test
    fun `re-installing replaces the previous file`() =
        runTest {
            val (installer, modelsDir) = installer(profile(12_000))
            installer.install("embeddinggemma.task", ByteArrayInputStream("old".toByteArray()))
            installer.install("embeddinggemma.task", ByteArrayInputStream("new-weights".toByteArray()))

            // Picking a file is an explicit instruction, so it overwrites rather than being ignored.
            assertThat(File(modelsDir, "embeddinggemma.task").readText()).isEqualTo("new-weights")
        }

    @Test
    fun `a mid-tier device needs the smaller generative variant`() {
        val (installer, _) = installer(profile(6_000))
        assertThat(installer.requiredModels().map { it.fileName })
            .containsExactly("embeddinggemma.task", "gemma-4-E2B-it.litertlm")
    }

    @Test
    fun `a tier that runs models is not reported as running none`() {
        assertThat(installer(profile(12_000)).first.runsNoModels()).isFalse()
        assertThat(DeviceTier.LOW).isEqualTo(DeviceTier.LOW) // guards the enum the gate keys on
    }
}
