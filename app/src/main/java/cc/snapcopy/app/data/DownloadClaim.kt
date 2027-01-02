package cc.snapcopy.app.data

import kotlinx.coroutines.delay
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val claimHeader = "X-Snap-Copy-Claim"

internal class DeliveryChanged : IOException("The sharing settings changed. Review the file again.")

/** One in-memory lease for one original. Never attach it to previews, URLs or other revisions. */
internal class DownloadClaim(
  base: HttpUrl,
  id: String,
  uuid: String,
  private val calls: Call.Factory,
) {

  private val url = base.newBuilder().addPathSegment("transfer").addPathSegment(id)
    .addPathSegment("claim").addPathSegment(uuid).build()
  private var token: String? = null

  fun capture(response: Response, file: TransferFile) {
    token = response.headers(claimHeader).singleOrNull()?.takeIf(grantPattern::matches)
    if (!response.isSuccessful) return
    val flags = response.headers("X-Snap-Copy-Burn")
    if (token == null || flags != if (file.burn) listOf("1") else emptyList()) {
      throw DeliveryChanged()
    }
  }

  private fun call(request: Request): Call = calls.newCall(request).apply {
    timeout().timeout(5, TimeUnit.SECONDS)
  }

  fun release() {
    val claim = token ?: return
    val request = Request.Builder().url(url).header(claimHeader, claim).delete().build()
    try {
      call(request).execute().close()
    } catch (_: IOException) {
      // Best effort. Preserve the original storage, verification or cancellation failure.
    }
  }

  suspend fun confirm(burn: Boolean, active: () -> Boolean): Boolean {
    val claim = token ?: return false
    val request = Request.Builder()
      .url(url.newBuilder().addPathSegment("confirm").build())
      .header(claimHeader, claim)
      .post(ByteArray(0).toRequestBody())
      .build()

    for (attempt in 0..3) {
      if (attempt > 0) delay(250L shl (attempt - 1))
      if (!active()) return false
      try {
        call(request).execute().use { response ->
          if (response.code == 200) {
            val source = response.body.source()
            if (source.request(4097)) return false
            return JSONObject(source.readUtf8()).opt("burned") == burn
          }
          if (response.code == 400 || accessEnded(response.code)) return false
        }
      } catch (_: IOException) {
        // A lost response can mean the server committed. Retry only this confirmation.
      } catch (_: JSONException) {
        return false
      }
    }
    return false
  }
}
