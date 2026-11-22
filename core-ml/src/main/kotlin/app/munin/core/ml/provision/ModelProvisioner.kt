package app.munin.core.ml.provision

import app.munin.core.common.MuninLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * Places + integrity-verifies on-device model files so the real engines (EmbeddingGemma / Gemma on
 * LiteRT-LM) can load them — the other half of closing "no real AI runs on any device":
 * the tier now SELECTS a variant ([app.munin.core.ml.ModelCatalog]) AND provisioning gets that
 * variant's `.task` onto the device.
 *
 * Integrity discipline: bytes are copied to a temp sibling (`<name>.part`), verified (size, then SHA-256
 * when pinned), and only then atomically renamed to the final path — a partial or corrupt file is never
 * visible to the loader. A pre-existing CORRUPT file (present but failing its pin) is purged and
 * reinstalled from a good source (self-heal). All sources are zero-network by default; a network
 * [ModelSource] is a separate, consent-gated addition that composes here unchanged.
 *
 * [provision] never throws: a copy/verify failure leaves the file absent and the caller's fallback rung
 * answering. Calls are serialized by a [Mutex] so a concurrent worker + on-demand trigger can't race the
 * same file.
 */
class ModelProvisioner(
    private val modelsDir: File,
    private val sources: List<ModelSource>,
    private val logger: MuninLogger,
    private val hash: (File) -> String = Sha256::of,
) {
    private val mutex = Mutex()

    /**
     * The current on-device state of [artifact] without copying anything. Hashes the file only when a
     * pin exists and the file is present, so this is cheap for the ABSENT/unpinned cases; call it off
     * the main thread when a pinned hash over a large file is possible.
     */
    fun status(artifact: ModelArtifact): ModelStatus {
        val file = File(modelsDir, artifact.fileName)
        if (!file.exists()) return ModelStatus.ABSENT
        return if (verifiesInPlace(file, artifact)) ModelStatus.READY else ModelStatus.CORRUPT
    }

    /**
     * Records that the file for [artifact] is already verified, by the downloader, so the next status
     * check doesn't hash gigabytes again.
     */
    fun markVerified(artifact: ModelArtifact) {
        val expected = artifact.sha256 ?: return
        val file = File(modelsDir, artifact.fileName)
        if (file.exists()) writeSeal(file, expected)
    }

    /**
     * Ensure [artifact] is present + verified in the models dir. Idempotent + serialized: an
     * already-verified file is a no-op; otherwise walk [sources] in order and install the first that
     * supplies a byte-valid copy. A present-but-corrupt file is purged first so it can't shadow a good
     * source. Returns the [ProvisionOutcome]; never throws (except structured cancellation).
     */
    suspend fun provision(artifact: ModelArtifact): ProvisionOutcome =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val file = File(modelsDir, artifact.fileName)
                if (file.exists() && verifiesInPlace(file, artifact)) {
                    return@withLock ProvisionOutcome.ALREADY_READY
                }
                if (file.exists()) {
                    // A present-but-corrupt file must not shadow a good source: purge before reinstalling.
                    logger.w(TAG, "purging corrupt/stale ${artifact.fileName} before reinstall")
                    file.delete()
                }

                var sawSource = false
                for (source in sources) {
                    val available =
                        runCatching { source.canProvide(artifact.fileName) }.getOrDefault(false)
                    if (!available) continue
                    sawSource = true
                    if (tryInstall(source, artifact, file)) {
                        logger.i(TAG, "provisioned ${artifact.fileName} from ${source.name}")
                        return@withLock ProvisionOutcome.INSTALLED
                    }
                    logger.w(TAG, "${source.name} supplied ${artifact.fileName} but it failed verification")
                }
                if (sawSource) ProvisionOutcome.VERIFICATION_FAILED else ProvisionOutcome.NO_SOURCE
            }
        }

    /**
     * Install [artifact] from a stream the USER supplied — the file-picker path.
     *
     * This is how a model reaches an ordinary phone while the app stays completely offline: the user
     * downloads the file themselves and hands it over through the system picker, so Munin needs no
     * network permission at all. The stream is wrapped as a one-shot source and run through the SAME
     * copy-verify-atomic-publish path as every other source, so a hand-picked file gets identical
     * integrity treatment to one we fetched ourselves — no weaker path for user-supplied bytes.
     *
     * An existing file is replaced: picking a file is an explicit instruction, not a suggestion.
     */
    suspend fun installFrom(
        artifact: ModelArtifact,
        input: InputStream,
    ): ProvisionOutcome =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val dest = File(modelsDir, artifact.fileName)
                dest.delete()
                val picked =
                    object : ModelSource {
                        override val name = "user-picked"

                        override suspend fun canProvide(fileName: String) = true

                        override suspend fun copyInto(
                            fileName: String,
                            dest: File,
                        ) {
                            input.use { source -> dest.outputStream().use { out -> source.copyTo(out) } }
                        }
                    }
                if (tryInstall(picked, artifact, dest)) {
                    ProvisionOutcome.INSTALLED
                } else {
                    ProvisionOutcome.VERIFICATION_FAILED
                }
            }
        }

    /** Copy from [source] to a temp sibling, verify, then atomically publish. Returns success. */
    private suspend fun tryInstall(
        source: ModelSource,
        artifact: ModelArtifact,
        dest: File,
    ): Boolean {
        modelsDir.mkdirs()
        val temp = File(modelsDir, "${artifact.fileName}$TEMP_SUFFIX")
        temp.delete()
        try {
            source.copyInto(artifact.fileName, temp)
        } catch (e: CancellationException) {
            temp.delete()
            throw e
        } catch (e: Throwable) {
            // Throwable, not Exception: a copy of a huge file can OutOfMemoryError (an Error) on a
            // low-RAM device; that must fail this source and fall through, never crash the worker.
            logger.w(TAG, "copy from ${source.name} failed: ${e.message}")
            temp.delete()
            return false
        }
        if (!verifies(temp, artifact)) {
            temp.delete()
            return false
        }
        if (artifact.sha256 == null) {
            logger.w(TAG, "installed ${artifact.fileName} UNVERIFIED — no pinned SHA-256 (pin before release)")
        }
        if (!temp.renameTo(dest)) {
            logger.w(TAG, "failed to publish ${artifact.fileName} (rename)")
            temp.delete()
            return false
        }
        artifact.sha256?.let { writeSeal(dest, it) }
        return true
    }

    /**
     * [verifies] for a file at its final path, remembering the result. A Gemma model is gigabytes, so
     * hashing it on every launch and every visit to Settings would cost real time and battery. A small
     * sidecar records the hash this exact file (same size and modification time) already passed.
     */
    private fun verifiesInPlace(
        file: File,
        artifact: ModelArtifact,
    ): Boolean {
        val expected = artifact.sha256 ?: return verifies(file, artifact)
        if (file.length() > 0 && artifact.sizeBytes.let { it == null || it == file.length() }) {
            val seal = runCatching { sealFile(file).readText() }.getOrNull()
            if (seal == sealOf(file, expected)) return true
        }
        val passed = verifies(file, artifact)
        if (passed) writeSeal(file, expected)
        return passed
    }

    private fun sealFile(file: File) = File(file.parentFile, "${file.name}$SEAL_SUFFIX")

    private fun sealOf(
        file: File,
        sha256: String,
    ): String = "${sha256.lowercase()} ${file.length()} ${file.lastModified()}"

    private fun writeSeal(
        file: File,
        sha256: String,
    ) {
        // Only an optimization: failing to write it means the next check hashes the file again.
        runCatching { sealFile(file).writeText(sealOf(file, sha256)) }
            .onFailure { logger.w(TAG, "could not record verification of ${file.name}") }
    }

    /**
     * A file passes when it is non-empty, matches [ModelArtifact.sizeBytes] (if given), and matches
     * [ModelArtifact.sha256] (if pinned). An unpinned artifact accepts any present non-empty file — the
     * bootstrap escape hatch, logged at install time; it MUST be pinned before any network source ships.
     */
    private fun verifies(
        file: File,
        artifact: ModelArtifact,
    ): Boolean {
        if (file.length() == 0L) return false
        artifact.sizeBytes?.let { if (file.length() != it) return false }
        val expected = artifact.sha256 ?: return true
        val actual = runCatching { hash(file) }.getOrNull() ?: return false
        return actual.equals(expected, ignoreCase = true)
    }

    private companion object {
        const val TAG = "ModelProvisioner"
        const val TEMP_SUFFIX = ".part"
        const val SEAL_SUFFIX = ".verified"
    }
}
