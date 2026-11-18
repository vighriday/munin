package app.munin.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GraphEdgeTest {
    @Test
    fun `edge vocabulary is the closed 12-member set`() {
        assertThat(EdgeType.entries).hasSize(12)
    }

    @Test
    fun `wire strings are lowercase_snake_case and round-trip`() {
        EdgeType.entries.forEach { type ->
            assertThat(type.wire).matches("[a-z]+(_[a-z]+)*")
            assertThat(EdgeType.fromWire(type.wire)).isEqualTo(type)
        }
    }

    @Test
    fun `unknown wire string returns null`() {
        assertThat(EdgeType.fromWire("about_topic")).isNull()
        assertThat(EdgeType.fromWire("same_creator")).isNull()
    }

    @Test
    fun `canonical names are present`() {
        val wires = EdgeType.entries.map { it.wire }.toSet()
        assertThat(wires).containsExactly(
            "watched", "created_by", "mentions", "belongs_to_topic",
            "uses_sound", "similar_to", "same_content_as", "co_occurs_with",
            "repost_of", "part_of_session", "appears_in", "derived_from",
        )
    }
}
