package cc.snapcopy.app.data

import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit

/** One connection while at least one foreground scope is subscribed. */
internal class EventSocket(root: HttpUrl, private val client: OkHttpClient) : WebSocketListener() {

  private val tickets = root.newBuilder().addPathSegment("event-tickets").build()
  private val request = Request.Builder().url(root.newBuilder().addPathSegment("events").build())
    .build()

  private class Subscription(val frames: SendChannel<JSONObject>, val timeout: Job)

  // Collectors and OkHttp callbacks can run on different threads.
  private val subscriptions = mutableMapOf<String, Subscription>()
  private var socket: WebSocket? = null
  private var sequence = 0L

  private suspend fun ticket(scope: JSONObject, receiptToken: String?): String {
    val request = Request.Builder().url(tickets).post(scope.body())
    if (receiptToken != null) request.header("Authorization", "Bearer $receiptToken")
    val call = client.newCall(request.build())
    call.timeout().timeout(10, TimeUnit.SECONDS)
    return call.awaitResponse { response ->
      when (response.code) {
        401, 403, 404, 410 -> throw TransferUnavailable()
      }
      if (!response.isSuccessful) throw IOException("Ticket request failed")
      try {
        val body = response.json(maxBytes = 4096)
        val now = response.headers.getDate("Date")?.toInstant() ?: Instant.now()
        if (Instant.parse(body.getString("expiresAt")) <= now) throw IOException("Expired ticket")
        body.getString("ticket").takeIf(grantPattern::matches)
          ?: throw IOException("Invalid ticket")
      } catch (_: JSONException) {
        throw IOException("Invalid ticket response")
      } catch (_: DateTimeParseException) {
        throw IOException("Invalid ticket expiry")
      }
    }
  }

  fun subscribe(scope: JSONObject, receiptToken: String?): Flow<JSONObject> = callbackFlow {
    val grant = ticket(scope, receiptToken)
    val timeout = launch {
      delay(10_000)
      close(IOException("Subscription timed out"))
    }
    val subscription = Subscription(channel, timeout)
    val id = attach(subscription, grant)
    awaitClose {
      timeout.cancel()
      detach(id, subscription)
    }
  }

  @Synchronized
  private fun attach(subscription: Subscription, grant: String): String {
    val active = socket ?: client.newWebSocket(request, this).also { socket = it }
    val id = (++sequence).toString()
    subscriptions[id] = subscription
    // OkHttp queues the first message until the upgrade completes.
    if (!active.send("""{"v":1,"type":"subscribe","sub":"$id","ticket":"$grant"}""")) {
      disconnect(active)
    }
    return id
  }

  @Synchronized
  private fun detach(id: String, subscription: Subscription) {
    if (subscriptions[id] !== subscription) return
    subscriptions.remove(id)
    val active = socket ?: return
    if (subscriptions.isEmpty() || !active.send("""{"v":1,"type":"unsubscribe","sub":"$id"}""")) {
      disconnect(active)
    }
  }

  override fun onMessage(webSocket: WebSocket, text: String) {
    if (text.length > 4096 || text.toByteArray().size > 4096) return disconnect(webSocket)
    val frame = try {
      JSONObject(text)
    } catch (_: JSONException) {
      return disconnect(webSocket)
    }
    val id = frame.opt("sub") as? String ?: return disconnect(webSocket)
    if (frame.opt("v") != 1) return disconnect(webSocket)
    val subscription = synchronized(this) {
      if (webSocket !== socket) return
      subscriptions[id] ?: return // A late frame for a retired subscription.
    }
    subscription.timeout.cancel()
    if (subscription.frames.trySend(frame).isFailure) {
      // A fresh subscription reconciles missed frames through HTTP.
      subscription.frames.close(IOException("Event queue full"))
    }
  }

  override fun onMessage(webSocket: WebSocket, bytes: ByteString) = disconnect(webSocket)

  override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
    disconnect(webSocket)

  override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = disconnect(webSocket)

  @Synchronized
  private fun disconnect(active: WebSocket) {
    if (active !== socket) return
    socket = null
    sequence = 0L
    val retired = subscriptions.values.toList()
    subscriptions.clear()
    active.cancel()
    retired.forEach { it.frames.close(IOException("Event connection closed")) }
  }
}
