package cc.snapcopy.app.data

import android.content.Context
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
import java.nio.file.attribute.BasicFileAttributes

internal class AndroidDuplicateStorage(private val context: Context) : DuplicateStorage {

  private val resolver = context.contentResolver

  override suspend fun list(destination: Destination): List<SavedFile> {

    if (destination is Destination.Folder) return documents(destination.uri.toUri())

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
      file.parentFile != directory ||
      file.name.startsWith(".pending-") || file.name.startsWith(".trashed-")
    ) {
      return null
    }
    // Read type, size and time together. A symlink must never stand in for a regular file.
    val attributes = try {
      Files.readAttributes(
        file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS,
      )
    } catch (_: IOException) {
      return null
    }
    if (!attributes.isRegularFile) return null
    return SavedFile(
      file.toURI().toString(),
      file.name,
      attributes.size(),
      attributes.lastModifiedTime().toMillis(),
      file.canWrite(),
    )
  }

  private val columns = arrayOf(
    Document.COLUMN_DOCUMENT_ID,
    Document.COLUMN_DISPLAY_NAME,
    Document.COLUMN_SIZE,
    Document.COLUMN_LAST_MODIFIED,
    Document.COLUMN_MIME_TYPE,
    Document.COLUMN_FLAGS,
  )

  private suspend fun documents(tree: Uri, file: Uri? = null): List<SavedFile> {

    val root = DocumentsContract.getTreeDocumentId(tree)
    val uri = file ?: DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
    val cursor = resolver.query(uri, columns, null, null, null)
      ?: throw IOException("Couldn’t read the save folder.")

    return cursor.use {
      // Resolve by name once per query. Providers can reorder columns or add extra ones.
      fun column(name: String): Int = cursor.getColumnIndex(name).also { index ->
        if (index < 0) {
          throw IOException("The save folder didn’t return the requested file information.")
        }
      }

      val id = column(Document.COLUMN_DOCUMENT_ID)
      val name = column(Document.COLUMN_DISPLAY_NAME)
      val size = column(Document.COLUMN_SIZE)
      val modified = column(Document.COLUMN_LAST_MODIFIED)
      val mime = column(Document.COLUMN_MIME_TYPE)
      val flags = column(Document.COLUMN_FLAGS)
      val files = mutableListOf<SavedFile>()
      while (cursor.moveToNext()) {
        currentCoroutineContext().ensureActive()
        val child = cursor.getString(id) ?: continue
        val type = cursor.getString(mime) ?: continue
        if (child == root || type == Document.MIME_TYPE_DIR) continue

        files.add(
          SavedFile(
            DocumentsContract.buildDocumentUriUsingTree(tree, child).toString(),
            cursor.getString(name).orEmpty(),
            if (cursor.isNull(size)) -1L else cursor.getLong(size),
            if (cursor.isNull(modified)) 0L else cursor.getLong(modified),
            canDelete(cursor.getInt(flags)),
          ),
        )
      }
      files
    }
  }

  private fun canDelete(flags: Int): Boolean {

    val partial = Build.VERSION.SDK_INT >= 29 && flags and Document.FLAG_PARTIAL != 0
    return flags and Document.FLAG_SUPPORTS_DELETE != 0 &&
      flags and Document.FLAG_VIRTUAL_DOCUMENT == 0 && !partial
  }
}
