package cc.snapcopy.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

internal class ReverseError(
  val status: Int,
  val reason: String,
) : IOException("Server returned HTTP $status.") {

  val ended get() = when (status) {
    401, 403, 404, 410 -> true
    else -> false
  }
}

private val reverseHttp = transferHttp.newBuilder()
  .retryOnConnectionFailure(false)
  .build()

// Keep the bearer out of UI state, logs and saved instance state.
internal class ReceiveAccess(val deadline: Instant, val receiptToken: String)

internal data class Delivery(
  val burn: Boolean,
  val transferred: Boolean = false,
  val available: Boolean = true,
)

internal class ReverseApi(
  private val base: HttpUrl = apiBase,
  private val calls: Call.Factory = reverseHttp,
) {

  private fun request(
    route: String,
    link: TransferLink,
    action: String? = null,
    token: String = requireNotNull(link.grant).token,
  ): Request.Builder {
    val url = base.newBuilder()
    if (link.secure && route != "receive") url.addPathSegment("secure")
    url.addPathSegment(route).addPathSegment(link.id)
    if (action != null) url.addPathSegment(action)
    if (route == "receive") url.addQueryParameter("mode", link.mode)
    return Request.Builder().url(url.build()).header("Authorization", "Bearer $token")
  }

  private suspend fun <T> Request.Builder.execute(
    vararg accepted: Int,
    read: (Response) -> T,
  ): T {
    val call = calls.newCall(build())
    if (call.request().body !is MultipartBody) call.timeout().timeout(15, TimeUnit.SECONDS)
    return call.awaitResponse { response ->
      if (response.code !in accepted) {
        val code = runCatching { response.json().optString("code") }.getOrDefault("")
        throw ReverseError(response.code, code)
      }
      read(response)
    }
  }

  // Only the computer creates the transfer. The phone checks its existing write deadline.
  suspend fun check(link: TransferLink): ReceiveAccess =
    request("receive", link).execute(200) {
      val json = it.json()
      if (json.opt("readable") !is Boolean) throw InvalidTransferException()
      val server = Instant.parse(json.getString("serverTime"))
      val remaining = Duration.between(server, Instant.parse(json.getString("expiresAt")))
      if (remaining.isNegative || remaining.isZero) throw TransferUnavailable()
      val token = json.opt("receiptToken") as? String ?: throw InvalidTransferException()
      if (!grantPattern.matches(token) || token == link.grant?.token) {
        throw InvalidTransferException()
      }
      ReceiveAccess(Instant.now().plus(remaining), token)
    }

  suspend fun burn(link: TransferLink, uuids: List<String>, enabled: Boolean) {
    require(uuids.isNotEmpty())
    val body = JSONObject().put("fileUuids", JSONArray(uuids)).put("enabled", enabled)
    request("transfer", link, "burn").put(body.body()).execute(204) {}
  }

  suspend fun status(link: TransferLink, token: String): Map<String, Delivery> =
    request("transfer", link, "status", token).execute(200) { response ->
      val data = response.json(maxBytes = 16 * 1024 * 1024)
      Instant.parse(data.getString("expiresAt"))
      val files = data.getJSONArray("files")
      val receipts = data.getJSONArray("receipts")
      val rows = mutableMapOf<String, Delivery>()
      repeat(files.length()) { index ->
        val file = files.getJSONObject(index)
        val uuid = fileUuid(file.opt("uuid"))
        val burn = file.opt("burn") as? Boolean ?: throw InvalidTransferException()
        if (rows.put(uuid, Delivery(burn)) != null) throw InvalidTransferException()
      }
      repeat(receipts.length()) { index ->
        val receipt = receipts.getJSONObject(index)
        val uuid = fileUuid(receipt.opt("uuid"))
        val burned = receipt.opt("burned") as? Boolean ?: throw InvalidTransferException()
        Instant.parse(receipt.getString("savedAt"))
        val current = rows[uuid]
        if (current != null && (current.transferred || burned || current.burn)) {
          throw InvalidTransferException()
        }
        // A retained receipt can outlive a manually deleted file.
        rows[uuid] = Delivery(burned, transferred = true, available = current != null)
      }
      rows
    }

  suspend fun publish(link: TransferLink, manifest: JSONObject) {
    require(link.secure)
    request("manifest", link).put(manifest.body()).execute(201, 204) {}
  }

  suspend fun upload(
    link: TransferLink,
    file: UploadFile,
    keys: SecureKeys?,
    burn: Boolean = false,
    progress: (Long) -> Unit,
  ): String {
    require(link.secure == (keys != null))
    val multipart = withContext(Dispatchers.IO) { file.multipart(keys, progress) }
    val request = request("upload", link).post(multipart)
    if (burn) request.header("X-Snap-Copy-Burn", "1")
    return request.execute(200) {
      val json = it.json()
      if (json.opt("burn") != burn) throw InvalidTransferException()
      if (link.secure && json.encryptedFilename() != requireNotNull(file.encryptedName)) {
        throw InvalidTransferException()
      }
      fileUuid(json.opt("uuid"))
    }
  }
}
