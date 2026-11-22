package app.munin.vault.internal

import app.munin.core.database.dao.CardFieldDao
import app.munin.core.database.entity.CardFieldEntity
import app.munin.core.model.MemoryId
import app.munin.core.model.RunnerTier
import app.munin.vault.CardFieldRecord
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A card field's engine and routing reasons survive the write and the read. */
class CardProvenanceTest {
    private val memoryId = MemoryId("memory-1")

    private class FakeDao : CardFieldDao {
        val rows = mutableListOf<CardFieldEntity>()

        override suspend fun insertAll(fields: List<CardFieldEntity>) {
            rows += fields
        }

        override suspend fun forMemory(memoryObjectId: String) = rows.toList()

        override suspend fun highConfidenceFields(
            minConfidence: Double,
            limit: Int,
        ) = rows.toList()

        override suspend fun deleteByMemory(memoryObjectId: String) {
            rows.clear()
        }
    }

    private fun record(
        tier: RunnerTier = RunnerTier.ON_DEVICE_LOW,
        modelId: String? = null,
        reasons: List<String> = emptyList(),
    ) = CardFieldRecord(
        cardKind = "RECIPE",
        fieldKey = "ingredient",
        valueText = "pasta",
        valueNum = null,
        listIndex = 0,
        confidence = 0.9f,
        modality = "CAPTION",
        modelId = modelId,
        extractorVersion = "v1",
        signalState = "OK",
        capturedAtMs = 1L,
        runnerTier = tier,
        routingReasons = reasons,
    )

    private suspend fun roundTrip(record: CardFieldRecord) =
        FakeDao().let { dao ->
            CardWriterImpl(dao).write(memoryId, listOf(record))
            dao.rows.toCard(memoryId)!!.fields.single().values.single().provenance
        }

    @Test
    fun `a field written by gemma reads back with its engine and reasons`() =
        runTest {
            val provenance =
                roundTrip(
                    record(
                        tier = RunnerTier.ON_DEVICE_HIGH,
                        modelId = "gemma-4-e2b-litertlm",
                        reasons = listOf("ON_DEVICE_PREFERRED", "SCREENED_ON_DEVICE"),
                    ),
                )

            assertThat(provenance.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_HIGH)
            assertThat(provenance.modelId).isEqualTo("gemma-4-e2b-litertlm")
            assertThat(provenance.routingReasons)
                .containsExactly("ON_DEVICE_PREFERRED", "SCREENED_ON_DEVICE")
                .inOrder()
        }

    @Test
    fun `a field from the cloud says so`() =
        runTest {
            val provenance = roundTrip(record(tier = RunnerTier.CLOUD_OPTIN, modelId = "gemini-test"))

            assertThat(provenance.runnerTier).isEqualTo(RunnerTier.CLOUD_OPTIN)
        }

    @Test
    fun `a field with no reasons stores none`() =
        runTest {
            val dao = FakeDao()

            CardWriterImpl(dao).write(memoryId, listOf(record()))

            assertThat(dao.rows.single().provReasonCodes).isNull()
            assertThat(dao.rows.toCard(memoryId)!!.fields.single().values.single().provenance.routingReasons).isEmpty()
        }

    @Test
    fun `a row from before the tier was stored reads as the rules`() {
        val old =
            CardFieldEntity(
                id = "f1",
                memoryObjectId = memoryId.value,
                cardKind = "RECIPE",
                fieldKey = "ingredient",
                valueText = "pasta",
                valueNum = null,
                listIndex = 0,
                provConfidence = 0.9,
                provModality = "CAPTION",
                provModelId = null,
                provExtractorVersion = "tier1@1",
                provSignalState = "OK",
                provCapturedAt = 1L,
            )

        val provenance = listOf(old).toCard(memoryId)!!.fields.single().values.single().provenance

        assertThat(provenance.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_LOW)
        assertThat(provenance.routingReasons).isEmpty()
    }
}
