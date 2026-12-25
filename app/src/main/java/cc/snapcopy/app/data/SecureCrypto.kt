package cc.snapcopy.app.data

import com.goterl.lazysodium.SodiumAndroid
import com.goterl.lazysodium.interfaces.PwHash
import com.goterl.lazysodium.interfaces.SecretStream
import com.sun.jna.NativeLong
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.text.Normalizer
import java.util.Base64

internal open class InvalidSecureData : IOException("Couldn’t verify the encrypted file.")

internal class TransferKeyMismatch : InvalidSecureData()

internal fun verified(condition: Boolean) {

  if (!condition) {
    throw InvalidSecureData()
  }
}

// Count trimmed Unicode characters, but preserve spaces in the actual wrapping password.
internal fun encodeTransferKey(value: String): ByteArray? {

  val normalized = Normalizer.normalize(value, Normalizer.Form.NFC)
  val trimmed = normalized.trim { it.isWhitespace() || it == '\uFEFF' }
  if (trimmed.codePointCount(0, trimmed.length) < 4) {
    return null
  }

  val bytes = normalized.encodeToByteArray()
  if (bytes.size > 1024) {
    bytes.fill(0)
    return null
  }
  return bytes
}

private fun decode(value: Any?, size: Int? = null): ByteArray {

  if (value !is String) {
    throw InvalidSecureData()
  }

  val bytes = try {
    Base64.getUrlDecoder().decode(value)
  } catch (_: IllegalArgumentException) {
    throw InvalidSecureData()
  }

  verified(size == null || bytes.size == size)
  verified(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) == value)
  return bytes
}

internal class SecureManifest(json: JSONObject) {

  val salt = decode(json.opt("salt"), 16)
  val nonce = decode(json.opt("nonce"), 24)
  val wrapped = decode(json.opt("wrappedTransferKey"), 48)

  init {
    val kdf = json.optJSONObject("kdf") ?: throw InvalidSecureData()
    verified(json.length() == 5 && json.opt("version") == 2)
    verified(kdf.length() == 3 && kdf.opt("algorithm") == "Argon2id")
    verified(kdf.opt("iterations") == 2 && kdf.opt("memoryMiB") == 64)
  }

  fun context(id: String, purpose: String): ByteArray =
    "snap-copy/v2/$id/$purpose".encodeToByteArray() +
      "SCP2".encodeToByteArray() + byteArrayOf(2, 64) + salt + nonce
}

// Only secure transfers load the native library. Standard Share needs no cryptographic session.
internal val sodium by lazy { SodiumAndroid() }

private fun decrypt(
  ciphertext: ByteArray,
  context: ByteArray,
  nonce: ByteArray,
  key: ByteArray,
): ByteArray {

  val plaintext = ByteArray(ciphertext.size - 16)
  val length = LongArray(1)
  val status = sodium.crypto_aead_xchacha20poly1305_ietf_decrypt(
    plaintext,
    length,
    null,
    ciphertext,
    ciphertext.size.toLong(),
    context,
    context.size.toLong(),
    nonce,
    key,
  )
  if (status != 0 || length[0] != plaintext.size.toLong()) {
    plaintext.fill(0)
    throw InvalidSecureData()
  }
  return plaintext
}

internal class SecureKeys private constructor(
  private val id: String,
  private val nameContext: ByteArray,
  private val nameKey: ByteArray,
  private val streamKey: ByteArray,
) : Closeable {

  private var closed = false

  companion object {

    // The web client fixes the v2 KDF cost. Never take memory or iteration counts from the server.
    fun open(id: String, secret: ByteArray, manifest: SecureManifest): SecureKeys {

      val wrapping = ByteArray(32)
      val name = ByteArray(32)
      val stream = ByteArray(32)

      try {
        verified(secret.size in 1..1024)
        val status = sodium.crypto_pwhash(
          wrapping,
          32L,
          secret,
          secret.size.toLong(),
          manifest.salt,
          2L,
          NativeLong(64L * 1024 * 1024),
          PwHash.Alg.PWHASH_ALG_ARGON2ID13.value,
        )
        verified(status == 0)

        val key = try {
          decrypt(manifest.wrapped, manifest.context(id, "wrap"), manifest.nonce, wrapping)
        } catch (_: InvalidSecureData) {
          throw TransferKeyMismatch()
        }
        try {
          val context = "SnapCopy".encodeToByteArray()
          verified(sodium.crypto_kdf_derive_from_key(name, 32, 1L, context, key) == 0)
          verified(sodium.crypto_kdf_derive_from_key(stream, 32, 2L, context, key) == 0)
          return SecureKeys(id, manifest.context(id, "name") + manifest.wrapped, name, stream)
        } finally {
          key.fill(0)
        }
      } catch (error: Throwable) {
        name.fill(0)
        stream.fill(0)
        throw error
      } finally {
        wrapping.fill(0)
        secret.fill(0)
      }
    }
  }

  @Synchronized
  fun filename(slug: String): String {

    verified(!closed && slug.length in 55..255)
    val bytes = decode(slug)
    val nonce = bytes.copyOfRange(0, 24)
    val plaintext = decrypt(bytes.copyOfRange(24, bytes.size), nameContext, nonce, nameKey)
    try {
      val name = plaintext.decodeToString(throwOnInvalidSequence = true)
      verified(name.isTransferKey() && '/' !in name && '\\' !in name)
      return name
    } finally {
      plaintext.fill(0)
    }
  }

  fun stream(
    source: InputStream,
    slug: String,
    size: Long,
    preview: Boolean,
    requests: TransferRequests,
  ): InputStream {

    val purpose = if (preview) "preview" else "file"
    val context = "snap-copy/v2/$id/$purpose/$slug".encodeToByteArray()
    return SecureInputStream(source, size, context, requests, ::initialize)
  }

  @Synchronized
  private fun initialize(state: SecretStream.State, header: ByteArray) {

    verified(!closed)
    verified(sodium.crypto_secretstream_xchacha20poly1305_init_pull(state, header, streamKey) == 0)
  }

  @Synchronized
  override fun close() {

    closed = true
    nameKey.fill(0)
    streamKey.fill(0)
  }
}
