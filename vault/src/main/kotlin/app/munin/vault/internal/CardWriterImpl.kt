package app.munin.vault.internal

import app.munin.core.database.dao.CardFieldDao
import app.munin.core.database.entity.CardFieldEntity
import app.munin.core.model.MemoryId
import app.munin.vault.CardFieldRecord
import app.munin.vault.CardWriter
import java.util.UUID
import javax.inject.Inject

/**
 * Persists flattened [CardFieldRecord]s into `card_field` (one row per field). The vault owns DB
 * access, so the extractor hands over neutral records and this maps them to entities. Re-writing a
 * memory's fields replaces the prior set in one transaction so a re-extraction doesn't accumulate stale
 * rows; a model's fields replace the rules' and are never replaced by them.
 */
internal class CardWriterImpl
    @Inject
    constructor(
        private val dao: CardFieldDao,
    ) : CardWriter {
        override suspend fun write(
            memoryId: MemoryId,
            fields: List<CardFieldRecord>,
        ) {
            // Idempotent re-extraction: replace, don't accumulate; never let the rules undo a model's card.
            dao.mergeForMemory(
                memoryId.value,
                fields.map { r ->
                    CardFieldEntity(
                        id = UUID.randomUUID().toString(),
                        memoryObjectId = memoryId.value,
                        cardKind = r.cardKind,
                        fieldKey = r.fieldKey,
                        valueText = r.valueText,
                        valueNum = r.valueNum,
                        listIndex = r.listIndex,
                        provConfidence = r.confidence.toDouble(),
                        provModality = r.modality,
                        provModelId = r.modelId,
                        provExtractorVersion = r.extractorVersion,
                        provSignalState = r.signalState,
                        provCapturedAt = r.capturedAtMs,
                        provRunnerTier = r.runnerTier.name,
                        provReasonCodes = r.routingReasons.joinToString(REASON_SEPARATOR).ifEmpty { null },
                    )
                },
            )
        }
    }
