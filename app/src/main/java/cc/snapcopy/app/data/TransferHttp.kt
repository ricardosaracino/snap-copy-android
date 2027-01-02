package cc.snapcopy.app.data

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal class InvalidTransferException(cause: Throwable? = null) :
  IOException("This transfer has an invalid file list.", cause)

internal class TransferUnavailable : IOException("File is no longer available.")

internal fun accessEnded(status: Int) = when (status) {
  401, 403, 404, 410 -> true
  else -> false
}

internal val apiBase = "https://snapcopy.cc/api/v2/".toHttpUrl()

internal val transferHttp = OkHttpClient.Builder()
  .followRedirects(followRedirects = false)
  .readTimeout(30, TimeUnit.SECONDS)
  .build()

internal fun JSONObject.body() = toString().toRequestBody("application/json".toMediaType())

internal fun Response.json(maxBytes: Long = 16_384): JSONObject {
  val source = body.source()
  if (source.request(maxBytes + 1)) throw InvalidTransferException()
  return JSONObject(source.readUtf8())
}

// Read and close the response on OkHttp's thread, even if the caller has already left.
internal suspend fun <T> Call.awaitResponse(read: (Response) -> T): T =
  suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {

      override fun onFailure(call: Call, e: IOException) {
        continuation.resumeWithException(e)
      }

      override fun onResponse(call: Call, response: Response) {
        continuation.resumeWith(runCatching { response.use(read) })
      }
    })
  }
