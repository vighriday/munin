package app.munin.core.ml.provision

import app.munin.core.common.MuninLogger
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Proves the provisioner's integrity discipline WITHOUT Android: install-on-valid, reject-and-purge on a
 * hash mismatch (no corrupt file ever left visible), no-op when already ready, source priority, and
 * self-heal of a pre-existing corrupt file. Uses temp dirs + a fake source; the real [SHA-256] hasher
 * runs so verification is exercised for real.
 */
class ModelProvisionerTest {
    @get:Rule val tmp = TemporaryFolder()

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

    /** A source that supplies fixed bytes for known names; counts copies so no-op can be asserted. */
    private class FakeSource(
        override val name: String,
        private val bytesByName: Map<String, ByteArray>,
    ) : ModelSource {
        var copies = 0

        override suspend fun canProvide(fileName: String): Boolean = bytesByName.containsKey(fileName)

        override suspend fun copyInto(
            fileName: String,
            dest: File,
        ) {
            copies++
            dest.writeBytes(bytesByName.getValue(fileName))
        }
    }

    private fun provisioner(vararg sources: ModelSource) =
        ModelProvisioner(modelsDir = File(tmp.root, "models"), sources = sources.toList(), logger = noopLogger)

    private fun sha256Of(bytes: ByteArray): String {
        val f = File.createTempFile("munin-hash", ".bin")
        return try {
            f.writeBytes(bytes)
            Sha256.of(f)
        } finally {
            f.delete()
        }
    }

    private val goodBytes = "EMBEDDING-GEMMA-WEIGHTS".toByteArray()

    private fun pinnedArtifact(name: String = "embeddinggemma.task") =
        ModelArtifact(fileName = name, sha256 = sha256Of(goodBytes), sizeBytes = goodBytes.size.toLong())

    @Test
    fun `no source leaves the artifact absent`() =
        runTest {
            val p = provisioner(FakeSource("empty", emptyMap()))
            val artifact = pinnedArtifact()

            assertThat(p.provision(artifact)).isEqualTo(ProvisionOutcome.NO_SOURCE)
            assertThat(p.status(artifact)).isEqualTo(ModelStatus.ABSENT)
            assertThat(File(File(tmp.root, "models"), artifact.fileName).exists()).isFalse()
        }

    @Test
    fun `a verified model is hashed once, then trusted until the file changes`() =
        runTest {
            val artifact = pinnedArtifact()
            var hashes = 0
            val p =
                ModelProvisioner(
                    modelsDir = File(tmp.root, "models"),
                    sources = listOf(FakeSource("asset", mapOf(artifact.fileName to goodBytes))),
                    logger = noopLogger,
                    hash = { file ->
                        hashes++
                        Sha256.of(file)
                    },
                )
            p.provision(artifact)
            val afterInstall = hashes

            repeat(3) { assertThat(p.status(artifact)).isEqualTo(ModelStatus.READY) }
            assertThat(p.provision(artifact)).isEqualTo(ProvisionOutcome.ALREADY_READY)
            assertThat(hashes).isEqualTo(afterInstall)

            // Same length, different bytes, new timestamp: the record no longer applies.
            val file = File(File(tmp.root, "models"), artifact.fileName)
            file.writeBytes("CORRUPTED-GEMMA-WEIGHTS".toByteArray())
            file.setLastModified(file.lastModified() + 5_000)
            assertThat(p.status(artifact)).isEqualTo(ModelStatus.CORRUPT)
        }

    @Test
    fun `a file the downloader verified is not hashed again`() =
        runTest {
            val artifact = pinnedArtifact()
            var hashes = 0
            val p =
                ModelProvisioner(
                    modelsDir = File(tmp.root, "models"),
                    sources = emptyList(),
                    logger = noopLogger,
                    hash = { file ->
                        hashes++
                        Sha256.of(file)
                    },
                )
            File(tmp.root, "models").mkdirs()
            File(File(tmp.root, "models"), artifact.fileName).writeBytes(goodBytes)

            p.markVerified(artifact)

            assertThat(p.status(artifact)).isEqualTo(ModelStatus.READY)
            assertThat(hashes).isEqualTo(0)
        }

    @Test
    fun `a byte-valid artifact installs and reports READY`() =
        runTest {
            val artifact = pinnedArtifact()
            val p = provisioner(FakeSource("asset", mapOf(artifact.fileName to goodBytes)))

            assertThat(p.provision(artifact)).isEqualTo(ProvisionOutcome.INSTALLED)
            assertThat(p.status(artifact)).isEqualTo(ModelStatus.READY)
            val installed = File(File(tmp.root, "models"), artifact.fileName)
            assertThat(installed.readBytes()).isEqualTo(goodBytes)
            // No temp artifact left behind.
            assertThat(File(File(tmp.root, "models"), "${artifact.fileName}.part").exists()).isFalse()
        }

    @Test
    fun `an already-ready file is a no-op and never touches a source`() =
        runTest {
            val artifact = pinnedArtifact()
            val source = FakeSource("asset", mapOf(artifact.fileName to goodBytes))
            val p = provisioner(source)
            p.provision(artifact) // first install
            source.copies = 0 // reset

            assertThat(p.provision(artifact)).isEqualTo(ProvisionOutcome.ALREADY_READY)
            assertThat(source.copies).isEqualTo(0)
        }

    @Test
    fun `a hash mismatch is rejected and leaves NO file`() =
        runTest {
            val artifact = pinnedArtifact()
            val tampered = "TAMPERED-WEIGHTS".toByteArray()
            val p = provisioner(FakeSource("asset", mapOf(artifact.fileName to tampered)))

            assertThat(p.provision(artifact)).isEqualTo(ProvisionOutcome.VERIFICATION_FAILED)
            // The corrupt bytes must NOT be published — nothing for the loader to pick up.
            assertThat(File(File(tmp.root, "models"), artifact.fileName).exists()).isFalse()
            assertThat(File(File(tmp.root, "models"), "${artifact.fileName}.part").exists()).isFalse()
            assertThat(p.status(artifact)).isEqualTo(ModelStatus.ABSENT)
        }

    @Test
    fun `an unpinned artifact accepts a present non-empty file`() =
        runTest {
            val artifact = ModelArtifact(fileName = "tiny-embedder.task", sha256 = null)
            val source = FakeSource("asset", mapOf(artifact.fileName to "anything".toByteArray()))
            val p = provisioner(source)

            assertThat(p.provision(artifact)).isEqualTo(ProvisionOutcome.INSTALLED)
            assertThat(p.status(artifact)).isEqualTo(ModelStatus.READY)
        }

    @Test
    fun `a size mismatch fails verification`() =
        runTest {
            // Correct hash is impossible to also satisfy with a wrong size, so pin only size here.
            val artifact = ModelArtifact(fileName = "e.task", sha256 = null, sizeBytes = 999_999L)
            val p = provisioner(FakeSource("asset", mapOf(artifact.fileName to goodBytes)))

            assertThat(p.provision(artifact)).isEqualTo(ProvisionOutcome.VERIFICATION_FAILED)
            assertThat(File(File(tmp.root, "models"), artifact.fileName).exists()).isFalse()
        }

    @Test
    fun `priority — a bad first source falls through to a good second`() =
        runTest {
            val artifact = pinnedArtifact()
            val bad = FakeSource("staged", mapOf(artifact.fileName to "wrong".toByteArray()))
            val good = FakeSource("asset", mapOf(artifact.fileName to goodBytes))
            val p = provisioner(bad, good)

            assertThat(p.provision(artifact)).isEqualTo(ProvisionOutcome.INSTALLED)
            assertThat(File(File(tmp.root, "models"), artifact.fileName).readBytes()).isEqualTo(goodBytes)
            assertThat(bad.copies).isEqualTo(1) // it WAS tried
            assertThat(good.copies).isEqualTo(1)
        }

    @Test
    fun `a pre-existing corrupt file is purged and reinstalled from a good source`() =
        runTest {
            val artifact = pinnedArtifact()
            val modelsDir = File(tmp.root, "models").also { it.mkdirs() }
            // Plant a corrupt file at the final path (right name, wrong bytes → fails the pin).
            File(modelsDir, artifact.fileName).writeBytes("CORRUPT".toByteArray())
            val p = provisioner(FakeSource("asset", mapOf(artifact.fileName to goodBytes)))

            assertThat(p.status(artifact)).isEqualTo(ModelStatus.CORRUPT) // sanity: detected as corrupt
            assertThat(p.provision(artifact)).isEqualTo(ProvisionOutcome.INSTALLED)
            assertThat(p.status(artifact)).isEqualTo(ModelStatus.READY)
            assertThat(File(modelsDir, artifact.fileName).readBytes()).isEqualTo(goodBytes)
        }
}
