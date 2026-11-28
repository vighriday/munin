package app.munin.recorder.internal

import app.munin.core.model.SourceApp
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeField

/**
 * Fail-closed sensitive-surface suppression. Even inside
 * an allowlisted app, if the snapshot shows a password field, an on-screen keyboard, or an explicit
 * secure/private marker, capture is suppressed for that window — no data is built or stored.
 *
 * Pure over the harvested nodes so it is unit-testable. `FLAG_SECURE` windows are additionally
 * handled at the service layer (their content is not even delivered to us); this catches the
 * in-content signals a11y still exposes.
 *
 * Public (not internal) so the pixel-capture tier (`:recorder-projection`) can run the SAME
 * fail-closed sensitive check over its concurrently-harvested nodes before any frame ML runs.
 */
object SensitiveSurfaceGuard {
    fun isSensitive(snapshot: CaptureSnapshot): Boolean = isSensitive(snapshot.fields, snapshot.sourceApp)

    /**
     * The pure fields-level check — shared by the a11y path and the pixel tier's pre-ML gate. A caller
     * that does not know the app passes no [sourceApp] and every text box refuses.
     */
    fun isSensitive(
        fields: List<NodeField>,
        sourceApp: SourceApp? = null,
    ): Boolean =
        fields.any { field ->
            isSensitiveInput(field, sourceApp) ||
                field.value?.let { v -> SENSITIVE_WORDS.containsMatchIn(v) || hasSensitivePhrase(v) } == true
        }

    /**
     * A password field or keyboard always refuses, and so does a text box: typed text is the user's
     * own. The one exception is Instagram's resting comment box on the reel player, which shows only
     * its hint ("Add a comment…") until the user types; a box still showing its hint holds nothing.
     */
    private fun isSensitiveInput(
        field: NodeField,
        sourceApp: SourceApp?,
    ): Boolean {
        val cls = field.className?.lowercase() ?: return false
        if (SENSITIVE_CLASS_HINTS.any(cls::contains)) return true
        if (!cls.contains(TEXT_INPUT_CLASS)) return false
        return !(sourceApp == SourceApp.INSTAGRAM_REELS && field.showingHint)
    }

    private fun hasSensitivePhrase(value: String): Boolean {
        val v = value.lowercase()
        return SENSITIVE_PHRASES.any(v::contains)
    }

    private val SENSITIVE_CLASS_HINTS = listOf("password", "keyboard")

    private const val TEXT_INPUT_CLASS = "edittext"

    /** Words that refuse only as whole words, so "hotpot", "footprint" and "potpie" are not a one-time code. */
    private val SENSITIVE_WORDS =
        Regex("""(?<![\p{L}\p{M}\p{N}])(?:otp|cvv|password)(?![\p{L}\p{M}\p{N}])""", RegexOption.IGNORE_CASE)

    private val SENSITIVE_PHRASES =
        listOf(
            "enter pin",
            "card number",
            "incognito",
            "private browsing",
            "message…",
            "send message",
        )
}
