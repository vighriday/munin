package app.munin.core.ai.inference

import app.munin.core.routing.DataOrigin

/**
 * A prompt input an on-device model may read. Whose words a value is decides where it may go, and the
 * types carry that: a cloud-capable model accepts only [CloudText], so handing it [PrivateText] is a
 * compile error.
 */
sealed interface DeviceText {
    val text: String
    val origin: DataOrigin
}

/** A prompt input a cloud-capable model may read: [PublicText] or [MinimizedText]. */
sealed interface CloudText : DeviceText

/** What a creator published: a caption, on-screen text, a handle. It may use the cloud when the router allows. */
class PublicText(
    override val text: String,
) : CloudText {
    override val origin: DataOrigin = DataOrigin.CREATOR_TEXT
}

/** The user's own words, history or habits. It never reaches a cloud-capable model. */
class PrivateText private constructor(
    override val text: String,
    override val origin: DataOrigin,
) : DeviceText {
    companion object {
        /** A search, a typed question, or text from the user's history. */
        fun of(text: String): PrivateText = PrivateText(text, DataOrigin.USER_PRIVATE)

        /** Numbers and category labels about the user's own viewing. */
        fun aggregate(text: String): PrivateText = PrivateText(text, DataOrigin.USER_AGGREGATE)
    }
}

/**
 * The reduced form of a personal request that Boost may send when no on-device engine can serve it. Only
 * the minimizers below can make one, so nothing else can become cloud-safe by accident.
 */
class MinimizedText private constructor(
    override val text: String,
    override val origin: DataOrigin,
) : CloudText {
    companion object {
        /** The literal a chat prompt carries when there are no earlier turns. */
        internal const val NO_HISTORY = "(none)"

        private val CATEGORY_LABEL = Regex("[\\p{L}\\p{N} _-]{1,40}")

        /** Totals only: `name: count` lines, with no item text. Anything else in a label is rejected. */
        fun totals(totals: Map<String, Number>): MinimizedText {
            val lines =
                totals.map { (label, count) ->
                    require(CATEGORY_LABEL.matches(label)) { "Not a category label" }
                    val value = count.toDouble()
                    require(value.isFinite()) { "Not a number: $label" }
                    "$label: ${Math.round(value)}"
                }
            return MinimizedText(lines.joinToString("\n"), DataOrigin.USER_AGGREGATE)
        }

        /** Only the question the user typed, with nothing from their history. */
        fun question(question: PrivateText): MinimizedText = MinimizedText(question.text, DataOrigin.USER_PRIVATE)

        /** A public card's own fields, which may travel with the question typed about it. */
        fun cardFields(card: PublicText): MinimizedText = MinimizedText(card.text, DataOrigin.CREATOR_TEXT)

        /** The fixed value a chat prompt needs for an empty conversation. */
        fun noHistory(): MinimizedText = MinimizedText(NO_HISTORY, DataOrigin.CREATOR_TEXT)
    }
}
