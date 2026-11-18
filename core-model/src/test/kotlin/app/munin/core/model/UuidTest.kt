package app.munin.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UuidTest {
    @Test
    fun `v7 has the canonical shape`() {
        val id = Uuid.v7()
        assertThat(id).hasLength(36)
        assertThat(id).matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        // Version nibble is '7' (index 14).
        assertThat(id[14]).isEqualTo('7')
        // Variant nibble is one of 8,9,a,b (index 19).
        assertThat("89ab").contains(id[19].toString())
    }

    @Test
    fun `v7 is time-sortable by its millis prefix`() {
        val early = Uuid.v7(unixMillis = 1_000L)
        val late = Uuid.v7(unixMillis = 2_000_000L)
        // The 48-bit timestamp prefix makes later ids sort lexicographically after.
        assertThat(early < late).isTrue()
    }

    @Test
    fun `ids are unique across many draws`() {
        val ids = (1..1000).map { MemoryId.new().value }.toSet()
        assertThat(ids).hasSize(1000)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank id is rejected`() {
        MemoryId("")
    }
}
