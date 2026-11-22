package app.munin.core.ui.component

import app.munin.core.model.Asserted
import app.munin.core.model.Card
import app.munin.core.model.CardField
import app.munin.core.model.CardKind
import app.munin.core.model.Confidence
import app.munin.core.model.MemoryId
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SignalState
import app.munin.core.routing.AiEngine
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.ReasonCode
import app.munin.core.ui.R
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

class AiOutputSourceTest {
    private fun provenance(
        tier: RunnerTier,
        modelId: String?,
        reasons: List<String> = emptyList(),
    ) = Provenance(
        modality = Modality.CAPTION,
        modelId = modelId,
        runnerTier = tier,
        evidenceSpan = null,
        extractorVersion = "v1",
        capturedAt = Instant.EPOCH,
        routingReasons = reasons,
    )

    private fun value(
        provenance: Provenance,
        confidence: Float = 0.9f,
    ) = Asserted(
        value = "value",
        confidence = Confidence(confidence),
        signalState = SignalState.OK,
        provenance = provenance,
    )

    private fun card(vararg values: Asserted<String>) =
        Card(
            memoryId = MemoryId("memory-1"),
            kind = CardKind.RECIPE,
            title = null,
            fields = listOf(CardField("ingredient", values.toList())),
        )

    @Test
    fun `the rules are labelled as rules`() {
        val source = provenance(RunnerTier.ON_DEVICE_LOW, null).outputSource()

        assertThat(source.engine).isEqualTo(AiEngine.RULES)
        assertThat(source.labelRes()).isEqualTo(R.string.ai_source_rules)
    }

    @Test
    fun `nano is labelled as nano`() {
        val source = provenance(RunnerTier.ON_DEVICE_HIGH, "gemini-nano:v3").outputSource()

        assertThat(source.labelRes()).isEqualTo(R.string.ai_source_nano)
    }

    @Test
    fun `only a gemma 4 model is called gemma 4`() {
        val current = provenance(RunnerTier.ON_DEVICE_HIGH, "gemma-4-e2b-litertlm").outputSource()
        val older = provenance(RunnerTier.ON_DEVICE_HIGH, "gemma-e2b@litert-lm").outputSource()

        assertThat(current.labelRes()).isEqualTo(R.string.ai_source_gemma_4)
        assertThat(older.labelRes()).isEqualTo(R.string.ai_source_gemma)
    }

    @Test
    fun `a stored field from the cloud was made from the creator's words`() {
        val source = provenance(RunnerTier.CLOUD_OPTIN, "gemini-test").outputSource()

        assertThat(source.sentOrigin).isEqualTo(DataOrigin.CREATOR_TEXT)
        assertThat(source.labelRes()).isEqualTo(R.string.ai_source_cloud_creator)
    }

    @Test
    fun `the cloud label says what the cloud received`() {
        assertThat(AiOutputSource(AiEngine.CLOUD, sentOrigin = DataOrigin.USER_AGGREGATE).labelRes())
            .isEqualTo(R.string.ai_source_cloud_totals)
        assertThat(AiOutputSource(AiEngine.CLOUD, sentOrigin = DataOrigin.USER_PRIVATE).labelRes())
            .isEqualTo(R.string.ai_source_cloud_question)
    }

    @Test
    fun `a reason from a newer version is ignored`() {
        val source =
            provenance(RunnerTier.ON_DEVICE_HIGH, "gemma-4", listOf("ON_DEVICE_PREFERRED", "NOT_A_REASON"))
                .outputSource()

        assertThat(source.reasons).containsExactly(ReasonCode.ON_DEVICE_PREFERRED)
    }

    @Test
    fun `a card shows one source per label with the reasons joined`() {
        val sources =
            card(
                value(provenance(RunnerTier.ON_DEVICE_LOW, null)),
                value(provenance(RunnerTier.ON_DEVICE_HIGH, "gemma-4-e2b", listOf("ON_DEVICE_PREFERRED"))),
                value(provenance(RunnerTier.ON_DEVICE_HIGH, "gemma-4-e2b", listOf("SCREENED_ON_DEVICE"))),
                value(provenance(RunnerTier.ON_DEVICE_HIGH, "gemma-4-e2b", listOf("ON_DEVICE_PREFERRED"))),
            ).outputSources()

        assertThat(sources.map { it.engine }).containsExactly(AiEngine.GEMMA, AiEngine.RULES).inOrder()
        assertThat(sources.first().reasons)
            .containsExactly(ReasonCode.ON_DEVICE_PREFERRED, ReasonCode.SCREENED_ON_DEVICE)
            .inOrder()
    }

    @Test
    fun `a value the card hides adds no chip`() {
        val sources =
            card(
                value(provenance(RunnerTier.ON_DEVICE_LOW, null)),
                value(provenance(RunnerTier.CLOUD_OPTIN, "gemini-test"), confidence = 0f),
            ).outputSources()

        assertThat(sources.map { it.engine }).containsExactly(AiEngine.RULES)
    }

    @Test
    fun `every reason has its own sentence`() {
        val sentences = ReasonCode.entries.map { it.sentenceRes() }

        assertThat(sentences.toSet()).hasSize(ReasonCode.entries.size)
    }
}
