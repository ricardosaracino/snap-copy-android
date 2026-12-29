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

/** One owner per list request or sequential batch. Cancel closes a blocked network read. */
class TransferRequests {

  @Volatile
  private var cancelled = false

  private var active: Call? = null

  // A sequential batch only needs one directory listing, even for repeated filenames.
  private class Directory(val tree: String, val names: FileNames)

  private var directory: Directory? = null

  internal fun folderNames(tree: String, load: () -> MutableSet<String>): FileNames {
    val cached = directory
    if (cached?.tree == tree) return cached.names
    val names = FileNames(load())
    directory = Directory(tree, names)
    return names
  }

  internal fun invalidateFolderNames() {
    directory = null
  }

  @Synchronized
  fun cancel() {
    cancelled = true
    active?.cancel()
  }

  fun checkActive() {
    if (cancelled) {
      throw CancellationException("Transfer cancelled")
    }
  }

  fun <T> execute(call: Call, read: (Response) -> T): T {
    synchronized(this) {
      checkActive()
      active = call
    }

    return try {
      call.execute().use { response ->
        checkActive()

        if (response.code == 404 || response.code == 410) {
          throw TransferUnavailable()
        }
        if (response.code != 200) {
          throw IOException("Server returned HTTP ${response.code}.")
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
) : Transfers {

  protected class Original(val name: String, val length: Long?, val input: InputStream)

  protected abstract fun entry(
    id: String,
    slug: String,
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

  protected fun <T> get(
    requests: TransferRequests,
    route: String,
    id: String,
    slug: String? = null,
    read: (Response) -> T,
  ): T {
    require(id.isTransferIdentifier())

    val url = base.newBuilder().addPathSegment(route).addPathSegment(id)
    if (slug != null) {
      require(slug.isTransferIdentifier())
      url.addPathSegment(slug)
    }

    val request = Request.Builder().url(url.build()).build()
    return requests.execute(transferHttp.newCall(request)) { response ->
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
          val slugs = HashSet<String>(files.length())

          List(files.length()) { index ->
            requests.checkActive()
            val file = files.getJSONObject(index)
            val slug = file.opt("slug") as? String

            if (slug == null || !slug.isTransferIdentifier() || !slugs.add(slug)) {
              throw InvalidTransferException()
            }

            entry(id, slug, file, file.expiry())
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
    get(requests, "download", id, file.slug) { response ->
      val content = original(id, file, response, requests)
      content.input.use { input ->
        writer.write(destination, content.name, input, content.length, requests, progress)
      }
    }
  }
}
