package cc.snapcopy.app.data

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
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

  private val preferences = context.getSharedPreferences("destination", Context.MODE_PRIVATE)

  private val grantFlags =
    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

  override val current: Destination?
    get() =
      preferences.getString("tree", null)?.let { Destination.Folder(it) }
        ?: if (Build.VERSION.SDK_INT >= 29) {
          if (preferences.getBoolean("downloadRoot", false)) {
            Destination.DownloadRoot
          } else {
            Destination.Downloads
          }
        } else {
          null
        }

  override suspend fun writable(destination: Destination): Boolean =
    withContext(Dispatchers.IO) {

      when (destination) {
        Destination.Downloads,
        Destination.DownloadRoot,
          -> Build.VERSION.SDK_INT >= 29

        is Destination.Folder ->
          runCatching { writableTree(destination.uri.toUri()) }.getOrDefault(defaultValue = false)
      }
    }

  private fun writableTree(tree: Uri): Boolean {

    return resolver.persistedUriPermissions.any { (it.uri == tree) && it.isWritePermission } &&
      (resolver.query(root(tree), arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {

        it.moveToFirst() && ((it.getInt(0) and Document.FLAG_DIR_SUPPORTS_CREATE) != 0)
      } == true)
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

      val previous = (current as? Destination.Folder)?.uri

      resolver.takePersistableUriPermission(tree, grantFlags)

      try {

        if (!writableTree(tree)) {
          throw IOException("Choose a folder that allows new files.")
        }

        // Release the previous grant only after the new URI is on disk.
        @Suppress("UseKtx") val stored = preferences.edit().putString("tree", uri).commit()

        if (!stored) {
          throw IOException("Could not remember the selected folder.")
        }

      } catch (error: Exception) {

        if (uri != previous) {
          releaseGrant(tree)
        }

        throw error
      }

      if ((previous != null) && (previous != uri)) {
        releaseGrant(previous.toUri())
      }

      Destination.Folder(uri)
    }

  override suspend fun rememberDownloads(atRoot: Boolean) =
    withContext(Dispatchers.IO) {

      val previous = (current as? Destination.Folder)?.uri

      @Suppress("UseKtx")
      val stored = preferences.edit().remove("tree").putBoolean("downloadRoot", atRoot).commit()

      if (!stored) {
        throw IOException("Could not remember the selected folder.")
      }

      if (previous != null) {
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

        resolver.query(children, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
          ?.use { cursor ->

            val existing = HashSet<String>()

            while (cursor.moveToNext()) {
              requests.checkActive()
              existing.add(cursor.getString(0))
            }

            existing
          } ?: throw IOException("Could not read the selected folder.")
      }

    val displayName = availableName(name, names)

    requests.checkActive()

    val uri =
      DocumentsContract.createDocument(resolver, root(tree), mime, displayName)
        ?: throw IOException("Could not create a file in the selected folder.")

    names.add(displayName)

    return uri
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
        Destination.Downloads,
        Destination.DownloadRoot,
          -> {
          if (Build.VERSION.SDK_INT < 29) {
            throw IOException("Choose a folder before saving on this device.")
          }

          val values =
            ContentValues().apply {

              put(MediaStore.Downloads.DISPLAY_NAME, name)

              put(MediaStore.Downloads.MIME_TYPE, mime)

              val subdirectory =
                if (destination == Destination.DownloadRoot) {
                  ""
                } else {
                  "Snap Copy/"
                }

              put(
                MediaStore.Downloads.RELATIVE_PATH,
                "${Environment.DIRECTORY_DOWNLOADS}/$subdirectory",
              )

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

private fun root(tree: Uri): Uri =
  DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

internal suspend fun ContentResolver.folderDisplayName(tree: Uri): String? =
  withContext(Dispatchers.IO) {

    try {

      query(root(tree), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->

        if (cursor.moveToFirst()) {
          cursor.getString(0)?.takeIf { it.isNotBlank() }
        } else {
          null
        }
      }

    } catch (_: RuntimeException) {

      // A saved provider or its permission may have disappeared since the folder was picked.
      null
    }
  }

internal fun availableName(name: String, existing: Set<String>): String {

  if (name !in existing) {
    return name
  }

  val extension = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length

  val stem = name.take(extension)

  val suffix = name.drop(extension)

  var number = 1

  while ("$stem ($number)$suffix" in existing) {
    number++
  }

  return "$stem ($number)$suffix"
}
