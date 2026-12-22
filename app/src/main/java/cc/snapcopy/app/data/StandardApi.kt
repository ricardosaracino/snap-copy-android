package cc.snapcopy.app.data

import okhttp3.HttpUrl
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.time.Instant

class StandardApi(writer: OriginalWriter, base: HttpUrl = apiBase) : TransferApi(writer, base) {

  override fun entry(
    id: String,
    slug: String,
    file: JSONObject,
    expiresAt: Instant?,
  ) = TransferFile(
    slug,
    (file.opt("filename") as? String)?.takeIf { it.isNotBlank() } ?: "download",
    file.optLong("size", -1).takeIf { it >= 0 },
    previewUrl(file.opt("thumbnailLargeUrl") as? String),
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
}
