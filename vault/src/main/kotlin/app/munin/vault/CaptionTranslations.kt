package app.munin.vault

import app.munin.core.model.MemoryId
import app.munin.core.model.RunnerTier

/** A caption's English translation, ready to store beside its card. */
data class TranslationRecord(
    val english: String,
    /** BCP 47 code of the caption, such as `hi`. */
    val sourceLanguage: String,
    val original: String,
    val confidence: Float,
    val modelId: String?,
    val runnerTier: RunnerTier,
    val routingReasons: List<String>,
    val extractorVersion: String,
    val capturedAtMs: Long,
)

/** The vault side of caption translation: the words to translate, and where a translation is kept. */
interface CaptionTranslations {
    /** The newest caption seen for this memory, or null when it has none. */
    suspend fun caption(memoryId: MemoryId): String?

    /** Stores [translation] as the memory's card translation, replacing any earlier one. */
    suspend fun write(
        memoryId: MemoryId,
        translation: TranslationRecord,
    )
}

/** What happened when a card's caption was to be translated. */
enum class TranslationResult {
    TRANSLATED,

    /** No engine could give a translation that keeps the caption's numbers and names, right now. */
    UNAVAILABLE,

    /** The memory is gone, has no caption, or its caption is already English. */
    NOTHING_TO_TRANSLATE,
}

/** Translates a card's caption into English on request: the card's Translate button. */
interface CardTranslator {
    /** The caption's language when it isn't English, as a BCP 47 code, or null. */
    suspend fun sourceLanguage(memoryId: MemoryId): String?

    suspend fun translate(memoryId: MemoryId): TranslationResult
}
