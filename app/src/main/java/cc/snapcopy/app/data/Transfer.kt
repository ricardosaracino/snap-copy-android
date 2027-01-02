package cc.snapcopy.app.data

import java.net.URI
import java.time.Instant

data class TransferFile(
  val uuid: String?,
  val filename: String,
  val size: Long?,
  val thumbnailUrl: String?,
  val expiresAt: Instant? = null,
  private val localKey: String? = null,
  internal val encryptedName: String? = null,
  val burn: Boolean = false,
  val securePreview: (suspend (TransferRequests) -> ByteArray)? = null,
) {

  init {
    require((uuid == null) != (localKey == null))
  }

  // An outgoing row keeps its local identity even after the server acknowledges the upload.
  val key get() = uuid ?: requireNotNull(localKey)

  override fun toString() = "TransferFile(size=$size, expiresAt=$expiresAt)"
}

internal fun TransferFile.isExpired(now: Instant): Boolean = expiresAt?.let { it <= now } == true

internal fun String.isTransferIdentifier(): Boolean =
  isNotBlank() && this != "." && this != ".." && none { it.isISOControl() }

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
private val secureId = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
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

  if (!path.startsWith(prefix) || path.indexOf('/', prefix.length) >= 0) {
    return null
  }

  val id = uri.path.substring(prefix.length)
  if (secure) {
    return id.lowercase().takeIf(secureId::matches)?.let { TransferLink(it, secure = true) }
  }

  return id.takeIf { it.isTransferIdentifier() }?.let { TransferLink(it) }
}

sealed interface Destination {

  data object Downloads : Destination

  data class Folder(val uri: String) : Destination
}

enum class CleanupAccess {

  FOLDER,
  ALL_FILES,
}

interface FolderAccess {

  val current: Destination?

  val cleanupDestination: Destination?
    get() = current

  fun requiredCleanupAccess(destination: Destination): CleanupAccess? = null

  suspend fun grantCleanupFolder(destination: Destination, uri: String)

  val deduplicator: Deduplicator

  suspend fun writable(destination: Destination): Boolean

  suspend fun remember(uri: String): Destination.Folder

  suspend fun rememberDownloads()
}
