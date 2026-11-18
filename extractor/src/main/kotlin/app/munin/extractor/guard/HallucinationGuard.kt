package app.munin.extractor.guard

import app.munin.core.model.Asserted
import app.munin.extractor.model.FusedSignals
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The core anti-hallucination control: every extracted field's
 * value must be grounded in the source evidence. Ungrounded fields are **dropped**
 * (returned as an honest null) so they are never asserted as fact — unless the field
 * was user-[verified][Asserted.verified], which overrides the guard.
 */
@Singleton
class HallucinationGuard
    @Inject
    constructor() {
        /** The grounded field, or `null` if its value cannot be verified against [sources]. */
        fun <T> verify(
            field: Asserted<T>,
            sources: FusedSignals,
        ): Asserted<T>? {
            if (field.verified) return field
            val value = field.value ?: return null
            return if (CitationVerifier.isGrounded(value.toString(), sources.sourceText)) field else null
        }

        /** Keeps only the grounded fields from [fields]. */
        fun <T> verifyAll(
            fields: List<Asserted<T>>,
            sources: FusedSignals,
        ): List<Asserted<T>> = fields.mapNotNull { verify(it, sources) }
    }
