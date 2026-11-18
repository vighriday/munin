package app.munin.extractor.typed

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.model.ExtractionKind
import app.munin.core.model.Modality
import app.munin.extractor.model.FusedSignals
import app.munin.extractor.model.TypedExtraction
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deterministic product extractor: name = first source line, price via a currency pattern, url via a
 * link pattern. Values are copied verbatim from the source (grounded), but a regex match is only a
 * heuristic guess at a field's identity — so they carry MEDIUM confidence and render soft, never as
 * HIGH-band asserted fact.
 */
@Singleton
class ProductExtractor
    @Inject
    constructor(
        private val clock: MuninClock,
    ) : TypedExtractor {
        override val kind: ExtractionKind = ExtractionKind.PRODUCT

        override fun canHandle(signals: FusedSignals): Boolean {
            val text = signals.sourceText.lowercase()
            return PRICE.containsMatchIn(text) || PRODUCT_HINT.containsMatchIn(text)
        }

        override suspend fun extract(signals: FusedSignals): AppResult<TypedExtraction> {
            val now = clock.now()
            val name =
                signals.caption?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
                    ?: signals.sourceText.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
            val price = PRICE.find(signals.sourceText)?.value
            val url = URL.find(signals.sourceText)?.value
            return AppResult.Success(
                TypedExtraction.Product(
                    name = name?.let { assertedText(it, NAME_CONF, Modality.CAPTION, now) },
                    price = price?.let { assertedText(it, PRICE_CONF, Modality.OCR, now) },
                    url = url?.let { assertedText(it, URL_CONF, Modality.CAPTION, now) },
                ),
            )
        }

        private companion object {
            val PRICE = Regex("[$€£]\\s?\\d+([.,]\\d{2})?")
            val URL = Regex("https?://\\S+")
            val PRODUCT_HINT = Regex("buy|price|shop|link in bio|discount", RegexOption.IGNORE_CASE)

            // A regex hit is GROUNDED (the value is verbatim from the source) but not VERIFIED — that a
            // matched token is really the product's price/url/name is a heuristic guess, not multi-signal
            // agreement. So these stay in the MEDIUM band (0.60–0.85, shown soft "looks like…"), never
            // HIGH (>= 0.85, "asserted as fact"). Promote only when real
            // cross-modal confirmation exists (see ConfidenceScorer, not yet wired).
            const val NAME_CONF = 0.7f
            const val PRICE_CONF = 0.75f
            const val URL_CONF = 0.7f
        }
    }
