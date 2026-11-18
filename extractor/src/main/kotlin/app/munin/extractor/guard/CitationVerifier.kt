package app.munin.extractor.guard

/**
 * Decides whether an extracted value is **grounded** in the source evidence — the
 * substrate of the hallucination guard. A value is grounded if (after normalization)
 * it is a substring of the source text, or its content tokens overlap the source
 * strongly enough. This is deliberately conservative: when in doubt, not grounded.
 */
object CitationVerifier {
    private const val MIN_TOKEN_OVERLAP = 0.6
    private const val MIN_TOKEN_LENGTH = 2

    fun isGrounded(
        value: String,
        sourceText: String,
    ): Boolean {
        val normalizedValue = normalize(value)
        if (normalizedValue.isBlank()) return false
        val normalizedSource = normalize(sourceText)
        if (normalizedSource.contains(normalizedValue)) return true

        val valueTokens = normalizedValue.split(' ').filter { it.length > MIN_TOKEN_LENGTH }.toSet()
        if (valueTokens.isEmpty()) return false
        val sourceTokens = normalizedSource.split(' ').toSet()
        val overlap = valueTokens.count { it in sourceTokens }.toDouble() / valueTokens.size
        return overlap >= MIN_TOKEN_OVERLAP
    }

    private fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
