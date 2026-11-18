package app.munin.extractor.stage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CaptionParserTest {
    private val parser = CaptionParser()

    @Test
    fun `extracts hashtags handles and urls with offsets`() {
        val caption = "Try this #recipe by @chef_ana see https://example.com/x"
        val parsed = parser.parse(caption)

        assertThat(parsed.hashtags.map { it.text }).containsExactly("#recipe")
        assertThat(parsed.handles.map { it.text }).containsExactly("@chef_ana")
        assertThat(parsed.urls.map { it.text }).containsExactly("https://example.com/x")

        // Offsets point back at the exact substring.
        val hashtag = parsed.hashtags.single()
        assertThat(caption.substring(hashtag.start, hashtag.end)).isEqualTo("#recipe")
    }

    @Test
    fun `empty caption yields nothing`() {
        val parsed = parser.parse("")
        assertThat(parsed.hashtags).isEmpty()
        assertThat(parsed.handles).isEmpty()
        assertThat(parsed.urls).isEmpty()
    }
}
