package app.munin.observability

import app.munin.observability.audit.AttributeCodec
import org.junit.Assert.assertEquals
import org.junit.Test

class AttributeCodecTest {
    @Test
    fun `empty map round-trips to empty string`() {
        assertEquals("", AttributeCodec.encode(emptyMap()))
        assertEquals(emptyMap<String, String>(), AttributeCodec.decode(""))
    }

    @Test
    fun `simple pairs round-trip`() {
        val m = linkedMapOf("fps" to "2", "cpu" to "31%")
        assertEquals(m, AttributeCodec.decode(AttributeCodec.encode(m)))
    }

    @Test
    fun `values containing the delimiters survive`() {
        val m = mapOf("caption" to "buy now; link=in bio", "note" to "a=b;c=d")
        val decoded = AttributeCodec.decode(AttributeCodec.encode(m))
        assertEquals(m, decoded)
    }

    @Test
    fun `unicode and spaces survive`() {
        val m = mapOf("creator" to "@josé_cooks 🍳", "title" to "3 min pasta")
        assertEquals(m, AttributeCodec.decode(AttributeCodec.encode(m)))
    }

    @Test
    fun `insertion order is preserved`() {
        val m = linkedMapOf("z" to "1", "a" to "2", "m" to "3")
        val decoded = AttributeCodec.decode(AttributeCodec.encode(m))
        assertEquals(listOf("z", "a", "m"), decoded.keys.toList())
    }

    @Test
    fun `empty value round-trips`() {
        val m = mapOf("flag" to "")
        assertEquals(m, AttributeCodec.decode(AttributeCodec.encode(m)))
    }
}
