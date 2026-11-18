package app.munin.extractor.stage

import app.munin.extractor.model.TextSpan
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deterministic caption/metadata parse: hashtags, @handles, and
 * URLs, each with exact character offsets so downstream fields can be grounded to the
 * caption. No ML — this runs in the realtime tier.
 */
@Singleton
class CaptionParser
    @Inject
    constructor() {
        data class ParsedCaption(
            val hashtags: List<TextSpan>,
            val handles: List<TextSpan>,
            val urls: List<TextSpan>,
        )

        fun parse(caption: String): ParsedCaption =
            ParsedCaption(
                hashtags = spans(HASHTAG, caption),
                handles = spans(HANDLE, caption),
                urls = spans(URL, caption),
            )

        private fun spans(
            regex: Regex,
            text: String,
        ): List<TextSpan> = regex.findAll(text).map { TextSpan(it.value, it.range.first, it.range.last + 1) }.toList()

        private companion object {
            val HASHTAG = Regex("#[A-Za-z0-9_]+")
            val HANDLE = Regex("@[A-Za-z0-9._]{2,30}")
            val URL = Regex("https?://\\S+")
        }
    }
