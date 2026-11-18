package app.munin.core.database.entity

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RevisitStateEntityTest {
    @Test
    fun `revisit state carries the per-memory override`() {
        val s = RevisitStateEntity(memoryObjectId = "mem1", status = "DISMISSED", updatedAt = 100L)
        assertThat(s.memoryObjectId).isEqualTo("mem1")
        assertThat(s.status).isEqualTo("DISMISSED")
        assertThat(s.updatedAt).isEqualTo(100L)
    }
}
