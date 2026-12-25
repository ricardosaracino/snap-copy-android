package cc.snapcopy.app.data

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

class AndroidStorage(context: Context) : FolderAccess, OriginalWriter {

  private val resolver = context.contentResolver

  override val deduplicator = Deduplicator(AndroidDuplicateStorage(context))

  override val cleanupDestination: Destination?
    get() {
      val destination = current ?: return null
      if (destination is Destination.Folder) return destination

      // A folder grant for cleanup must not change how downloads are saved.
      val grant = resolver.persistedUriPermissions.firstOrNull {
        it.isReadPermission && it.isWritePermission && destination.matchesFolder(it.uri)
      }
      return grant?.let { Destination.Folder(it.uri.toString()) } ?: destination
    }

  override fun requiredCleanupAccess(destination: Destination): CleanupAccess? = when {
    destination is Destination.Folder -> null
    Build.VERSION.SDK_INT < 30 -> CleanupAccess.FOLDER
    Environment.isExternalStorageManager() -> null
    else -> CleanupAccess.ALL_FILES
  }

  override suspend fun grantCleanupFolder(destination: Destination, uri: String) =
    withContext(Dispatchers.IO) {
      val tree = uri.toUri()
      if (current != destination || !destination.matchesFolder(tree)) {
        throw IOException("Choose the current save folder to check for duplicates.")
      }
      resolver.takePersistableUriPermission(tree, grantFlags)
    }

  private val preferences = context.getSharedPreferences("destination", Context.MODE_PRIVATE)

  private val grantFlags =
    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

  override val current: Destination?
    get() =
      preferences.getString("tree", null)?.let { Destination.Folder(it) }
        ?: if (Build.VERSION.SDK_INT >= 29) Destination.Downloads else null

  override suspend fun writable(destination: Destination): Boolean =
    withContext(Dispatchers.IO) {

      when (destination) {
        Destination.Downloads -> Build.VERSION.SDK_INT >= 29

        is Destination.Folder ->
          runCatching { writableTree(destination.uri.toUri()) }.getOrDefault(defaultValue = false)
      }
    }

  private fun writableTree(tree: Uri): Boolean {

    if (resolver.persistedUriPermissions.none { (it.uri == tree) && it.isWritePermission }) {
      return false
    }

    return resolver.readColumn(root(tree), Document.COLUMN_FLAGS) { flags ->
      moveToFirst() && (getInt(flags) and Document.FLAG_DIR_SUPPORTS_CREATE != 0)
    } == true
  }

  private fun releaseGrant(tree: Uri) {

    try {

      resolver.releasePersistableUriPermission(tree, grantFlags)

    } catch (_: RuntimeException) {
      // The grant can already be revoked or its provider removed during cleanup.
    }
  }

  override suspend fun remember(uri: String): Destination.Folder =
    withContext(Dispatchers.IO) {

      val tree = uri.toUri()

      val previous = (cleanupDestination as? Destination.Folder)?.uri

      resolver.takePersistableUriPermission(tree, grantFlags)

      try {

        if (!writableTree(tree)) {
          throw IOException("Choose a folder that allows new files.")
        }

        saveLocation(uri, previous)

      } catch (error: Exception) {

        if (uri != previous) {
          releaseGrant(tree)
        }

        throw error
      }

      Destination.Folder(uri)
    }

  override suspend fun rememberDownloads() =
    withContext(Dispatchers.IO) {
      saveLocation(null, (cleanupDestination as? Destination.Folder)?.uri)
    }

  @Suppress("UseKtx")
  private fun saveLocation(uri: String?, previous: String?) {

    val editor = preferences.edit().putString("tree", uri)

    // Release the previous grant only after the new location is on disk.
    if (!editor.commit()) {
      throw IOException("Could not remember the selected folder.")
    }
    if ((previous != null) && (previous != uri)) {
      releaseGrant(previous.toUri())
    }
  }

  private fun createDocument(
    folder: Destination.Folder,
    name: String,
    mime: String,
    requests: TransferRequests,
  ): Uri {

    val tree = folder.uri.toUri()

    val names =
      requests.folderNames(folder.uri) {

        val children =
          DocumentsContract.buildChildDocumentsUriUsingTree(
            tree,
            DocumentsContract.getTreeDocumentId(tree),
          )

        resolver.readColumn(children, Document.COLUMN_DISPLAY_NAME) { column ->
          val existing = HashSet<String>()
          while (moveToNext()) {
            requests.checkActive()
            val existingName = getString(column)
              ?: throw IOException("Could not read a filename in the selected folder.")
            existing.add(existingName)
          }
          existing
        } ?: throw IOException("Could not read the selected folder.")
      }

    return names.create(name) { displayName ->
      requests.checkActive()
      DocumentsContract.createDocument(resolver, root(tree), mime, displayName)
        ?: throw IOException("Could not create a file in the selected folder.")
    }
  }

  override fun write(
    destination: Destination,
    name: String,
    source: InputStream,
    length: Long?,
    requests: TransferRequests,
    progress: (bytes: Long) -> Unit,
  ) {

    requests.checkActive()

    val mime =
      MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"

    val uri =
      when (destination) {
        is Destination.Folder -> createDocument(destination, name, mime, requests)
        Destination.Downloads -> {
          if (Build.VERSION.SDK_INT < 29) {
            throw IOException("Choose a folder before saving on this device.")
          }

          val values =
            ContentValues().apply {

              put(MediaStore.Downloads.DISPLAY_NAME, name)

              put(MediaStore.Downloads.MIME_TYPE, mime)

              put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/")

              put(MediaStore.Downloads.IS_PENDING, 1)
            }

          resolver.insert(
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            values,
          ) ?: throw IOException("Could not create a file in Downloads.")
        }
      }

    try {

      val output =
        resolver.openOutputStream(uri, "w") ?: throw IOException("Could not open the output file.")

      output.use {

        val buffer = ByteArray(64 * 1024)

        var bytes = 0L

        while (true) {
          requests.checkActive()

          val count = source.read(buffer)

          if (count == -1) {
            break
          }

          if (length != null && count > length - bytes) {
            throw IOException("The download exceeded the expected size.")
          }

          it.write(buffer, 0, count)
          bytes += count
          progress(bytes)
        }

        if ((length != null) && (bytes != length)) {
          throw IOException("The download ended before the file was complete.")
        }
      }
      requests.checkActive()

      if (destination !is Destination.Folder && Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }

        if (resolver.update(uri, values, null, null) != 1) {
          throw IOException("Could not finish saving the file.")
        }
      }

    } catch (error: Throwable) {

      try {

        if (destination is Destination.Folder) {
          requests.invalidateFolderNames()
          DocumentsContract.deleteDocument(resolver, uri)
        } else {
          resolver.delete(uri, null, null)
        }

      } catch (cleanup: Exception) {

        error.addSuppressed(cleanup)
      }

      throw error
    }
  }
}

internal fun downloadsPickerStart(): Uri = DocumentsContract.buildDocumentUri(
  "com.android.externalstorage.documents",
  "primary:${Environment.DIRECTORY_DOWNLOADS}",
)

private fun Destination.matchesFolder(tree: Uri): Boolean {

  if (this is Destination.Folder || !DocumentsContract.isTreeUri(tree)) return false
  if (tree.authority == "com.android.providers.downloads.documents") {
    return DocumentsContract.getTreeDocumentId(tree).trimEnd('/') == "downloads"
  }
  return tree.primaryStoragePath() == Environment.DIRECTORY_DOWNLOADS
}

// Only the system external storage provider defines "primary:" document IDs.
internal fun Uri.primaryStoragePath(): String? {

  if (authority != "com.android.externalstorage.documents" || !DocumentsContract.isTreeUri(this)) {
    return null
  }

  val id = DocumentsContract.getTreeDocumentId(this)
  return id.takeIf { it.startsWith("primary:") }?.removePrefix("primary:")?.trimEnd('/')
}

private fun root(tree: Uri): Uri =
  DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

// Providers may include extra columns even for a single-column projection.
private inline fun <T> ContentResolver.readColumn(
  uri: Uri,
  column: String,
  read: Cursor.(Int) -> T,
): T? =
  query(uri, arrayOf(column), null, null, null)?.use { cursor ->
    val index = cursor.getColumnIndex(column)
    if (index < 0) null else cursor.read(index)
  }

internal suspend fun ContentResolver.folderDisplayName(tree: Uri): String? =
  withContext(Dispatchers.IO) {

    try {

      readColumn(root(tree), Document.COLUMN_DISPLAY_NAME) { column ->
        if (moveToFirst()) getString(column)?.takeIf { it.isNotBlank() } else null
      }

    } catch (_: RuntimeException) {

      // A saved provider or its permission may have disappeared since the folder was picked.
      null
    }
  }

internal class FolderNames(val tree: String, private val existing: MutableSet<String>) {

  private val nextSuffix = mutableMapOf<String, Int>()

  // A failed creation must leave its name available for the next file in this batch.
  fun <T> create(name: String, write: (String) -> T): T {

    if (name !in existing) return write(name).also { existing.add(name) }

    val extension = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val stem = name.take(extension)
    val suffix = name.drop(extension)
    var number = nextSuffix[name] ?: 1
    while ("$stem ($number)$suffix" in existing) number++

    val candidate = "$stem ($number)$suffix"
    return write(candidate).also {
      existing.add(candidate)
      nextSuffix[name] = number + 1
    }
  }
}
