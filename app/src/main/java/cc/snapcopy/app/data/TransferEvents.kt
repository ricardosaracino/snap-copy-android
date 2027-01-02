package cc.snapcopy.app.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal enum class TransferEvent {

  SUBSCRIBED,
  CHANGED,
  ENDED,
}

/** Events invalidate the gallery. Only an HTTP listing can replace its files. */
internal class TransferEvents(root: HttpUrl, client: OkHttpClient = transferHttp) {

  companion object {

    val shared by lazy {
      TransferEvents(apiBase, transferHttp.newBuilder().pingInterval(30, TimeUnit.SECONDS).build())
    }
  }

  private val socket = EventSocket(root, client)

  fun watch(id: String, secure: Boolean) = watch(id, secure, null)

  // The private scope also covers uploads, remote removal and expiry.
  fun receipts(link: TransferLink, token: String) = watch(link.id, link.secure, token)

  private fun watch(id: String, secure: Boolean, token: String?): Flow<TransferEvent> = flow {
    val kind = if (token == null) "transfer" else "receipt"
    val scope = JSONObject().put("kind", kind).put("id", id)
      .put("mode", if (secure) "secure" else "standard")
    var backoff = 1_000L
    val events = session(scope, token, "$kind.changed")
      .onEach { backoff = 1_000L }
      .catch { cause ->
        if (cause !is TransferUnavailable) throw cause
        emit(TransferEvent.ENDED)
      }
      .retryWhen { cause, _ ->
        if (cause !is IOException) return@retryWhen false
        delay(backoff)
        backoff = minOf(backoff * 2, 16_000L)
        true
      }
    emitAll(events)
  }

  // A new subscription establishes its own epoch and revision, including after a reconnect.
  private fun session(
    scope: JSONObject,
    token: String?,
    change: String,
  ): Flow<TransferEvent> = flow {
    var epoch: String? = null
    var revision = -1L
    socket.subscribe(scope, token).collect { frame ->
      val type = frame.opt("type")
      // Only HTTP can tell whether the grant outlived a rejected ticket.
      if (type == "error") throw IOException("Subscription rejected")
      val current = frame.opt("epoch") as? String
      val next = when (val value = frame.opt("rev")) {
        is Long -> value
        is Int -> value.toLong()
        else -> -1L
      }
      if (current.isNullOrEmpty() || next !in 0L..9_007_199_254_740_991L) {
        throw IOException("Invalid event revision")
      }

      val event = when {
        epoch == null && type == "subscribed" -> TransferEvent.SUBSCRIBED
        current != epoch -> throw IOException("Unexpected event epoch")
        type == "scope.ended" && next < revision -> return@collect
        type == "scope.ended" -> throw TransferUnavailable()
        type != change -> throw IOException("Unexpected transfer event")
        next <= revision -> return@collect
        else -> TransferEvent.CHANGED
      }
      epoch = current
      revision = next
      emit(event)
    }
  }
}
