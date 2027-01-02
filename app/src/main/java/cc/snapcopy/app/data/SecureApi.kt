package cc.snapcopy.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.time.Instant
import java.time.format.DateTimeParseException

internal fun JSONObject.encryptedFilename(): String =
  opt("filename") as? String ?: throw InvalidSecureData()

interface SecureTransfers : Transfers, Closeable {

  val deadline: Instant

  suspend fun unlock(secret: ByteArray, requests: TransferRequests)
}

/** Each unlock owns its keys and the set of previews allowed by the latest complete listing. */
class SecureApi(
  private val transferId: String,
  writer: OriginalWriter,
  base: HttpUrl = apiBase,
  calls: Call.Factory = transferHttp,
) : TransferApi(writer, base.newBuilder().addPathSegment("secure").build(), calls),
  SecureTransfers {

  private val previews = Semaphore(3)

  @Volatile
  private var visiblePreviews = emptySet<Preview>()

  @Volatile
  private var keys: SecureKeys? = null

  @Volatile
  override var deadline: Instant = Instant.EPOCH
    private set

  private var clockOffset = 0L

  override fun received(response: Response) {
    val now = Instant.now()
    val server = response.headers.getDate("Date")?.toInstant()
    val expires = response.header("Transfer-Expires-At")?.let(Instant::parse)
      ?: throw InvalidSecureData()

    // Pin the clock correction to the manifest. HTTP dates have only second precision, so
    // recalculating on every preview can make an unchanged file look replaced on refresh.
    if (deadline == Instant.EPOCH && server != null) {
      clockOffset = now.epochSecond - server.epochSecond
    }
    val local = expires.plusSeconds(clockOffset)
    if (local <= now || (server != null && expires <= server)) {
      throw TransferUnavailable()
    }
    deadline = local
  }

  override suspend fun unlock(secret: ByteArray, requests: TransferRequests) {
    try {
      check(keys == null)
      withContext(Dispatchers.IO) {
        val manifest = get(requests, "manifest", transferId) { response ->
          val source = response.body.source()
          verified(!source.request(1025L))
          SecureManifest(JSONObject(source.readUtf8()))
        }

        val opened = keyDerivation.withPermit {
          requests.checkActive()
          SecureKeys.open(transferId, secret, manifest)
        }
        try {
          requests.checkActive()
          if (deadline <= Instant.now()) {
            throw TransferUnavailable()
          }
          keys = opened
        } finally {
          if (keys !== opened) {
            opened.close()
          }
        }
      }
    } catch (_: JSONException) {
      throw InvalidSecureData()
    } catch (_: DateTimeParseException) {
      throw InvalidSecureData()
    } catch (error: LinkageError) {
      throw IllegalStateException("Secure downloads are unavailable on this device.", error)
    } finally {
      secret.fill(0)
    }
  }

  override fun checkAccess(id: String) {
    session(id)
  }

  private fun session(id: String): SecureKeys {
    verified((id == transferId) && (deadline > Instant.now()))
    return keys ?: throw InvalidSecureData()
  }

  override fun entry(
    id: String,
    uuid: String,
    file: JSONObject,
    expiresAt: Instant?,
  ): TransferFile {
    val stored = file.opt("size")
    verified(stored is Int || stored is Long)
    val encryptedName = file.encryptedFilename()

    val expiry = expiresAt?.plusSeconds(clockOffset) ?: Instant.EPOCH
    val hasPreview = !(file.opt("thumbnailUrl") as? String).isNullOrBlank()

    return TransferFile(
      uuid = uuid,
      filename = session(id).filename(encryptedName),
      encryptedName = encryptedName,
      size = originalSize((stored as Number).toLong()),
      thumbnailUrl = null,
      expiresAt = expiry,
      securePreview = if (hasPreview) Preview(this, uuid, encryptedName, expiry) else null,
    )
  }

  override fun listed(files: List<TransferFile>) {
    visiblePreviews = files.mapNotNullTo(mutableSetOf()) { it.securePreview as? Preview }
  }

  private data class Preview(
    val api: SecureApi,
    val uuid: String,
    val encryptedName: String,
    val expiresAt: Instant,
  ) : suspend (TransferRequests) -> ByteArray {

    override suspend fun invoke(requests: TransferRequests) = api.preview(this, requests)
  }

  private fun checkPreview(preview: Preview) {
    verified(preview in visiblePreviews && preview.expiresAt > Instant.now())
  }

  private suspend fun preview(preview: Preview, requests: TransferRequests): ByteArray =
    previews.withPermit {
      withContext(Dispatchers.IO) {
        val session = session(transferId)
        checkPreview(preview)

        get(requests, "thumbnail", transferId, preview.uuid) { response ->
          // Previews fit one record. Bound the body even if it has no Content-Length.
          val source = response.body.source()
          verified(!source.request(encryptedSize(chunkSize.toLong()) + 1))
          val size = originalSize(source.buffer.size)
          val stream =
            session.stream(source.inputStream(), preview.encryptedName, size, true, requests)
          DataInputStream(stream).use { input ->
            // The record is bounded above. Read directly into the final preview buffer.
            val bytes = ByteArray(size.toInt())
            input.readFully(bytes)
            verified(input.read() == -1) // Authenticate the final record even for empty previews.
            requests.checkActive()
            verified(keys === session)
            checkPreview(preview)
            bytes
          }
        }
      }
    }

  override fun original(
    id: String,
    file: TransferFile,
    response: Response,
    requests: TransferRequests,
  ): Original {
    val session = session(id)
    val size = file.size ?: throw InvalidSecureData()
    val length = response.body.contentLength()
    verified(length == -1L || length == encryptedSize(size))

    // A server-supplied attachment name is never trusted for Secure Share.
    val encryptedName = file.encryptedName ?: throw InvalidSecureData()
    val name = session.filename(encryptedName)
    val input = session.stream(response.body.byteStream(), encryptedName, size, false, requests)
    return Original(name, size, input)
  }

  override fun consumed(file: TransferFile) {
    val preview = file.securePreview as? Preview ?: return
    visiblePreviews = visiblePreviews - preview
  }

  override fun close() {
    visiblePreviews = emptySet()
    keys?.close()
    keys = null
  }
}
