package cc.snapcopy.app.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Size
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicLong

private val nextSelection = AtomicLong()

// Use the transient document grant only. Never resolve a picker result to a filesystem path.
internal fun ContentResolver.uploadFile(uri: Uri): UploadFile {
  require(uri.scheme == ContentResolver.SCHEME_CONTENT)
  val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
  var name: String? = null
  var size: Long? = null
  query(uri, columns, null, null, null)?.use { cursor ->
    if (cursor.moveToFirst()) {
      val title = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
      val length = cursor.getColumnIndex(OpenableColumns.SIZE)
      if (title >= 0) name = cursor.getString(title)
      if (length >= 0 && !cursor.isNull(length)) size = cursor.getLong(length).takeIf { it >= 0 }
    }
  }

  val filename = outputFilename(null, name ?: "file").replace('"', '_')
  val image = getType(uri)?.startsWith("image/") == true
  val file = TransferFile(
    uuid = null,
    localKey = "upload-${nextSelection.incrementAndGet()}",
    filename = filename,
    size = size,
    thumbnailUrl = if (image) uri.toString() else null,
  )

  val preview: (() -> ByteArray?)? = if (image && Build.VERSION.SDK_INT >= 29) {
    { loadThumbnail(uri, Size(512, 512), null).toJpeg() }
  } else {
    null
  }
  return UploadFile(file, preview) {
    openInputStream(uri) ?: throw FileNotFoundException()
  }
}

private fun Bitmap.toJpeg(): ByteArray? = try {
  val output = ByteArrayOutputStream()
  if (compress(Bitmap.CompressFormat.JPEG, 85, output)) output.toByteArray() else null
} finally {
  recycle()
}
