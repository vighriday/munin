package app.munin.vault.internal

import app.munin.core.common.DispatcherProvider
import app.munin.core.database.dao.CardFieldDao
import app.munin.core.database.dao.WatchSpanDao
import app.munin.core.database.entity.CardFieldEntity
import app.munin.core.model.MemoryId
import app.munin.core.model.Modality
import app.munin.core.model.SignalState
import app.munin.vault.CaptionTranslations
import app.munin.vault.TranslationRecord
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject

/**
 * Keeps a caption's translation as `card_field` rows of kind [CardFieldEntity.TRANSLATION_KIND]: the
 * English text with its provenance, the source language, and the original words it was made from. No
 * schema change, and the rows go wherever the memory's card goes, including deletion.
 */
internal class CaptionTranslationsImpl
    @Inject
    constructor(
        private val cardFields: CardFieldDao,
        private val watchSpans: WatchSpanDao,
        private val dispatchers: DispatcherProvider,
    ) : CaptionTranslations {
        override suspend fun caption(memoryId: MemoryId): String? =
            withContext(dispatchers.io) {
                watchSpans
                    .forMemory(memoryId.value)
                    .filter { !it.captionText.isNullOrBlank() }
                    .maxByOrNull { it.enterAt }
                    ?.captionText
                    ?.trim()
            }

        override suspend fun write(
            memoryId: MemoryId,
            translation: TranslationRecord,
        ) = withContext(dispatchers.io) {
            fun row(
                key: String,
                value: String,
            ) = CardFieldEntity(
                id = UUID.randomUUID().toString(),
                memoryObjectId = memoryId.value,
                cardKind = CardFieldEntity.TRANSLATION_KIND,
                fieldKey = key,
                valueText = value,
                valueNum = null,
                listIndex = 0,
                provConfidence = translation.confidence.toDouble(),
                provModality = Modality.CAPTION.name,
                provModelId = translation.modelId,
                provExtractorVersion = translation.extractorVersion,
                provSignalState = SignalState.OK.name,
                provCapturedAt = translation.capturedAtMs,
                provRunnerTier = translation.runnerTier.name,
                provReasonCodes = translation.routingReasons.joinToString(REASON_SEPARATOR).ifEmpty { null },
            )
            cardFields.replaceTranslation(
                memoryId.value,
                listOf(
                    row(TranslationKeys.ENGLISH, translation.english),
                    row(TranslationKeys.LANGUAGE, translation.sourceLanguage),
                    row(TranslationKeys.ORIGINAL, translation.original),
                ),
            )
        }
    }
