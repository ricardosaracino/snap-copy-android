package cc.snapcopy.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

interface Transfers {
    suspend fun list(id: String, requests: TransferRequests): List<TransferFile>
    suspend fun save(
        id: String,
        file: TransferFile,
        destination: Destination,
        requests: TransferRequests,
        progress: (bytes: Long, length: Long?) -> Unit,
    )
}

/** One owner per list request or sequential batch. Cancel closes a blocked network read. */
class TransferRequests {
    @Volatile private var cancelled = false
    private var active: Call? = null

    @Synchronized fun cancel() {
        cancelled = true
        active?.cancel()
    }

    fun checkActive() {
        if (cancelled) throw CancellationException("Transfer cancelled")
    }

    fun <T> execute(call: Call, read: (Response) -> T): T {
        synchronized(this) {
            checkActive()
            active = call
        }
        return try {
            call.execute().use { response ->
                checkActive()
                if (!response.isSuccessful) {
                    throw IOException(if (response.code == 404) "File is no longer available." else "Server returned HTTP ${response.code}.")
                }
                read(response)
            }
        } catch (error: IOException) {
            checkActive()
            throw error
        } finally {
            synchronized(this) { active = null }
        }
    }
}

fun interface OriginalWriter {
    fun write(
        destination: Destination,
        name: String,
        source: InputStream,
        length: Long?,
        requests: TransferRequests,
        progress: (Long, Long?) -> Unit,
    )
}

class TransferApi(
    private val writer: OriginalWriter,
    private val base: HttpUrl = "https://snapcopy.cc/api/".toHttpUrl(),
    private val http: OkHttpClient = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build(),
) : Transfers {
    private fun downloadUrl(id: String) = base.newBuilder().addPathSegment("download").addPathSegment(id)

    private fun previewUrl(path: String?): String? {
        if (path.isNullOrBlank() || path.startsWith("//")) return null
        val url = base.resolve(if (path.startsWith(base.encodedPath)) path else path.removePrefix("/")) ?: return null
        return url.takeIf {
            (it.scheme == base.scheme) && (it.host == base.host) && (it.port == base.port) &&
                it.encodedPath.startsWith(base.encodedPath)
        }?.toString()
    }

    override suspend fun list(id: String, requests: TransferRequests) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(downloadUrl(id).build()).build()
        requests.execute(http.newCall(request)) { response ->
            val files = JSONObject(response.body.string()).getJSONArray("files")
            List(files.length()) { index ->
                val file = files.getJSONObject(index)
                TransferFile(
                    file.getString("encFilename"), file.getString("filename"),
                    file.optLong("size", -1).takeIf { it >= 0 },
                    previewUrl(file.opt("thumbnailLargeUrl") as? String),
                )
            }
        }
    }

    override suspend fun save(
        id: String,
        file: TransferFile,
        destination: Destination,
        requests: TransferRequests,
        progress: (Long, Long?) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(downloadUrl(id).addPathSegment(file.encFilename).build()).build()
        requests.execute(http.newCall(request)) { response ->
            val name = outputFilename(response.header("Content-Disposition"), file.filename)
            val length = response.body.contentLength().takeIf { it >= 0 }
            writer.write(destination, name, response.body.byteStream(), length, requests, progress)
        }
    }
}
