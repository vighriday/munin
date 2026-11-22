package app.munin.core.ai.ondevice

import androidx.work.WorkInfo
import app.munin.core.ml.download.ModelDownloads
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GemmaStateTest {
    private val model = ModelDownloads.GEMMA_4_E2B

    private fun state(
        installed: Boolean = false,
        work: WorkInfo.State? = null,
        downloaded: Long = 0,
    ) = gemmaStateOf(model, installed, work, downloaded)

    @Test
    fun `a tier with no model is not for this phone`() {
        assertThat(gemmaStateOf(null, installed = false, work = null, downloadedBytes = 0))
            .isEqualTo(GemmaState.NotForThisPhone)
    }

    @Test
    fun `a file in place is ready, whatever the job says`() {
        WorkInfo.State.entries.forEach { assertThat(state(installed = true, work = it)).isEqualTo(GemmaState.Ready) }
    }

    @Test
    fun `no job means not installed`() {
        assertThat(state()).isEqualTo(GemmaState.NotInstalled(model.sizeBytes))
    }

    @Test
    fun `a running job reports its bytes`() {
        assertThat(state(work = WorkInfo.State.RUNNING, downloaded = 1_000))
            .isEqualTo(GemmaState.Downloading(1_000, model.sizeBytes, waitingForNetwork = false))
    }

    @Test
    fun `a queued job is waiting for the allowed network and keeps its progress`() {
        assertThat(state(work = WorkInfo.State.ENQUEUED, downloaded = 500))
            .isEqualTo(GemmaState.Downloading(500, model.sizeBytes, waitingForNetwork = true))
    }

    @Test
    fun `a failed job says so`() {
        assertThat(state(work = WorkInfo.State.FAILED))
            .isEqualTo(GemmaState.NotInstalled(model.sizeBytes, lastAttemptFailed = true))
    }

    @Test
    fun `a job the user cancelled is simply not installed`() {
        assertThat(state(work = WorkInfo.State.CANCELLED)).isEqualTo(GemmaState.NotInstalled(model.sizeBytes))
    }
}
