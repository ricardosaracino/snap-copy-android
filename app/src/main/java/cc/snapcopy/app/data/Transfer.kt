package cc.snapcopy.app.data

import java.net.URI
import java.net.URLDecoder
import java.time.Instant

data class TransferFile(
  val slug: String,
  val filename: String,
  val size: Long?,
  val thumbnailUrl: String?,
  val expiresAt: Instant? = null,
  val securePreview: (suspend (TransferRequests) -> ByteArray)? = null,
)

internal fun TransferFile.isExpired(now: Instant): Boolean = expiresAt?.let { it <= now } == true

internal fun String.isTransferKey(): Boolean =
  isNotBlank() && this != "." && this != ".." && none { it.isISOControl() }

data class TransferLink(val id: String, val secure: Boolean = false)

private val secureId = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")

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
  val secure = path.startsWith("/secure/download/")
  val prefix = if (secure) "/secure/download/" else "/download/"

  if (!path.startsWith(prefix) || path.indexOf('/', prefix.length) >= 0) {
    return null
  }

  val id = uri.path.substring(prefix.length)
  if (secure) {
    return id.lowercase().takeIf(secureId::matches)?.let { TransferLink(it, secure = true) }
  }

  return id.takeIf { it.isTransferKey() }?.let { TransferLink(it) }
}

private val attachmentParameter =
  Regex(
    """(?:^|;)\s*(filename\*?)\s*=\s*(?:"((?:\\.|[^"\\]++)*+)"|([^;]*))""",
    RegexOption.IGNORE_CASE,
  )

private val quotedEscape = Regex("""\\(["\\])""")

private val controlCharacter = Regex("""\p{Cc}""")

fun outputFilename(disposition: String?, listedName: String): String {

  val names =
    attachmentParameter.findAll(disposition.orEmpty()).associate { match ->

      val value = match.groups[2]?.value?.replace(quotedEscape, "$1") ?: match.groupValues[3].trim()

      match.groupValues[1].lowercase() to value
    }

  val extended =
    names["filename*"]
      ?.split('\'', limit = 3)
      ?.takeIf {

        (it.size == 3) && it[0].equals("UTF-8", ignoreCase = true)
      }
      ?.let { runCatching { URLDecoder.decode(it[2].replace("+", "%2B"), "UTF-8") }.getOrNull() }

  return sequenceOf(extended, names["filename"], listedName)
    .filterNotNull()
    .map { it.substringAfterLast('/').substringAfterLast('\\').replace(controlCharacter, "_") }
    .firstOrNull { it.isNotBlank() && (it != ".") && (it != "..") } ?: "download"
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
