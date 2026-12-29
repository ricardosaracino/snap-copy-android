package cc.snapcopy.app.data

import okhttp3.HttpUrl
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.time.Instant

class StandardApi(
  writer: OriginalWriter,
  base: HttpUrl = apiBase,
  now: () -> Instant = Instant::now,
) : TransferApi(writer, base, now = now) {

  override fun entry(
    id: String,
    uuid: String,
    file: JSONObject,
    expiresAt: Instant?,
  ) = TransferFile(
    uuid,
    (file.opt("filename") as? String)?.takeIf { it.isNotBlank() } ?: "download",
    file.optLong("size", -1).takeIf { it >= 0 },
    previewUrl(id, uuid, file),
    expiresAt,
  )

  override fun original(
    id: String,
    file: TransferFile,
    response: Response,
    requests: TransferRequests,
  ): Original {
    val length = response.body.contentLength().takeIf { it >= 0 }
    if (length != null && file.size != null && length != file.size) {
      throw IOException("The download size differs from the file list. Try again.")
    }

    val name = outputFilename(response.header("Content-Disposition"), file.filename)
    return Original(name, length ?: file.size, response.body.byteStream())
  }

  private fun previewUrl(id: String, uuid: String, file: JSONObject): String? {
    val large = file.opt("thumbnailLargeUrl") as? String
    val path = large ?: file.opt("thumbnailUrl") as? String ?: return null
    if (path.isBlank() || path.startsWith("//")) return null

    val expected = base.newBuilder().addPathSegment("thumbnail")
    if (large != null) expected.addPathSegment("large")
    val url = expected.addPathSegment(id).addPathSegment(uuid).build()
    val relative = if (path.startsWith(base.encodedPath)) path else path.removePrefix("/")
    // Accept only this origin, API version, transfer and file. Never load an arbitrary URL.
    return url.toString().takeIf { base.resolve(relative) == url }
  }
}
