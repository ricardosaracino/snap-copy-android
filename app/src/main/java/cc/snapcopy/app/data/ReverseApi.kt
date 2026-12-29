package cc.snapcopy.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal class ReverseError(
  val status: Int,
  val reason: String,
) : IOException("Server returned HTTP $status.") {

  val ended get() = when (status) {
    401, 403, 404, 410 -> true
    else -> false
  }
}

private fun JSONObject.body() = toString().toRequestBody("application/json".toMediaType())

private val reverseHttp = transferHttp.newBuilder()
  .retryOnConnectionFailure(false)
  .build()

internal class ReverseApi(
  private val base: HttpUrl = apiBase,
  private val calls: Call.Factory = reverseHttp,
) {

  private fun request(route: String, link: TransferLink): Request.Builder {
    val url = base.newBuilder().addPathSegments(route).addPathSegment(link.id)
    if (route == "receive") url.addQueryParameter("mode", link.mode)
    return Request.Builder().url(url.build())
      .header("Authorization", "Bearer ${requireNotNull(link.grant).token}")
  }

  private suspend fun <T> Request.Builder.execute(
    vararg accepted: Int,
    read: (Response) -> T,
  ): T = suspendCancellableCoroutine { continuation ->
    val call = calls.newCall(build())
    if (call.request().body !is MultipartBody) call.timeout().timeout(15, TimeUnit.SECONDS)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {

      override fun onFailure(call: Call, e: IOException) {
        continuation.resumeWithException(e)
      }

      override fun onResponse(call: Call, response: Response) {
        continuation.resumeWith(runCatching {
          response.use {
            if (it.code !in accepted) {
              val code = runCatching { it.json().optString("code") }.getOrDefault("")
              throw ReverseError(it.code, code)
            }
            read(it)
          }
        })
      }
    })
  }

  private fun Response.json(): JSONObject {
    val source = body.source()
    if (source.request(16_385)) throw InvalidTransferException()
    return JSONObject(source.readUtf8())
  }

  // Only the computer creates the transfer. The phone checks its existing write deadline.
  suspend fun check(link: TransferLink): Instant =
    request("receive", link).execute(200) {
      val json = it.json()
      if (json.opt("readable") !is Boolean) throw InvalidTransferException()
      val server = Instant.parse(json.getString("serverTime"))
      val remaining = Duration.between(server, Instant.parse(json.getString("expiresAt")))
      if (remaining.isNegative || remaining.isZero) throw TransferUnavailable()
      Instant.now().plus(remaining)
    }

  suspend fun publish(link: TransferLink, manifest: JSONObject) {
    require(link.secure)
    request("secure/manifest", link).put(manifest.body()).execute(201, 204) {}
  }

  suspend fun upload(
    link: TransferLink,
    file: UploadFile,
    keys: SecureKeys?,
    progress: (Long) -> Unit,
  ) {
    require(link.secure == (keys != null))
    val route = if (link.secure) "secure/upload" else "upload"
    val multipart = withContext(Dispatchers.IO) { file.multipart(keys, progress) }
    request(route, link).post(multipart).execute(200) {
      val json = it.json()
      fileUuid(json.opt("uuid"))
      if (link.secure && json.encryptedFilename() != requireNotNull(file.encryptedName)) {
        throw InvalidTransferException()
      }
    }
  }
}
