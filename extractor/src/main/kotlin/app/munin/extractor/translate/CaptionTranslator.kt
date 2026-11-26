package app.munin.extractor.translate

import app.munin.core.ai.inference.AiTasks
import app.munin.core.ai.inference.InferenceOutcome
import app.munin.core.ai.inference.InferenceRequest
import app.munin.core.ai.inference.InferenceRunner
import app.munin.core.ai.inference.PublicText
import app.munin.core.ai.inference.Translation
import app.munin.core.common.MuninLogger
import app.munin.core.model.MemoryId
import app.munin.core.model.Modality
import app.munin.core.routing.LanguageDetector
import app.munin.extractor.guard.CitationVerifier
import app.munin.extractor.guard.GroundingKind
import app.munin.extractor.tier2.provenance
import app.munin.vault.CaptionTranslations
import app.munin.vault.CardTranslator
import app.munin.vault.MemoryRepository
import app.munin.vault.TranslationRecord
import app.munin.vault.TranslationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.time.Instant
import javax.inject.Inject

/**
 * Translates a non-English caption into English through hybrid inference's `TRANSLATE` task, which the
 * router sends to the cloud first (it is the creator's public words) and to the on-device model when
 * offline. The translation must keep the caption's numbers and names; one that doesn't is not stored.
 * Card values stay in the creator's language; the translation is stored beside them, with the engine
 * that made it.
 */
class CaptionTranslator
    @Inject
    constructor(
        private val memories: MemoryRepository,
        private val translations: CaptionTranslations,
        private val inference: InferenceRunner,
        private val logger: MuninLogger,
    ) : CardTranslator {
        override suspend fun sourceLanguage(memoryId: MemoryId): String? =
            translations.caption(memoryId)?.let(::nonEnglishLanguage)

        override suspend fun translate(memoryId: MemoryId): TranslationResult {
            val memory = memories.getById(memoryId) ?: return TranslationResult.NOTHING_TO_TRANSLATE
            val caption = translations.caption(memoryId) ?: return TranslationResult.NOTHING_TO_TRANSLATE
            val detected = nonEnglishLanguage(caption) ?: return TranslationResult.NOTHING_TO_TRANSLATE
            val request =
                InferenceRequest(
                    definition = AiTasks.translate,
                    vars = mapOf("caption" to PublicText(caption)),
                    storedSensitivity = memory.sensitivity.level,
                    memoryId = memoryId.value,
                    // The deterministic answer is no translation: the card keeps showing the original.
                    fallback = { Translation(detected, "", null) },
                )
            val outcome =
                try {
                    inference.run(request)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.w(TAG, "translation failed: ${e::class.java.simpleName}")
                    return TranslationResult.UNAVAILABLE
                }
            val answer = outcome as? InferenceOutcome.Model ?: return TranslationResult.UNAVAILABLE
            val english = answer.value.englishText.trim()
            val confidence =
                CitationVerifier.confidence(english, caption, GroundingKind.TRANSLATION)
                    ?: return TranslationResult.UNAVAILABLE.also {
                        logger.w(TAG, "translation dropped: it lost the caption's numbers or names")
                    }
            return withContext(NonCancellable) {
                // The memory may have been deleted while the model worked; never write for a deleted one.
                if (memories.getById(memoryId) == null) return@withContext TranslationResult.NOTHING_TO_TRANSLATE
                val now = Instant.now()
                val provenance = answer.receipt.provenance(Modality.CAPTION, now)
                translations.write(
                    memoryId,
                    TranslationRecord(
                        english = english,
                        sourceLanguage = answer.value.sourceLanguage.trim().ifEmpty { detected },
                        original = caption,
                        confidence = confidence,
                        modelId = provenance.modelId,
                        runnerTier = provenance.runnerTier,
                        routingReasons = provenance.routingReasons,
                        extractorVersion = provenance.extractorVersion,
                        capturedAtMs = now.toEpochMilli(),
                    ),
                )
                TranslationResult.TRANSLATED
            }
        }

        private companion object {
            const val TAG = "CaptionTranslator"
            const val ENGLISH = "en"

            /** The caption's language when it has words and they aren't English. */
            fun nonEnglishLanguage(text: String): String? {
                if (text.none { it.isLetter() }) return null
                return LanguageDetector.detect(text).code.takeIf { it != ENGLISH }
            }
        }
    }
