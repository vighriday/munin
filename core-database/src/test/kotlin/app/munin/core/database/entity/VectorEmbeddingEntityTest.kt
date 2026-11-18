package app.munin.core.database.entity

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VectorEmbeddingEntityTest {
    @Test
    fun `equals is structural over the vector blob`() {
        val a = VectorEmbeddingEntity("id1", "mem1", "VISION_512", 512, byteArrayOf(1, 2, 3), null, "v@1", 100L)
        val b = VectorEmbeddingEntity("id1", "mem1", "VISION_512", 512, byteArrayOf(1, 2, 3), null, "v@1", 100L)
        val c = a.copy(vector = byteArrayOf(9, 9, 9))
        assertThat(a).isEqualTo(b)
        assertThat(a).isNotEqualTo(c)
        assertThat(a.hashCode()).isEqualTo(b.hashCode())
    }

    @Test
    fun `space constants match their stored names`() {
        assertThat(VectorSpace.TEXT_256).isEqualTo("TEXT_256")
        assertThat(VectorSpace.VISION_512).isEqualTo("VISION_512")
    }
}
