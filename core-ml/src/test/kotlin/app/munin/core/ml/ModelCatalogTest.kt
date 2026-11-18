package app.munin.core.ml

import app.munin.core.model.DeviceTier
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ModelCatalogTest {
    @Test
    fun `LOW runs no generative LLM`() {
        assertThat(ModelCatalog.generativeLlm(DeviceTier.LOW)).isNull()
    }

    @Test
    fun `MID and HIGH map to distinct generative variants`() {
        val mid = ModelCatalog.generativeLlm(DeviceTier.MID)!!
        val high = ModelCatalog.generativeLlm(DeviceTier.HIGH)!!

        assertThat(mid.fileName).isEqualTo("gemma-e2b.task")
        assertThat(high.fileName).isEqualTo("gemma-e4b.task")
        // Honesty: the provenance ids must differ, so a MID summary is never
        // stamped with the HIGH model's id.
        assertThat(mid.modelId).isNotEqualTo(high.modelId)
    }

    @Test
    fun `LOW runs no text embedder — deterministic fallback only`() {
        assertThat(ModelCatalog.textEmbedder(DeviceTier.LOW)).isNull()
    }

    @Test
    fun `MID and HIGH share the EmbeddingGemma embedder`() {
        val mid = ModelCatalog.textEmbedder(DeviceTier.MID)
        val high = ModelCatalog.textEmbedder(DeviceTier.HIGH)

        assertThat(mid).isEqualTo(high)
        assertThat(mid!!.fileName).isEqualTo("embeddinggemma.task")
    }
}
