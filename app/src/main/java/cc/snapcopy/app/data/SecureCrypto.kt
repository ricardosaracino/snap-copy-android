package cc.snapcopy.app.data

import com.goterl.lazysodium.SodiumAndroid
import com.goterl.lazysodium.interfaces.PwHash
import com.goterl.lazysodium.interfaces.SecretStream
import com.sun.jna.NativeLong
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Base64

// Each v2 key derivation needs 64 MiB. A cancelled native call can outlive its dialog.
internal val keyDerivation = Semaphore(1)

internal const val maxSecureFilenameBytes = 151

private fun String.isSecureFilename(): Boolean =
  isTransferIdentifier() && '/' !in this && '\\' !in this

internal open class InvalidSecureData : IOException("Couldn’t verify the encrypted file.")

internal class TransferKeyMismatch : InvalidSecureData()

internal fun verified(condition: Boolean) {
  if (!condition) {
    throw InvalidSecureData()
  }
}

internal const val transferKeyLengthError =
  "Use at least 4 characters and at most 1,024 UTF-8 bytes."

private fun normalizedKey(value: CharSequence) = Normalizer.normalize(value, Normalizer.Form.NFC)

internal fun matchingTransferKeys(key: CharSequence, confirmation: CharSequence): Boolean =
  key.contentEquals(confirmation) || normalizedKey(key) == normalizedKey(confirmation)

internal fun validTransferKey(value: CharSequence): Boolean {
  val encoded = encodeTransferKey(value.toString()) ?: return false
  encoded.fill(0)
  return true
}

// Count trimmed Unicode characters, but preserve spaces in the actual wrapping password.
internal fun encodeTransferKey(value: String): ByteArray? {
  val normalized = normalizedKey(value)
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
  verified(bytes.encoded() == value)
  return bytes
}

private val random = SecureRandom()

// Use the same six independent draws from the English BIP39 list as the web app.
internal fun generatePassphrase(words: List<String>): String {
  require(words.size == 2048)
  return List(6) { words[random.nextInt(words.size)] }.joinToString(" ")
}

private fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

private fun ByteArray.encoded() = Base64.getUrlEncoder().withoutPadding().encodeToString(this)

private fun encrypt(
  plaintext: ByteArray,
  context: ByteArray,
  nonce: ByteArray,
  key: ByteArray,
): ByteArray {
  val ciphertext = ByteArray(plaintext.size + 16)
  val length = LongArray(1)
  val status = sodium.crypto_aead_xchacha20poly1305_ietf_encrypt(
    ciphertext,
    length,
    plaintext,
    plaintext.size.toLong(),
    context,
    context.size.toLong(),
    null,
    nonce,
    key,
  )
  verified(status == 0 && length[0] == ciphertext.size.toLong())
  return ciphertext
}

internal class SecureManifest(val json: JSONObject) {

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
    context(id, purpose, salt, nonce)

  companion object {

    private fun context(id: String, purpose: String, salt: ByteArray, nonce: ByteArray) =
      "snap-copy/v2/$id/$purpose".encodeToByteArray() +
        "SCP2".encodeToByteArray() + byteArrayOf(2, 64) + salt + nonce

    fun create(id: String, salt: ByteArray, key: ByteArray, wrapping: ByteArray): SecureManifest {
      val nonce = randomBytes(24)
      val wrapped = encrypt(key, context(id, "wrap", salt, nonce), nonce, wrapping)
      val kdf = JSONObject().put("algorithm", "Argon2id").put("iterations", 2).put("memoryMiB", 64)
      return SecureManifest(
        JSONObject().put("version", 2).put("kdf", kdf)
          .put("salt", salt.encoded()).put("nonce", nonce.encoded())
          .put("wrappedTransferKey", wrapped.encoded()),
      )
    }
  }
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
  val manifest: SecureManifest,
  private val nameKey: ByteArray,
  private val streamKey: ByteArray,
) : Closeable {

  private var closed = false
  private val nameContext = manifest.context(id, "name") + manifest.wrapped

  companion object {

    // The web client fixes the v2 KDF cost. Never take memory or iteration counts from the server.
    fun open(id: String, secret: ByteArray, manifest: SecureManifest): SecureKeys =
      derive(id, secret, manifest)

    fun create(id: String, secret: ByteArray): SecureKeys = derive(id, secret, null)

    private fun derive(id: String, secret: ByteArray, existing: SecureManifest?): SecureKeys {
      val wrapping = ByteArray(32)
      val name = ByteArray(32)
      val stream = ByteArray(32)

      try {
        verified(secret.size in 1..1024)
        val salt = existing?.salt ?: randomBytes(16)
        val status = sodium.crypto_pwhash(
          wrapping,
          32L,
          secret,
          secret.size.toLong(),
          salt,
          2L,
          NativeLong(64L * 1024 * 1024),
          PwHash.Alg.PWHASH_ALG_ARGON2ID13.value,
        )
        verified(status == 0)

        val key = try {
          if (existing == null) {
            randomBytes(32)
          } else {
            decrypt(existing.wrapped, existing.context(id, "wrap"), existing.nonce, wrapping)
          }
        } catch (_: InvalidSecureData) {
          throw TransferKeyMismatch()
        }
        try {
          val context = "SnapCopy".encodeToByteArray()
          verified(sodium.crypto_kdf_derive_from_key(name, 32, 1L, context, key) == 0)
          verified(sodium.crypto_kdf_derive_from_key(stream, 32, 2L, context, key) == 0)
          val manifest = existing ?: SecureManifest.create(id, salt, key, wrapping)
          return SecureKeys(id, manifest, name, stream)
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
  fun encryptName(filename: String): String {
    verified(!closed && filename.isSecureFilename())
    val nonce = randomBytes(24)
    val name = filename.encodeToByteArray()
    verified(name.size <= maxSecureFilenameBytes)
    return (nonce + encrypt(name, nameContext, nonce, nameKey)).encoded()
  }

  @Synchronized
  fun startUpload(
    state: SecretStream.State,
    encryptedName: String,
    preview: Boolean,
  ): Pair<ByteArray, ByteArray> {
    verified(!closed)
    val header = ByteArray(SecretStream.HEADERBYTES)
    verified(sodium.crypto_secretstream_xchacha20poly1305_init_push(state, header, streamKey) == 0)
    return header to streamContext(encryptedName, preview)
  }

  @Synchronized
  fun filename(encryptedName: String): String {
    verified(!closed && encryptedName.length in 55..255)
    val bytes = decode(encryptedName)
    val nonce = bytes.copyOfRange(0, 24)
    val plaintext = decrypt(bytes.copyOfRange(24, bytes.size), nameContext, nonce, nameKey)
    try {
      val name = plaintext.decodeToString(throwOnInvalidSequence = true)
      verified(name.isSecureFilename())
      return name
    } finally {
      plaintext.fill(0)
    }
  }

  fun stream(
    source: InputStream,
    encryptedName: String,
    size: Long,
    preview: Boolean,
    requests: TransferRequests,
  ): InputStream {
    val context = streamContext(encryptedName, preview)
    return SecureInputStream(source, size, context, requests, ::initialize)
  }

  private fun streamContext(encryptedName: String, preview: Boolean): ByteArray {
    val purpose = if (preview) "preview" else "file"
    return "snap-copy/v2/$id/$purpose/$encryptedName".encodeToByteArray()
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
