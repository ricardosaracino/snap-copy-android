package cc.snapcopy.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit

internal class InvalidTransferException(cause: Throwable? = null) :
  IOException("This transfer has an invalid file list.", cause)

internal class TransferUnavailable : IOException("File is no longer available.")

internal fun fileUuid(value: Any?): String =
  (value as? String)?.takeIf(canonicalUuidV4::matches) ?: throw InvalidTransferException()

interface Transfers {

  suspend fun list(id: String, requests: TransferRequests): List<TransferFile>

  suspend fun save(
    id: String,
    file: TransferFile,
    destination: Destination,
    requests: TransferRequests,
    progress: (bytes: Long) -> Unit,
  )
}

fun interface OriginalWriter {

  fun write(
    destination: Destination,
    name: String,
    source: InputStream,
    length: Long?,
    requests: TransferRequests,
    progress: (bytes: Long) -> Unit,
  )
}

internal val apiBase = "https://snapcopy.cc/api/v2/".toHttpUrl()

internal val transferHttp = OkHttpClient.Builder()
  .followRedirects(followRedirects = false)
  .readTimeout(30, TimeUnit.SECONDS)
  .build()

/** Both modes use the same HTTP, cancellation, progress and destination handling. */
abstract class TransferApi(
  private val writer: OriginalWriter,
  protected val base: HttpUrl,
  private val calls: Call.Factory = transferHttp,
  private val now: () -> Instant = Instant::now,
) : Transfers {

  protected class Original(val name: String, val length: Long?, val input: InputStream)

  protected abstract fun entry(
    id: String,
    uuid: String,
    file: JSONObject,
    expiresAt: Instant?,
  ): TransferFile

  protected abstract fun original(
    id: String,
    file: TransferFile,
    response: Response,
    requests: TransferRequests,
  ): Original

  protected open fun checkAccess(id: String) = Unit

  protected open fun received(response: Response) = Unit

  protected open fun listed(files: List<TransferFile>) = Unit

  protected fun <T> get(
    requests: TransferRequests,
    route: String,
    id: String,
    uuid: String? = null,
    read: (Response) -> T,
  ): T {
    require(id.isTransferIdentifier())

    val url = base.newBuilder().addPathSegment(route).addPathSegment(id)
    if (uuid != null) url.addPathSegment(fileUuid(uuid))

    val request = Request.Builder().url(url.build()).build()
    return requests.execute(calls.newCall(request)) { response ->
      received(response)
      read(response)
    }
  }

  private fun JSONObject.expiry(): Instant? {
    val value = opt("expiresAt") as? String ?: return null

    return try {
      Instant.parse(value)
    } catch (_: DateTimeParseException) {
      null
    }
  }

  final override suspend fun list(id: String, requests: TransferRequests) =
    withContext(Dispatchers.IO) {
      checkAccess(id)
      get(requests, "download", id) { response ->
        try {
          val files = JSONObject(response.body.string()).getJSONArray("files")
          val seen = HashSet<String>(files.length())

          List(files.length()) { index ->
            requests.checkActive()
            val file = files.getJSONObject(index)
            val uuid = fileUuid(file.opt("uuid"))
            if (!seen.add(uuid)) throw InvalidTransferException()

            entry(id, uuid, file, file.expiry())
          }.also {
            requests.checkActive()
            listed(it)
          }
        } catch (error: JSONException) {
          throw InvalidTransferException(error)
        }
      }
    }

  final override suspend fun save(
    id: String,
    file: TransferFile,
    destination: Destination,
    requests: TransferRequests,
    progress: (bytes: Long) -> Unit,
  ) = withContext(Dispatchers.IO) {
    checkAccess(id)
    val uuid = file.uuid ?: throw InvalidTransferException()
    if (file.isExpired(now())) throw TransferUnavailable()
    get(requests, "download", id, uuid) { response ->
      // The file may have expired while waiting for the response headers.
      if (file.isExpired(now())) throw TransferUnavailable()
      val content = original(id, file, response, requests)
      content.input.use { input ->
        writer.write(destination, content.name, input, content.length, requests, progress)
      }
    }
  }
}
