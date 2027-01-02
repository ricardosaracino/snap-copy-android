package cc.snapcopy.app.data

import kotlinx.coroutines.CancellationException
import okhttp3.Call
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One owner per list request or sequential batch. Cancel closes a blocked network read. */
class TransferRequests(internal val confirming: (TransferFile) -> Unit = {}) {

  @Volatile
  private var cancelled = false

  private var active: Call? = null

  // A sequential batch only needs one directory listing, even for repeated filenames.
  private class Directory(val tree: String, val names: FileNames)

  private var directory: Directory? = null

  internal fun folderNames(tree: String, load: () -> MutableSet<String>): FileNames {
    val cached = directory
    if (cached?.tree == tree) return cached.names
    val names = FileNames(load())
    directory = Directory(tree, names)
    return names
  }

  internal fun invalidateFolderNames() {
    directory = null
  }

  // Saving is sequential. Keep one buffer per batch and clear plaintext after each file.
  private var writeBuffer: ByteArray? = null

  internal fun copyOriginal(
    source: InputStream,
    output: OutputStream,
    length: Long?,
    progress: (Long) -> Unit,
  ) {
    val buffer = writeBuffer ?: ByteArray(64 * 1024).also { writeBuffer = it }
    try {
      var bytes = 0L
      while (true) {
        checkActive()
        val count = source.read(buffer)
        checkActive()
        if (count == -1) break
        if (length != null && count > length - bytes) {
          throw IOException("The download exceeded the expected size.")
        }
        output.write(buffer, 0, count)
        bytes += count
        progress(bytes)
      }
      if (length != null && bytes != length) {
        throw IOException("The download ended before the file was complete.")
      }
    } finally {
      buffer.fill(0)
    }
  }

  @Synchronized
  fun cancel() {
    cancelled = true
    active?.cancel()
  }

  fun checkActive() {
    if (cancelled) {
      throw CancellationException("Transfer cancelled")
    }
  }

  fun <T> execute(
    call: Call,
    headers: (Response) -> Unit = {},
    read: (Response) -> T,
  ): T {
    synchronized(this) {
      checkActive()
      active = call
    }

    return try {
      call.execute().use { response ->
        // Capture a lease before cancellation or a short/partial response can abort the read.
        headers(response)
        checkActive()

        if (response.code == 404 || response.code == 410) {
          throw TransferUnavailable()
        }
        if (response.code != 200) {
          throw IOException("Server returned HTTP ${response.code}.")
        }

        read(response)
      }
    } catch (error: IOException) {
      checkActive()

      throw error
    } finally {
      synchronized(this) { active = null }
    }
  }
}
