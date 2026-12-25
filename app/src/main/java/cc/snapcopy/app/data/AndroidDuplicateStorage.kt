package cc.snapcopy.app.data

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption

internal class AndroidDuplicateStorage(private val context: Context) : DuplicateStorage {

  private val resolver = context.contentResolver

  override suspend fun list(destination: Destination): List<SavedFile> {

    if (destination is Destination.Folder) return documents(destination.uri.toUri(), null)

    val directory = downloads(destination)
    val files = directory.listFiles() ?: throw IOException("Couldn’t read Downloads.")
    return files.mapNotNull { file ->
      currentCoroutineContext().ensureActive()
      snapshot(directory, file)
    }
  }

  override fun open(file: SavedFile): InputStream {

    if (file.uri.startsWith("file:")) {
      return Files.newInputStream(File(URI(file.uri)).toPath(), LinkOption.NOFOLLOW_LINKS)
    }
    return resolver.openInputStream(file.uri.toUri()) ?: throw IOException("Couldn’t open file.")
  }

  override suspend fun deleteIfUnchanged(
    destination: Destination,
    keep: SavedFile,
    remove: SavedFile,
  ): Boolean {

    // Reading large files can take time. Recheck both entries after closing the streams.
    if (destination is Destination.Folder) {
      val tree = destination.uri.toUri()
      val uri = remove.uri.toUri()
      if (
        documents(tree, keep.uri.toUri()).singleOrNull() != keep ||
        documents(tree, uri).singleOrNull() != remove
      ) {
        return false
      }

      currentCoroutineContext().ensureActive()
      return DocumentsContract.deleteDocument(resolver, uri)
    }

    val directory = downloads(destination)
    val copy = File(directory, remove.name)
    if (
      snapshot(directory, File(directory, keep.name)) != keep ||
      snapshot(directory, copy) != remove
    ) {
      return false
    }
    currentCoroutineContext().ensureActive()
    return copy.delete()
  }

  // Android 11+ excludes the Downloads root from the folder picker. Read its direct
  // children, including files that have no MediaStore row, only with explicit access.
  private fun downloads(destination: Destination): File {

    if (
      destination != Destination.Downloads || Build.VERSION.SDK_INT < 30 ||
      !Environment.isExternalStorageManager()
    ) {
      throw SecurityException("Folder access is required.")
    }
    val storage = context.getSystemService(StorageManager::class.java)
    val volume = storage.primaryStorageVolume.directory ?: throw IOException("Storage unavailable.")
    val directory = File(volume, Environment.DIRECTORY_DOWNLOADS)
    if (Files.isSymbolicLink(directory.toPath())) throw IOException("Invalid Downloads folder.")
    return directory
  }

  private fun snapshot(directory: File, file: File): SavedFile? {

    if (
      file.parentFile != directory || Files.isSymbolicLink(file.toPath()) || !file.isFile ||
      file.name.startsWith(".pending-") || file.name.startsWith(".trashed-")
    ) {
      return null
    }
    return SavedFile(
      file.toURI().toString(),
      file.name,
      file.length(),
      file.lastModified(),
      file.canWrite(),
    )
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
