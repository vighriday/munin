package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.model.MemoryId
import app.munin.vault.fakes.FakeEmbeddingDao
import app.munin.vault.internal.StubEmbedder
import app.munin.vault.internal.VectorCodec
import app.munin.vault.internal.VectorIndexImpl
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

class VectorPathTest {
    private val clock =
        object : MuninClock {
            override fun now(): Instant = Instant.parse("2026-07-06T00:00:00Z")
        }
    private val embedder = StubEmbedder()
    private val dispatchers =
        object : app.munin.core.common.DispatcherProvider {
            override val io = kotlinx.coroutines.Dispatchers.Unconfined
            override val default = kotlinx.coroutines.Dispatchers.Unconfined
            override val main = kotlinx.coroutines.Dispatchers.Unconfined
        }

    private fun index(dao: FakeEmbeddingDao = FakeEmbeddingDao()) = VectorIndexImpl(dao, embedder, clock, dispatchers)

    @Test
    fun `vector codec round-trips a float array losslessly`() {
        val v = floatArrayOf(0.1f, -0.5f, 3.14f, 0f, 1000.25f)
        val decoded = VectorCodec.decode(VectorCodec.encode(v))
        assertThat(decoded).usingExactEquality().containsExactly(0.1f, -0.5f, 3.14f, 0f, 1000.25f).inOrder()
    }

    @Test
    fun `identical text scores similarity near 1`() {
        val a = embedder.embed("creamy tomato pasta with basil")
        val b = embedder.embed("creamy tomato pasta with basil")
        // cosine of identical normalized vectors ~= 1.
        val dot = a.indices.fold(0f) { acc, i -> acc + a[i] * b[i] }
        assertThat(dot).isWithin(1e-4f).of(1f)
    }

    @Test
    fun `kNN ranks the most similar memory first`() =
        runTest {
            val dao = FakeEmbeddingDao()
            val idx = index(dao)
            val pasta = MemoryId.new()
            idx.index(pasta, "creamy tomato pasta recipe with fresh basil")
            idx.index(MemoryId.new(), "how to change a car tire safely")
            idx.index(MemoryId.new(), "deadlift form tips for beginners")

            val hits = (idx.query("tomato pasta basil recipe", k = 3) as AppResult.Success).data
            assertThat(hits).isNotEmpty()
            assertThat(hits.first().id).isEqualTo(pasta)
            assertThat(hits.first().similarity).isGreaterThan(hits.last().similarity)
        }

    @Test
    fun `index is rebuildable — same text yields the same stored vector`() =
        runTest {
            val dao = FakeEmbeddingDao()
            val idx = index(dao)
            val id = MemoryId.new()
            idx.index(id, "repeatable text")
            val first = dao.getById(id.value)!!.vector.copyOf()
            idx.index(id, "repeatable text") // re-index (idempotent upsert)
            val second = dao.getById(id.value)!!.vector
            assertThat(second).isEqualTo(first)
        }

    @Test
    fun `remove deletes the embedding`() =
        runTest {
            val dao = FakeEmbeddingDao()
            val idx = index(dao)
            val id = MemoryId.new()
            idx.index(id, "some text")
            assertThat(idx.size()).isEqualTo(1)
            idx.remove(id)
            assertThat(idx.size()).isEqualTo(0)
        }
}
