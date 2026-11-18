package app.munin.vault

import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.ml.EmbeddingModel
import app.munin.core.ml.ModelUnavailableException
import app.munin.observability.testing.RecordingTelemetryBus
import app.munin.vault.internal.GemmaEmbedder
import app.munin.vault.internal.StubEmbedder
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

/**
 * Proves the fallback ladder `EmbeddingGemma → bag-of-words` at the embedder seam:
 * when the on-device model is unavailable (not yet provisioned / load failure), [GemmaEmbedder]
 * transparently returns the deterministic stub's vector instead of throwing — so the vector path
 * keeps working (degraded, never broken) on a device or CI without the model.
 */
class GemmaEmbedderFallbackTest {
    private val noopLogger =
        object : MuninLogger {
            override fun d(
                tag: String,
                message: String,
            ) = Unit

            override fun i(
                tag: String,
                message: String,
            ) = Unit

            override fun w(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit

            override fun e(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit
        }

    private val clock =
        object : MuninClock {
            override fun now(): Instant = Instant.parse("2026-07-13T00:00:00Z")
        }

    private val unavailableModel =
        object : EmbeddingModel {
            override val dimension: Int = 768

            override suspend fun embed(text: String): FloatArray =
                throw ModelUnavailableException("model not present (test)")
        }

    @Test
    fun `falls back to the deterministic stub when EmbeddingGemma is unavailable`() {
        val stub = StubEmbedder()
        val telemetry = RecordingTelemetryBus()
        val embedder = GemmaEmbedder(unavailableModel, stub, telemetry, clock, noopLogger)

        val viaGemma = embedder.embed("3 ingredient pasta recipe")
        val viaStub = stub.embed("3 ingredient pasta recipe")

        // Same vector as the stub would produce, and the stable 256-d index dimension.
        assertThat(embedder.dims).isEqualTo(256)
        assertThat(viaGemma.size).isEqualTo(256)
        assertThat(viaGemma.toList()).isEqualTo(viaStub.toList())

        // Degradation is VISIBLE in telemetry (the embedder was a silent component).
        assertThat(
            telemetry.recorded.any { it.message?.contains("bag-of-words fallback") == true },
        ).isTrue()
    }

    @Test
    fun `real model output is Matryoshka-truncated to the 256-d index dimension and normalized`() {
        // A model that returns a constant 768-d vector; the embedder must truncate to 256 + renormalize.
        val constantModel =
            object : EmbeddingModel {
                override val dimension: Int = 768

                override suspend fun embed(text: String): FloatArray = FloatArray(768) { 1f }
            }
        val embedder = GemmaEmbedder(constantModel, StubEmbedder(), RecordingTelemetryBus(), clock, noopLogger)

        val vec = embedder.embed("anything")

        assertThat(vec.size).isEqualTo(256)
        // L2 norm of the truncated+renormalized vector is 1 (all equal components => 1/sqrt(256)).
        val norm = kotlin.math.sqrt(vec.fold(0f) { acc, v -> acc + v * v })
        assertThat(norm).isWithin(1e-4f).of(1f)
        assertThat(vec[0]).isWithin(1e-4f).of(1f / kotlin.math.sqrt(256f))
    }
}
