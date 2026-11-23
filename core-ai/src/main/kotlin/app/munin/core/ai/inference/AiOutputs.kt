package app.munin.core.ai.inference

import app.munin.core.model.CardKind
import app.munin.core.model.SensitivityCategory
import com.google.firebase.ai.annotations.Generable
import com.google.firebase.ai.annotations.Guide
import kotlinx.serialization.Serializable

// The typed output of each structured task. Field names, types and descriptions match the schemas in
// shared/prompts/tasks.json exactly, and a test holds them to it. KSP generates each class's schema for the
// cloud and Gemma, and the companion Gemini Nano's structured output loads by name.

/** When a question says the video was watched. */
@Serializable
enum class TimeWindow { ANY, TODAY, THIS_WEEK, LAST_WEEK, THIS_MONTH }

@Serializable
@Generable(description = "A knowledge card drawn from a short video's caption.")
data class CardDraft(
    @Guide(description = "What the video is.") val kind: CardKind,
    @Guide(description = "A short title, using the caption's words.") val title: String,
    @Guide(description = "Recipe ingredients with their quantities.") val ingredients: List<String>,
    @Guide(description = "Ordered steps of a recipe, workout or tutorial.") val steps: List<String>,
    @Guide(
        description = "Products with any price, exercises with counts, tools needed, or the reasons behind an opinion.",
    )
    val items: List<String>,
    @Guide(description = "Named places, each with any area or city the caption gives.") val places: List<String>,
    @Guide(description = "From 0 to 1.") val confidence: Double,
) {
    companion object
}

@Serializable
@Generable(description = "A short summary of a video's caption.")
data class ReelSummary(
    @Guide(description = "One or two sentences.") val summary: String,
    @Guide(description = "Up to four lowercase topic words.") val topics: List<String>,
) {
    companion object
}

@Serializable
@Generable(description = "A caption translated into English.")
data class Translation(
    @Guide(description = "BCP 47 code, such as hi or es.") val sourceLanguage: String,
    @Guide(description = "The caption in English.") val englishText: String,
    @Guide(description = "A note on an untranslatable term, or null.") val notes: String?,
) {
    companion object
}

@Serializable
@Generable(description = "How sensitive a piece of text is.")
data class SensitivityVerdict(
    @Guide(description = "The most protective category that applies.") val category: SensitivityCategory,
    @Guide(description = "From 0 to 1.") val confidence: Double,
) {
    companion object
}

@Serializable
@Generable(description = "A search plan for a question about watched videos.")
data class QueryPlan(
    @Guide(description = "Exact terms that matter.") val keywords: List<String>,
    @Guide(description = "Synonyms or translations.") val expansions: List<String>,
    @Guide(description = "Handles named in the question.") val creators: List<String>,
    @Guide(description = "Topics the question implies.") val topics: List<String>,
    @Guide(description = "Kinds of video the question implies.") val kinds: List<CardKind>,
    @Guide(description = "When the video was watched, if the question says.") val timeWindow: TimeWindow,
    @Guide(description = "BCP 47 code of the question.") val language: String,
) {
    companion object
}

@Serializable
@Generable(description = "One multiple-choice recall question.")
data class QuizItem(
    @Guide(description = "The question.") val question: String,
    @Guide(description = "Exactly four options.") val options: List<String>,
    @Guide(description = "Zero-based index of the correct option.") val answerIndex: Int,
) {
    companion object
}

@Serializable
@Generable(description = "One learned point and the memories that support it.")
data class TopicPoint(
    @Guide(description = "One learned point.") val text: String,
    @Guide(description = "Ids of the memories that support it.") val sourceIds: List<String>,
) {
    companion object
}

@Serializable
@Generable(description = "What a person has learned about one topic.")
data class TopicDigest(
    @Guide(description = "Up to five learned points.") val points: List<TopicPoint>,
) {
    companion object
}

@Serializable
@Generable(description = "What one video frame shows.")
data class FrameNote(
    @Guide(description = "Objects clearly visible.") val objects: List<String>,
    @Guide(description = "Text shown on screen, verbatim.") val visibleText: List<String>,
) {
    companion object
}
