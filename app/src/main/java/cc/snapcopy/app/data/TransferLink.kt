package cc.snapcopy.app.data

import java.net.URI

// Keep private fragments out of generated toString(), saved state and download requests.
class WriteGrant internal constructor(internal val token: String)

data class TransferLink(
  val id: String,
  val secure: Boolean = false,
  val grant: WriteGrant? = null,
) {

  internal val mode get() = if (secure) "secure" else "standard"
}

internal val canonicalUuidV4 =
  Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
internal val grantPattern = Regex("[A-Za-z0-9_-]{43}")

private fun uploadLink(id: String, secure: Boolean, token: String): TransferLink? {
  val normalized = id.lowercase()
  if (!canonicalUuidV4.matches(normalized) || !grantPattern.matches(token)) return null
  return TransferLink(normalized, secure, WriteGrant(token))
}

internal fun String.isUploadPath(): Boolean = startsWith("/send/") || startsWith("/secure/send/")

fun transferLink(link: String?): TransferLink? {
  val uri = link?.let { runCatching { URI(it) }.getOrNull() } ?: return null

  if (
    !uri.scheme.equals("https", ignoreCase = true) ||
    !uri.host.equals("snapcopy.cc", ignoreCase = true) ||
    uri.rawUserInfo != null ||
    (uri.port != -1 && uri.port != 443)
  ) {
    return null
  }

  val path = uri.rawPath ?: return null
  if (path.isUploadPath()) {
    if (uri.rawQuery != null) return null
    val token = uri.rawFragment ?: return null
    return uploadLink(path.substringAfter("/send/"), path.startsWith("/secure/"), token)
  }
  val secure = path.startsWith("/secure/download/")
  val prefix = if (secure) "/secure/download/" else "/download/"

  if (!path.startsWith(prefix)) return null
  val id = path.substring(prefix.length).lowercase()
  return id.takeIf(canonicalUuidV4::matches)?.let { TransferLink(it, secure) }
}
