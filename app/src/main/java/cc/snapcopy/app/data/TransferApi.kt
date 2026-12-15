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
  private var directory: Pair<String, MutableSet<String>>? = null

  internal fun folderNames(tree: String, load: () -> MutableSet<String>): MutableSet<String> {

    directory?.let {

      if (it.first == tree) {
        return it.second
      }
    }

    return load().also { directory = tree to it }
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

        if (response.code != 200) {
          throw IOException(
            if (response.code == 404) {
              "File is no longer available."
            } else {
              "Server returned HTTP ${response.code}."
            },
          )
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

class TransferApi(
  private val writer: OriginalWriter,
  private val base: HttpUrl = "https://snapcopy.cc/api/".toHttpUrl(),
) : Transfers {

  private companion object {

    val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
  }

  private fun downloadUrl(id: String): HttpUrl.Builder {

    require(id.isTransferKey())

    return base.newBuilder().addPathSegment("download").addPathSegment(id)
  }

  private fun previewUrl(path: String?): String? {

    if (path.isNullOrBlank() || path.startsWith("//")) {
      return null
    }

    val url =
      base.resolve(
        if (path.startsWith(base.encodedPath)) {
          path
        } else {
          path.removePrefix("/")
        },
      ) ?: return null

    return url
      .takeIf {

        (it.scheme == base.scheme) &&
          (it.host == base.host) &&
          (it.port == base.port) &&
          it.username.isEmpty() &&
          it.password.isEmpty() &&
          it.encodedPath.startsWith(base.encodedPath)
      }
      ?.toString()
  }

  private fun JSONObject.timestamp(field: String): Instant? {

    val value = opt(field) as? String ?: return null

    return try {

      Instant.parse(value)

    } catch (_: DateTimeParseException) {

      null
    }
  }

  override suspend fun list(id: String, requests: TransferRequests) =
    withContext(Dispatchers.IO) {

      val request = Request.Builder().url(downloadUrl(id).build()).build()

      requests.execute(http.newCall(request)) { response ->

        try {

          val files = JSONObject(response.body.string()).getJSONArray("files")

          val keys = HashSet<String>(files.length())

          List(files.length()) { index ->

            requests.checkActive()

            val file = files.getJSONObject(index)

            val key = file.opt("encFilename") as? String

            if (key == null || !key.isTransferKey() || !keys.add(key)) {
              throw InvalidTransferException()
            }

            TransferFile(
              key,
              (file.opt("filename") as? String)?.takeIf { it.isNotBlank() } ?: "download",
              file.optLong("size", -1).takeIf { it >= 0 },
              previewUrl(file.opt("thumbnailLargeUrl") as? String),
              expiresAt = file.timestamp("expiresAt"),
            )
          }

        } catch (error: JSONException) {

          throw InvalidTransferException(error)
        }
      }
    }

  override suspend fun save(
    id: String,
    file: TransferFile,
    destination: Destination,
    requests: TransferRequests,
    progress: (bytes: Long) -> Unit,
  ) =
    withContext(Dispatchers.IO) {

      require(file.encFilename.isTransferKey())

      val request =
        Request.Builder().url(downloadUrl(id).addPathSegment(file.encFilename).build()).build()

      requests.execute(http.newCall(request)) { response ->

        val name = outputFilename(response.header("Content-Disposition"), file.filename)

        val length = response.body.contentLength().takeIf { it >= 0 }

        if (length != null && file.size != null && length != file.size) {
          throw IOException("The download size differs from the file list. Try again.")
        }

        writer.write(
          destination,
          name,
          response.body.byteStream(),
          length ?: file.size,
          requests,
          progress,
        )
      }
    }
}
