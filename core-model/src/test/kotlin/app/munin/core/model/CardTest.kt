package app.munin.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

class CardTest {
    private fun assertedStr(v: String) =
        Asserted(
            value = v,
            confidence = Confidence(0.9f),
            signalState = SignalState.OK,
            provenance =
                Provenance(
                    modality = Modality.CAPTION,
                    modelId = null,
                    runnerTier = RunnerTier.ON_DEVICE_HIGH,
                    evidenceSpan = null,
                    extractorVersion = "tier1@1",
                    capturedAt = Instant.EPOCH,
                ),
        )

    @Test
    fun `a card groups asserted fields under keys`() {
        val card =
            Card(
                memoryId = MemoryId.new(),
                kind = CardKind.RECIPE,
                title = "Cacio e Pepe",
                fields = listOf(CardField("ingredient", listOf(assertedStr("pasta"), assertedStr("pecorino")))),
            )
        assertThat(card.kind).isEqualTo(CardKind.RECIPE)
        assertThat(card.fields.single().values).hasSize(2)
        assertThat(card.title).isEqualTo("Cacio e Pepe")
    }

    @Test
    fun `a card title may be absent (honest, not fabricated)`() {
        val card = Card(MemoryId.new(), CardKind.GENERIC, title = null, fields = emptyList())
        assertThat(card.title).isNull()
    }
}
