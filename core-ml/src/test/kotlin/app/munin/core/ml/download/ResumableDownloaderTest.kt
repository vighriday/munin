package app.munin.core.ml.download

import app.munin.core.ml.ModelSpec
import app.munin.core.ml.provision.Sha256
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

class ResumableDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = ByteArray(5_000) { (it % 251).toByte() }

    private val target: File get() = File(tmp.root, "models/model.litertlm")
    private val partial: File get() = File(tmp.root, "models/model.litertlm.download")

    private fun pinned(data: ByteArray = bytes): ModelDownload {
        val file = tmp.newFile()
        file.writeBytes(data)
        return ModelDownload(
            spec = ModelSpec("model.litertlm", "model"),
            url = "https://example.test/m",
            sizeBytes = data.size.toLong(),
            sha256 = Sha256.of(file),
        )
    }

    /** Serves [content] as a server honouring Range requests would, and records what was asked. */
    private class FakeServer(
        private val content: ByteArray,
        private val honoursRange: Boolean = true,
        private val status: Int? = null,
        private val failAfterBytes: Int? = null,
    ) : HttpSource {
        val requestedFrom = mutableListOf<Long>()

        override suspend fun open(
            url: String,
            fromByte: Long,
        ): HttpBody {
            requestedFrom += fromByte
            status?.let { return HttpBody(it, ByteArrayInputStream(ByteArray(0))) }
            val start = if (honoursRange) fromByte.toInt() else 0
            val body = content.copyOfRange(start, content.size)
            val stream: InputStream =
                if (failAfterBytes == null) ByteArrayInputStream(body) else FailingStream(body, failAfterBytes)
            return HttpBody(if (honoursRange && fromByte > 0) 206 else 200, stream)
        }
    }

    private class FailingStream(
        private val data: ByteArray,
        private val failAfter: Int,
    ) : InputStream() {
        private var position = 0

        override fun read(): Int {
            if (position >= failAfter) throw IOException("connection lost")
            return data[position++].toInt() and 0xFF
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (position >= failAfter) throw IOException("connection lost")
            val count = minOf(len, failAfter - position, data.size - position)
            System.arraycopy(data, position, b, off, count)
            position += count
            return count
        }
    }

    @Test
    fun `a clean download is verified and published`() =
        runTest {
            val progress = mutableListOf<Long>()

            val result = ResumableDownloader(FakeServer(bytes)).download(pinned(), target) { progress += it }

            assertThat(result).isEqualTo(DownloadResult.Verified)
            assertThat(target.readBytes()).isEqualTo(bytes)
            assertThat(partial.exists()).isFalse()
            assertThat(progress.last()).isEqualTo(bytes.size.toLong())
        }

    @Test
    fun `an interrupted download resumes from the bytes it kept`() =
        runTest {
            val pin = pinned()
            val first = ResumableDownloader(FakeServer(bytes, failAfterBytes = 3_000)).download(pin, target)
            assertThat(first).isInstanceOf(DownloadResult.Failed::class.java)
            assertThat(partial.length()).isEqualTo(3_000)
            assertThat(target.exists()).isFalse()

            val server = FakeServer(bytes)
            val second = ResumableDownloader(server).download(pin, target)

            assertThat(server.requestedFrom).containsExactly(3_000L)
            assertThat(second).isEqualTo(DownloadResult.Verified)
            assertThat(target.readBytes()).isEqualTo(bytes)
        }

    @Test
    fun `a server that ignores range restarts from zero`() =
        runTest {
            val pin = pinned()
            partial.parentFile?.mkdirs()
            partial.writeBytes(bytes.copyOf(1_000))

            val result = ResumableDownloader(FakeServer(bytes, honoursRange = false)).download(pin, target)

            assertThat(result).isEqualTo(DownloadResult.Verified)
            assertThat(target.readBytes()).isEqualTo(bytes)
        }

    @Test
    fun `wrong bytes are deleted and never published`() =
        runTest {
            val pin = pinned()
            val corrupted = bytes.copyOf().also { it[10] = (it[10] + 1).toByte() }

            val result = ResumableDownloader(FakeServer(corrupted)).download(pin, target)

            assertThat(result).isEqualTo(DownloadResult.HashMismatch)
            assertThat(target.exists()).isFalse()
            assertThat(partial.exists()).isFalse()
        }

    @Test
    fun `a stream that ends early keeps its bytes for the next attempt`() =
        runTest {
            val pin = pinned()

            val result = ResumableDownloader(FakeServer(bytes.copyOf(2_000))).download(pin, target)

            assertThat(result).isInstanceOf(DownloadResult.Failed::class.java)
            assertThat(partial.length()).isEqualTo(2_000)
            assertThat(target.exists()).isFalse()
        }

    @Test
    fun `a complete partial file is verified without contacting the server`() =
        runTest {
            val pin = pinned()
            partial.parentFile?.mkdirs()
            partial.writeBytes(bytes)
            val server = FakeServer(bytes)

            val result = ResumableDownloader(server).download(pin, target)

            assertThat(result).isEqualTo(DownloadResult.Verified)
            assertThat(server.requestedFrom).isEmpty()
        }

    @Test
    fun `a partial file longer than the model is discarded`() =
        runTest {
            val pin = pinned()
            partial.parentFile?.mkdirs()
            partial.writeBytes(ByteArray(bytes.size + 10))
            val server = FakeServer(bytes)

            val result = ResumableDownloader(server).download(pin, target)

            assertThat(server.requestedFrom).containsExactly(0L)
            assertThat(result).isEqualTo(DownloadResult.Verified)
        }

    @Test
    fun `a rejected offset drops the partial file so the retry starts clean`() =
        runTest {
            val pin = pinned()
            partial.parentFile?.mkdirs()
            partial.writeBytes(bytes.copyOf(1_000))

            val result = ResumableDownloader(FakeServer(bytes, status = 416)).download(pin, target)

            assertThat(result).isInstanceOf(DownloadResult.Failed::class.java)
            assertThat(partial.exists()).isFalse()
        }

    @Test
    fun `an http error keeps what was downloaded`() =
        runTest {
            val pin = pinned()
            partial.parentFile?.mkdirs()
            partial.writeBytes(bytes.copyOf(1_000))

            val result = ResumableDownloader(FakeServer(bytes, status = 503)).download(pin, target)

            assertThat(result).isInstanceOf(DownloadResult.Failed::class.java)
            assertThat(partial.length()).isEqualTo(1_000)
        }

    @Test
    fun `cancelling stops the download and keeps the bytes`() =
        runTest {
            val pin = pinned()

            val job =
                launch(Dispatchers.Default) {
                    ResumableDownloader(FakeServer(bytes)).download(pin, target) { cancel() }
                }
            job.join()

            assertThat(job.isCancelled).isTrue()
            assertThat(target.exists()).isFalse()
            assertThat(partial.length()).isEqualTo(bytes.size.toLong())
        }

    @Test
    fun `the catalog pins both gemma models to exact revisions`() {
        assertThat(ModelDownloads.GEMMA_4_E2B.sizeBytes).isEqualTo(2_588_147_712L)
        assertThat(ModelDownloads.GEMMA_4_E2B.sha256)
            .isEqualTo("181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c")
        assertThat(ModelDownloads.GEMMA_4_E2B.url).contains("/resolve/2d74ac41a33d7da82f39f7d5720a04c68514a103/")
        assertThat(ModelDownloads.GEMMA_4_E4B.sizeBytes).isEqualTo(3_659_530_240L)
        assertThat(ModelDownloads.GEMMA_4_E4B.sha256)
            .isEqualTo("0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0")
        assertThat(ModelDownloads.GEMMA_4_E4B.url).contains("/resolve/f254b5ba6e36f7d89cc7892e268e9877bc20f0a0/")
    }
}
