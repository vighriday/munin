package app.munin.extractor.internal

import app.munin.core.model.Asserted
import app.munin.core.model.Confidence
import app.munin.core.model.MemoryId
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SignalState
import app.munin.extractor.model.TypedExtraction
import app.munin.vault.CardFieldRecord
import app.munin.vault.CardWriter
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

class CardFieldWriterTest {
    private class FakeCardWriter : CardWriter {
        val written = mutableListOf<CardFieldRecord>()

        override suspend fun write(
            memoryId: MemoryId,
            fields: List<CardFieldRecord>,
        ) {
            written += fields
        }
    }

    private fun asserted(
        v: String,
        c: Float = 0.9f,
    ) = Asserted(
        value = v,
        confidence = Confidence(c),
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
    fun `a recipe flattens into one row per ingredient and step`() =
        runTest {
            val sink = FakeCardWriter()
            val writer = CardFieldWriter(sink)
            writer.write(
                MemoryId.new(),
                TypedExtraction.Recipe(
                    ingredients = listOf(asserted("2 eggs"), asserted("flour")),
                    steps = listOf(asserted("mix")),
                    servings = null,
                ),
            )
            assertThat(sink.written.count { it.fieldKey == "ingredient" }).isEqualTo(2)
            assertThat(sink.written.count { it.fieldKey == "step" }).isEqualTo(1)
            assertThat(sink.written.all { it.cardKind == "RECIPE" }).isTrue()
        }

    @Test
    fun `list fields keep their order via listIndex`() =
        runTest {
            val sink = FakeCardWriter()
            CardFieldWriter(sink).write(
                MemoryId.new(),
                TypedExtraction.Recipe(
                    ingredients = listOf(asserted("first"), asserted("second")),
                    steps = emptyList(),
                ),
            )
            val ingredients = sink.written.filter { it.fieldKey == "ingredient" }.sortedBy { it.listIndex }
            assertThat(ingredients.map { it.valueText }).containsExactly("first", "second").inOrder()
        }

    @Test
    fun `a suppressed-confidence field is not written (under-claim discipline)`() =
        runTest {
            val sink = FakeCardWriter()
            CardFieldWriter(sink).write(
                MemoryId.new(),
                // SUPPRESSED band (< 0.40)
                TypedExtraction.Product(name = asserted("Widget", 0.2f)),
            )
            assertThat(sink.written).isEmpty()
        }

    @Test
    fun `Untyped writes nothing`() =
        runTest {
            val sink = FakeCardWriter()
            CardFieldWriter(sink).write(MemoryId.new(), TypedExtraction.Untyped)
            assertThat(sink.written).isEmpty()
        }

    @Test
    fun `a field keeps the engine and the reasons that produced it`() {
        val base = asserted("pasta")
        val field =
            base.copy(
                provenance =
                    base.provenance.copy(
                        modelId = "gemma-4-e2b-litertlm",
                        runnerTier = RunnerTier.ON_DEVICE_HIGH,
                        routingReasons = listOf("ON_DEVICE_PREFERRED"),
                    ),
            )

        val row =
            CardFieldWriter(FakeCardWriter())
                .flatten(TypedExtraction.Product(name = field, price = null, url = null))
                .single()

        assertThat(row.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_HIGH)
        assertThat(row.modelId).isEqualTo("gemma-4-e2b-litertlm")
        assertThat(row.routingReasons).containsExactly("ON_DEVICE_PREFERRED")
    }
}
