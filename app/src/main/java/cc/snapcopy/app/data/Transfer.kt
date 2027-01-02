package cc.snapcopy.app.data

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
