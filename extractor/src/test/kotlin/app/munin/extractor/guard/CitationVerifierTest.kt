package app.munin.extractor.guard

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CitationVerifierTest {
    @Test
    fun `substring match is grounded`() {
        assertThat(CitationVerifier.isGrounded("spaghetti", "add the spaghetti and boil")).isTrue()
        assertThat(CitationVerifier.isGrounded("Blue Widget Deluxe", "the blue widget deluxe costs money")).isTrue()
    }

    @Test
    fun `punctuation and case are ignored`() {
        assertThat(CitationVerifier.isGrounded("$9.99!", "it costs 9 99 dollars")).isTrue()
    }

    @Test
    fun `fabricated value is not grounded`() {
        assertThat(CitationVerifier.isGrounded("teleportation device", "add spaghetti and boil water")).isFalse()
    }

    @Test
    fun `blank value is not grounded`() {
        assertThat(CitationVerifier.isGrounded("   ", "anything at all")).isFalse()
    }
}
