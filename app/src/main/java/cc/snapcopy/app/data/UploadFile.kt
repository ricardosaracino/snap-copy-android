package cc.snapcopy.app.data

import com.goterl.lazysodium.interfaces.SecretStream
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okio.BufferedSink
import okio.BufferedSource
import okio.buffer
import okio.source
import java.io.IOException
import java.io.InputStream

private const val maxStandardFilenameBytes = 191

/** The selection stays local. Reuse the same encrypted multipart name on every retry. */
internal class UploadFile(
  val file: TransferFile,
  private val preview: (() -> ByteArray?)? = null,
  private val open: () -> InputStream,
) {

  init {
    require(file.uuid == null)
  }

  var encryptedName: String? = null
    private set

  fun renamed(name: String): UploadFile {
    if (name == file.filename) return this
    return UploadFile(file.copy(filename = name), preview, open)
  }

  fun multipart(keys: SecureKeys?, progress: (Long) -> Unit): MultipartBody {
    val name = file.filename
    val maxBytes = if (keys == null) maxStandardFilenameBytes else maxSecureFilenameBytes
    if (name.encodeToByteArray().size > maxBytes) {
      throw ReverseError(400, "FILENAME_TOO_LONG")
    }
    val multipartName = if (keys == null) {
      name
    } else {
      encryptedName ?: keys.encryptName(name).also { encryptedName = it }
    }

    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
    val original = UploadBody(open, file.size, keys, multipartName, false, progress)
    body.addFormDataPart("file", multipartName, original)
    if (keys != null && preview != null) {
      val bytes = try {
        preview.invoke()
      } catch (_: Exception) {
        null
      }
      if (bytes != null && bytes.size in 1..chunkSize) {
        val part =
          UploadBody({ bytes.inputStream() }, bytes.size.toLong(), keys, multipartName, true) {}
        body.addFormDataPart("thumbnail", multipartName, part)
      }
    }
    return body.build()
  }
}

private class UploadBody(
  private val open: () -> InputStream,
  private val size: Long?,
  private val keys: SecureKeys?,
  private val multipartName: String,
  private val preview: Boolean,
  private val progress: (Long) -> Unit,
) : RequestBody() {

  override fun isOneShot() = true

  override fun contentType() = "application/octet-stream".toMediaType()

  override fun contentLength(): Long = when {
    size == null -> -1L
    keys == null -> size
    else -> encryptedSize(size)
  }

  override fun writeTo(sink: BufferedSink) {
    try {
      open().source().buffer().use { input ->
        if (keys == null) {
          var total = 0L
          while (true) {
            val count = input.read(sink.buffer, 64 * 1024L)
            if (count == -1L) break
            total += count
            checkSize(total, false)
            sink.emitCompleteSegments()
            progress(total)
          }
          checkSize(total, true)
        } else {
          encrypt(input, sink, keys)
        }
      }
    } catch (error: RuntimeException) {
      throw IOException("Couldn’t read this file.", error)
    }
  }

  private fun checkSize(total: Long, final: Boolean) {
    if (size != null && (total > size || (final && total != size))) {
      throw IOException("The size of this file changed.")
    }
  }

  // Look ahead one byte so providers with unknown lengths also produce exactly one FINAL record.
  private fun encrypt(input: BufferedSource, sink: BufferedSink, keys: SecureKeys) {
    val state = SecretStream.State()
    val capacity = size?.coerceIn(1L, chunkSize.toLong())?.toInt() ?: chunkSize
    val plaintext = ByteArray(capacity)
    val ciphertext = ByteArray(capacity + SecretStream.ABYTES)
    val length = LongArray(1)
    var total = 0L
    try {
      val (header, context) = keys.startUpload(state, multipartName, preview)
      sink.write(header)
      do {
        val final = !input.request(capacity + 1L)
        val count = minOf(input.buffer.size, capacity.toLong()).toInt()
        total += count
        checkSize(total, final)
        var offset = 0
        while (offset < count) {
          offset += input.buffer.read(plaintext, offset, count - offset)
        }
        val status = sodium.crypto_secretstream_xchacha20poly1305_push(
          state,
          ciphertext,
          length,
          plaintext,
          count.toLong(),
          context,
          context.size.toLong(),
          if (final) SecretStream.TAG_FINAL else SecretStream.TAG_MESSAGE,
        )
        verified(status == 0 && length[0] == count.toLong() + SecretStream.ABYTES)
        sink.write(ciphertext, 0, length[0].toInt())
        progress(total)
      } while (!final)
    } finally {
      plaintext.fill(0)
      state.wipe()
    }
  }
}
