package app.munin.core.ml.download

import app.munin.core.ml.provision.Sha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** How a download ended. */
sealed interface DownloadResult {
    /** The file is at its target path and matches its pinned size and SHA-256. */
    data object Verified : DownloadResult

    /** The bytes were complete but wrong. They were deleted, so a retry starts clean. */
    data object HashMismatch : DownloadResult

    /** Interrupted. What arrived is kept, so a retry resumes from it. */
    data class Failed(
        val cause: Throwable,
    ) : DownloadResult
}

/** One open HTTP response. */
class HttpBody(
    val status: Int,
    val stream: InputStream,
    private val onClose: () -> Unit = {},
) : Closeable {
    override fun close() {
        try {
            stream.close()
        } finally {
            onClose()
        }
    }
}

/** Opens a URL, asking for the bytes from [HttpSource.open]'s `fromByte` onward. */
interface HttpSource {
    suspend fun open(
        url: String,
        fromByte: Long,
    ): HttpBody
}

/** The real [HttpSource]: HTTPS only, and no compression, so byte offsets mean file offsets. */
class HttpsSource : HttpSource {
    override suspend fun open(
        url: String,
        fromByte: Long,
    ): HttpBody =
        withContext(Dispatchers.IO) {
            require(url.startsWith("https://")) { "Models are only fetched over HTTPS" }
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (fromByte > 0) connection.setRequestProperty("Range", "bytes=$fromByte-")
            val status = connection.responseCode
            val stream = if (status in HTTP_SUCCESS) connection.inputStream else ByteArrayInputStream(ByteArray(0))
            HttpBody(status, stream, connection::disconnect)
        }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 30_000
        const val READ_TIMEOUT_MS = 60_000
        val HTTP_SUCCESS = 200..299
    }
}

/**
 * Fetches a model into `<target>.download`, resuming from whatever is already there, and moves it to
 * [File] `target` only after its size and SHA-256 match the pin. A partial or wrong file is never visible
 * at the target path.
 */
class ResumableDownloader(
    private val source: HttpSource,
    private val hash: (File) -> String = Sha256::of,
) {
    suspend fun download(
        download: ModelDownload,
        target: File,
        onProgress: (Long) -> Unit = {},
    ): DownloadResult =
        withContext(Dispatchers.IO) {
            target.parentFile?.mkdirs()
            val partial = File(target.parentFile, "${target.name}$PARTIAL_SUFFIX")
            try {
                if (partial.length() > download.sizeBytes) partial.delete()
                if (partial.length() < download.sizeBytes) fetch(download, partial, onProgress)
                publish(download, partial, target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                DownloadResult.Failed(e)
            }
        }

    private suspend fun fetch(
        download: ModelDownload,
        partial: File,
        onProgress: (Long) -> Unit,
    ) {
        var written = partial.length()
        source.open(download.url, written).use { body ->
            when (body.status) {
                HttpURLConnection.HTTP_PARTIAL -> Unit
                // The server ignored the range and is sending the whole file, so start over.
                HttpURLConnection.HTTP_OK -> written = 0
                HTTP_RANGE_NOT_SATISFIABLE -> {
                    // The server won't serve from this offset: what we kept can't be continued.
                    partial.delete()
                    throw IOException("HTTP $HTTP_RANGE_NOT_SATISFIABLE")
                }
                else -> throw IOException("HTTP ${body.status}")
            }
            FileOutputStream(partial, written > 0).use { out ->
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = body.stream.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    written += read
                    onProgress(written)
                }
            }
        }
    }

    private fun publish(
        download: ModelDownload,
        partial: File,
        target: File,
    ): DownloadResult {
        if (partial.length() < download.sizeBytes) {
            // The connection ended early without an error. Keep the bytes and let a retry resume.
            return DownloadResult.Failed(IOException("Stream ended at ${partial.length()} bytes"))
        }
        if (partial.length() > download.sizeBytes || !hash(partial).equals(download.sha256, ignoreCase = true)) {
            partial.delete()
            return DownloadResult.HashMismatch
        }
        target.delete()
        return if (partial.renameTo(target)) {
            DownloadResult.Verified
        } else {
            DownloadResult.Failed(IOException("Could not move the verified file into place"))
        }
    }

    private companion object {
        const val PARTIAL_SUFFIX = ".download"
        const val BUFFER_BYTES = 1 shl 20
        const val HTTP_RANGE_NOT_SATISFIABLE = 416
    }
}
