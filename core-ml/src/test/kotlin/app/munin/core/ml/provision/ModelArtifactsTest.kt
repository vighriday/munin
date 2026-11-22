package app.munin.core.ml.provision

import app.munin.core.ml.ModelSpec
import app.munin.core.model.DeviceTier
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ModelArtifactsTest {
    @Test
    fun `LOW provisions nothing — it runs the deterministic rung`() {
        assertThat(ModelArtifacts.forTier(DeviceTier.LOW)).isEmpty()
    }

    @Test
    fun `MID provisions the embedder and the e2b generative variant`() {
        val names = ModelArtifacts.forTier(DeviceTier.MID).map { it.fileName }
        assertThat(names).containsExactly("embeddinggemma.task", "gemma-4-E2B-it.litertlm")
    }

    @Test
    fun `HIGH provisions the embedder and the e4b generative variant`() {
        val names = ModelArtifacts.forTier(DeviceTier.HIGH).map { it.fileName }
        assertThat(names).containsExactly("embeddinggemma.task", "gemma-4-E4B-it.litertlm")
    }

    @Test
    fun `artifacts are unpinned until a canonical hash is registered`() {
        // No pins exist yet, so nothing carries a hash — provisioning is zero-network + accept-with-warn.
        val artifact = ModelArtifacts.artifact(ModelSpec("x.task", "x@1"))
        assertThat(artifact.sha256).isNull()
        assertThat(artifact.sizeBytes).isNull()
    }
}
