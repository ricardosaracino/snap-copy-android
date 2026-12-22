package cc.snapcopy.app.data

import android.content.ContentResolver
import android.content.ContentUris
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream

// Older system pickers can grant a tree URI for the shared Downloads directory itself.
internal fun Destination.cleanupLocation(): Destination {

  if (this !is Destination.Folder) {
    return this
  }

  val tree = uri.toUri()
  val downloads = if (tree.authority == "com.android.providers.downloads.documents") {
    DocumentsContract.isTreeUri(tree) &&
      DocumentsContract.getTreeDocumentId(tree).trimEnd('/') == "downloads"
  } else {
    tree.primaryStoragePath() == Environment.DIRECTORY_DOWNLOADS
  }

  return if (downloads) Destination.DownloadRoot else this
}

internal class AndroidDuplicateStorage(
  private val resolver: ContentResolver,
  private val packageName: String,
) : DuplicateStorage {

  override suspend fun list(destination: Destination): List<SavedFile> =
    query(destination, null)

  override fun open(file: SavedFile): InputStream =
    resolver.openInputStream(file.uri.toUri()) ?: throw IOException("Couldn’t open file.")

  override suspend fun deleteIfUnchanged(
    destination: Destination,
    keep: SavedFile,
    remove: SavedFile,
  ): Boolean {

    // Reading large files can take time. Recheck both rows after closing the streams.
    if (
      (query(destination, keep).singleOrNull() != keep) ||
      (query(destination, remove).singleOrNull() != remove)
    ) {
      return false
    }

    currentCoroutineContext().ensureActive()
    val uri = remove.uri.toUri()
    return when {
      destination is Destination.Folder -> DocumentsContract.deleteDocument(resolver, uri)
      Build.VERSION.SDK_INT >= 29 ->
        resolver.delete(uri, downloadFilter, arrayOf(destination.downloadPath, packageName)) == 1
      else -> false
    }
  }

  private suspend fun query(destination: Destination, file: SavedFile?): List<SavedFile> {

    currentCoroutineContext().ensureActive()
    val uri = file?.uri?.toUri()
    return when {
      destination is Destination.Folder -> documents(destination.uri.toUri(), uri)
      Build.VERSION.SDK_INT >= 29 -> downloads(destination, uri)
      else -> throw IOException("Choose a subfolder to check for duplicates.")
    }
  }

  private suspend fun documents(tree: Uri, file: Uri?): List<SavedFile> {

    val root = DocumentsContract.getTreeDocumentId(tree)
    val uri = file ?: DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
    val columns = arrayOf(
      Document.COLUMN_DOCUMENT_ID,
      Document.COLUMN_DISPLAY_NAME,
      Document.COLUMN_SIZE,
      Document.COLUMN_LAST_MODIFIED,
      Document.COLUMN_MIME_TYPE,
      Document.COLUMN_FLAGS,
    )

    return resolver.query(uri, columns, null, null, null).readFiles(columns) { index ->
      val id = getString(index[0])
      val mime = getString(index[4])

      if ((id == null) || (id == root) || (mime == null) || (mime == Document.MIME_TYPE_DIR)) {
        return@readFiles null
      }

      val flags = getInt(index[5])
      val partial = (Build.VERSION.SDK_INT >= 29) && (flags and Document.FLAG_PARTIAL != 0)
      val deletable =
        (flags and Document.FLAG_SUPPORTS_DELETE != 0) &&
          (flags and Document.FLAG_VIRTUAL_DOCUMENT == 0) && !partial

      savedFile(index, DocumentsContract.buildDocumentUriUsingTree(tree, id), deletable)
    }
  }

  @get:RequiresApi(29)
  private val downloadFilter: String
    get() = "${MediaStore.Downloads.RELATIVE_PATH} = ? AND " +
      "${MediaStore.Downloads.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.Downloads.IS_PENDING} = 0"

  @RequiresApi(29)
  private suspend fun downloads(destination: Destination, file: Uri?): List<SavedFile> {

    val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val columns = arrayOf(
      MediaStore.Downloads._ID,
      MediaStore.Downloads.DISPLAY_NAME,
      MediaStore.Downloads.SIZE,
      MediaStore.Downloads.DATE_MODIFIED,
    )
    val args = arrayOf(destination.downloadPath, packageName)

    val cursor = resolver.query(file ?: collection, columns, downloadFilter, args, null)
    return cursor.readFiles(columns) { index ->
      if (isNull(index[0])) return@readFiles null
      savedFile(index, ContentUris.withAppendedId(collection, getLong(index[0])), canDelete = true)
    }
  }

  // Both projections start with the provider ID, display name, size and modification time.
  private fun Cursor.savedFile(index: IntArray, uri: Uri, canDelete: Boolean) =
    SavedFile(
      uri.toString(),
      getString(index[1]).orEmpty(),
      if (isNull(index[2])) -1L else getLong(index[2]),
      if (isNull(index[3])) 0L else getLong(index[3]),
      canDelete,
    )

  private suspend fun Cursor?.readFiles(
    columns: Array<String>,
    read: Cursor.(IntArray) -> SavedFile?,
  ): List<SavedFile> {

    val cursor = this ?: throw IOException("Couldn’t read the save folder.")
    return cursor.use {
      // Some providers return additional columns or a different order. Resolve once per query.
      val index = IntArray(columns.size) { cursor.getColumnIndex(columns[it]) }
      if (index.any { it < 0 }) {
        throw IOException("The save folder didn’t return the requested file information.")
      }
      val files = mutableListOf<SavedFile>()

      while (cursor.moveToNext()) {
        currentCoroutineContext().ensureActive()
        cursor.read(index)?.let(files::add)
      }
      files
    }
  }
}
