package cc.snapcopy.app.data

import com.goterl.lazysodium.interfaces.SecretStream
import java.io.DataInputStream
import java.io.InputStream

internal const val chunkSize = 1_048_576

private const val headerSize = SecretStream.HEADERBYTES
private const val overhead = SecretStream.ABYTES
private const val maxJsonInteger = 9_007_199_254_740_991L

internal fun SecretStream.State.wipe() {
  k.fill(0)
  nonce.fill(0)
  clear()
}

internal fun encryptedSize(size: Long): Long {
  // The API and web client exchange JSON safe integers.
  verified(size in 0L..maxJsonInteger)
  val records = maxOf(1L, (size + chunkSize - 1) / chunkSize)
  return headerSize + size + records * overhead
}

internal fun originalSize(stored: Long): Long {
  verified(stored in (headerSize + overhead).toLong()..maxJsonInteger)
  val frame = chunkSize + overhead
  val records = (stored - headerSize + frame - 1) / frame
  val size = stored - headerSize - records * overhead
  verified(encryptedSize(size) == stored)
  return size
}

/** Authenticates one record at a time. The last record must be FINAL, even for empty files. */
internal class SecureInputStream(
  source: InputStream,
  size: Long,
  private val context: ByteArray,
  private val requests: TransferRequests,
  initialize: (SecretStream.State, ByteArray) -> Unit,
) : InputStream() {

  private val input = DataInputStream(source)
  private val state = SecretStream.State()
  private val plaintext = ByteArray(size.coerceIn(1L, chunkSize.toLong()).toInt())
  private val ciphertext = ByteArray(plaintext.size + overhead)
  private val length = LongArray(1)
  private val tag = ByteArray(1)
  private var remaining = size
  private var position = 0
  private var limit = 0
  private var finished = false

  init {
    val header = ByteArray(headerSize)
    input.readFully(header)
    initialize(state, header)
  }

  private fun hasBytes(): Boolean {
    if (position < limit) {
      return true
    }
    if (finished) {
      return false
    }

    requests.checkActive()
    val count = minOf(remaining, chunkSize.toLong()).toInt()
    val final = remaining == count.toLong()
    val expected = if (final) SecretStream.TAG_FINAL else SecretStream.TAG_MESSAGE
    input.readFully(ciphertext, 0, count + overhead)
    requests.checkActive()

    val status = sodium.crypto_secretstream_xchacha20poly1305_pull(
      state,
      plaintext,
      length,
      tag,
      ciphertext,
      (count + overhead).toLong(),
      context,
      context.size.toLong(),
    )

    verified(status == 0 && length[0] == count.toLong() && tag[0] == expected)
    if (final) {
      verified(input.read() == -1)
      finished = true
    }

    remaining -= count
    position = 0
    limit = count
    return count > 0
  }

  override fun read(): Int = if (hasBytes()) plaintext[position++].toInt() and 255 else -1

  override fun read(buffer: ByteArray, offset: Int, len: Int): Int {
    if (offset < 0 || len < 0 || len > buffer.size - offset) {
      throw IndexOutOfBoundsException()
    }
    if (len == 0) {
      return 0
    }
    if (!hasBytes()) {
      return -1
    }

    val count = minOf(len, limit - position)
    plaintext.copyInto(buffer, offset, position, position + count)
    position += count
    return count
  }

  override fun close() {
    finished = true
    limit = 0
    plaintext.fill(0)
    state.wipe()
    input.close()
  }
}
