package app.munin.recorder.internal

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
    fun isSensitive(snapshot: CaptureSnapshot): Boolean = isSensitive(snapshot.fields)

    /** The pure fields-level check — shared by the a11y path and the pixel tier's pre-ML gate. */
    fun isSensitive(fields: List<NodeField>): Boolean =
        fields.any { field ->
            isSensitiveClass(field.className) ||
                field.value?.lowercase()?.let { v -> SENSITIVE_HINTS.any(v::contains) } == true
        }

    private fun isSensitiveClass(className: String?): Boolean {
        val cls = className?.lowercase() ?: return false
        return SENSITIVE_CLASS_HINTS.any(cls::contains)
    }

    private val SENSITIVE_CLASS_HINTS = listOf("password", "keyboard", "edittext")

    private val SENSITIVE_HINTS =
        listOf(
            "password",
            "enter pin",
            "one time password",
            "otp",
            "card number",
            "cvv",
            "incognito",
            "private browsing",
            "message…",
            "send message",
        )
}
