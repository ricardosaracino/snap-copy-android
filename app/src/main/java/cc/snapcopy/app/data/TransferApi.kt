package cc.snapcopy.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.format.DateTimeParseException

internal class InvalidTransferException(cause: Throwable? = null) :
  IOException("This transfer has an invalid file list.", cause)

internal class TransferUnavailable : IOException("File is no longer available.")

internal fun fileUuid(value: Any?): String =
  (value as? String)?.takeIf(canonicalUuidV4::matches) ?: throw InvalidTransferException()

enum class SaveOutcome {

  SAVED,
  BURNED,
  UNCONFIRMED,
}

interface Transfers {

  suspend fun list(id: String, requests: TransferRequests): List<TransferFile>

  suspend fun save(
    id: String,
    file: TransferFile,
    destination: Destination,
    requests: TransferRequests,
    progress: (bytes: Long) -> Unit,
  ): SaveOutcome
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

  protected open fun consumed(file: TransferFile) = Unit

  protected open fun listed(files: List<TransferFile>) = Unit

  protected fun <T> get(
    requests: TransferRequests,
    route: String,
    id: String,
    uuid: String? = null,
    headers: (Response) -> Unit = {},
    read: (Response) -> T,
  ): T {
    require(id.isTransferIdentifier())

    val url = base.newBuilder().addPathSegment(route).addPathSegment(id)
    if (uuid != null) url.addPathSegment(fileUuid(uuid))

    val request = Request.Builder().url(url.build()).build()
    return requests.execute(calls.newCall(request), headers) { response ->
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
          val listing = JSONObject(response.body.string())
          val files = listing.getJSONArray("files")
          val seen = HashSet<String>(files.length())

          List(files.length()) { index ->
            requests.checkActive()
            val file = files.getJSONObject(index)
            val uuid = fileUuid(file.opt("uuid"))
            if (!seen.add(uuid)) throw InvalidTransferException()

            val burn = file.opt("burn") as? Boolean ?: throw InvalidTransferException()
            val item = entry(id, uuid, file, file.expiry())
            if (item.size == null || item.expiresAt == null) {
              throw InvalidTransferException()
            }
            item.copy(burn = burn)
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
    val claim = DownloadClaim(base, id, fileUuid(uuid), calls)
    var saved = false
    try {
      get(requests, "download", id, uuid, headers = { claim.capture(it, file) }) { response ->
        if (file.isExpired(now())) throw TransferUnavailable()
        val content = original(id, file, response, requests)
        content.input.use { input ->
          // AndroidStorage checks EOF and length, closes the output and publishes MediaStore.
          writer.write(destination, content.name, input, content.length, requests, progress)
          saved = true
        }
      }
    } finally {
      if (!saved) claim.release()
    }

    // Once published, cancellation can stop the next save but must never undo this one.
    requests.confirming(file)
    val confirmed = withContext(NonCancellable) {
      claim.confirm(file.burn) { !file.isExpired(now()) }
    }
    when {
      !confirmed -> SaveOutcome.UNCONFIRMED
      file.burn -> {
        consumed(file)
        SaveOutcome.BURNED
      }
      else -> SaveOutcome.SAVED
    }
  }
}
