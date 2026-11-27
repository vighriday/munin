package app.munin.core.model

/** The typed kind of a Card, mirroring the extractor's `TypedExtraction` variants. */
enum class CardKind { RECIPE, WORKOUT, PRODUCT, PLACE, TUTORIAL, OPINION, GENERIC }

/**
 * One field of a Card — a key (e.g. "ingredient") and its asserted values. A list field (ingredients,
 * steps) has many values in order; a scalar field (price) has one. Each value is an [Asserted] so the
 * UI renders it with its own confidence + provenance (the under-claim rule, per field).
 */
data class CardField(
    val key: String,
    val values: List<Asserted<String>>,
)

/**
 * The UI-facing read-model of a reel's structured knowledge, assembled from persisted `card_field`
 * rows. [title] is nullable — an honest absence, never a fabricated headline. The Card links back to
 * its source [memoryId] so every claim keeps a receipt. [translation] is the caption in English, when
 * the caption is in another language and has been translated. [sessionId] is the viewing session the
 * reel was watched in, when the memory records one, so the card can replay it.
 */
data class Card(
    val memoryId: MemoryId,
    val kind: CardKind,
    val title: String?,
    val fields: List<CardField>,
    val translation: CardTranslation? = null,
    val sessionId: SessionId? = null,
)

/**
 * A caption's English translation, shown beside the [original] words. [english] carries the provenance
 * of the engine that translated it; [sourceLanguage] is a BCP 47 code such as `hi`.
 */
data class CardTranslation(
    val english: Asserted<String>,
    val sourceLanguage: String,
    val original: String,
)
