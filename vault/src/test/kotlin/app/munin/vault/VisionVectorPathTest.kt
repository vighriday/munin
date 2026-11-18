package app.munin.vault

import android.graphics.Bitmap
import app.munin.core.common.AppResult
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.ml.VisionEmbedder
import app.munin.core.model.MemoryId
import app.munin.vault.fakes.FakeVectorEmbeddingDao
import app.munin.vault.internal.VisionVectorIndexImpl
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant
import kotlin.math.sqrt

class VisionVectorPathTest {
    private val clock =
        object : MuninClock {
            override fun now(): Instant = Instant.parse("2026-07-19T00:00:00Z")
        }
    private val dispatchers =
        object : DispatcherProvider {
            override val io = Dispatchers.Unconfined
            override val default = Dispatchers.Unconfined
            override val main = Dispatchers.Unconfined
        }

    /** Deterministic 512-d "vision" embedder: hashes a label into a stable, L2-normalized vector. */
    private val embedder =
        object : VisionEmbedder {
            override val dimension = 512

            override suspend fun embed(bitmap: Bitmap): FloatArray = error("JVM test uses vecFor(), not a real Bitmap")
        }

    private fun index(dao: FakeVectorEmbeddingDao = FakeVectorEmbeddingDao()) =
        VisionVectorIndexImpl(dao, embedder, clock, dispatchers)

    /** A stable 512-d unit vector from a label — the JVM stand-in for a frame embedding. */
    private fun vecFor(label: String): FloatArray {
        val v = FloatArray(512)
        var h = label.hashCode()
        for (i in v.indices) {
            h = h * 1103515245 + 12345
            v[i] = ((h ushr 8) and 0xFFFF).toFloat() / 65535f
        }
        var norm = 0f
        for (x in v) norm += x * x
        norm = sqrt(norm)
        if (norm > 0f) for (i in v.indices) v[i] = v[i] / norm
        return v
    }

    @Test
    fun `kNN ranks the most visually similar memory first`() =
        runTest {
            val dao = FakeVectorEmbeddingDao()
            val idx = index(dao)
            val neon = MemoryId.new()
            idx.indexVec(neon, vecFor("neon rainy street at night"))
            idx.indexVec(MemoryId.new(), vecFor("muted beige apartment tour"))
            idx.indexVec(MemoryId.new(), vecFor("hands kneading dough on wood"))

            val hits = (idx.queryVec(vecFor("neon rainy street at night"), k = 3) as AppResult.Success).data
            assertThat(hits).isNotEmpty()
            assertThat(hits.first().id).isEqualTo(neon)
            assertThat(hits.first().similarity).isGreaterThan(hits.last().similarity)
        }

    @Test
    fun `query over an empty vision partition returns empty, not an error`() =
        runTest {
            val hits = (index().queryVec(vecFor("anything"), k = 5) as AppResult.Success).data
            assertThat(hits).isEmpty()
        }

    @Test
    fun `identical frame scores similarity near 1`() =
        runTest {
            val dao = FakeVectorEmbeddingDao()
            val idx = index(dao)
            val id = MemoryId.new()
            idx.indexVec(id, vecFor("same frame"))
            val hits = (idx.queryVec(vecFor("same frame"), k = 1) as AppResult.Success).data
            assertThat(hits.first().similarity).isWithin(1e-4f).of(1f)
        }

    @Test
    fun `remove deletes the vision embedding`() =
        runTest {
            val dao = FakeVectorEmbeddingDao()
            val idx = index(dao)
            val id = MemoryId.new()
            idx.indexVec(id, vecFor("some frame"))
            assertThat(idx.size()).isEqualTo(1)
            idx.remove(id)
            assertThat(idx.size()).isEqualTo(0)
        }
}
