package cc.snapcopy.app

import cc.snapcopy.app.data.TransferEvent
import cc.snapcopy.app.data.TransferEvents
import cc.snapcopy.app.data.TransferLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TransferEventsTest {
    private val server = MockWebServer()
    private val messages = Channel<Pair<WebSocket, JSONObject>>(Channel.UNLIMITED)
    private val root by lazy { server.url("/api/v2/") }
    private val events by lazy { TransferEvents(root) }

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun ticketResponse(letter: Char, expires: String = "2099-01-01T00:00:00Z"): MockResponse {
        val token = letter.toString().repeat(43)
        return MockResponse.Builder().body("""{"ticket":"$token","expiresAt":"$expires"}""").build()
    }

    private fun socketResponse() = MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            messages.trySend(webSocket to JSONObject(text))
        }
    }).build()

    private suspend fun subscription(letter: Char): Pair<WebSocket, String> {
        val (socket, message) = messages.receive()
        assertEquals(1, message.getInt("v"))
        assertEquals("subscribe", message.getString("type"))
        assertEquals(letter.toString().repeat(43), message.getString("ticket"))
        return socket to message.getString("sub")
    }

    private fun WebSocket.event(sub: String, type: String, rev: Int, epoch: String = "a") {
        assertTrue(send("""{"v":1,"type":"$type","sub":"$sub","epoch":"$epoch","rev":$rev}"""))
    }

    @Test
    fun concurrentScopesShareOneSocketAndRetireIndependently() = runBlocking {
        withTimeout(7000) {
            server.enqueue(ticketResponse('a'))
            server.enqueue(socketResponse())
            server.enqueue(ticketResponse('b'))
            val first = async { events.watch("one", false).take(2).toList() }
            val (socket, one) = subscription('a')
            socket.event(one, "subscribed", 3)
            val second = async { events.watch("two", true).toList() }
            val (shared, two) = subscription('b')
            assertSame(socket, shared)
            assertNotEquals(one, two)
            shared.event(two, "subscribed", 1)
            socket.event(one, "transfer.changed", 4)
            assertEquals(listOf(TransferEvent.SUBSCRIBED, TransferEvent.CHANGED), first.await())

            val (_, retired) = messages.receive()
            assertEquals("unsubscribe", retired.getString("type"))
            assertEquals(one, retired.getString("sub"))
            socket.event(one, "transfer.changed", 5)
            socket.event(two, "transfer.changed", 0)
            socket.event(two, "transfer.changed", 1)
            socket.event(two, "transfer.changed", 2)
            socket.event(two, "scope.ended", 3)
            assertEquals(
                listOf(TransferEvent.SUBSCRIBED, TransferEvent.CHANGED, TransferEvent.ENDED),
                second.await(),
            )
            assertEquals(3, server.requestCount)
            val standard = server.takeRequest()
            assertEquals("/api/v2/event-tickets", standard.target)
            assertEquals("standard", JSONObject(standard.body!!.utf8()).getString("mode"))
            assertEquals("/api/v2/events", server.takeRequest().target)
            val secure = JSONObject(server.takeRequest().body!!.utf8())
            assertEquals("secure", secure.getString("mode"))
            assertEquals("two", secure.getString("id"))
        }
    }

    @Test
    fun senderUsesOnlyThePrivateScopeForFileChangesAndReceipts() = runBlocking {
        val reader = "r".repeat(43)
        server.enqueue(ticketResponse('a'))
        server.enqueue(socketResponse())
        withTimeout(7000) {
            val updates = async { events.receipts(TransferLink("upload"), reader).toList() }
            val (socket, receipt) = subscription('a')
            socket.event(receipt, "subscribed", 1)
            socket.event(receipt, "receipt.changed", 2)
            socket.event(receipt, "scope.ended", 1)
            socket.event(receipt, "receipt.changed", 3)
            socket.event(receipt, "scope.ended", 3)
            assertEquals(
                listOf(TransferEvent.SUBSCRIBED, TransferEvent.CHANGED, TransferEvent.CHANGED, TransferEvent.ENDED),
                updates.await(),
            )
            assertEquals(2, server.requestCount)
            val request = server.takeRequest()
            assertEquals("receipt", JSONObject(request.body!!.utf8()).getString("kind"))
            assertEquals("Bearer $reader", request.headers["Authorization"])
            assertEquals(null, server.takeRequest().headers["Authorization"])
        }
    }

    @Test
    fun disconnectUsesAFreshTicketAndAcceptsANewEpoch() = runBlocking {
        withTimeout(7000) {
            server.enqueue(ticketResponse('a'))
            server.enqueue(socketResponse())
            server.enqueue(ticketResponse('b'))
            server.enqueue(socketResponse())
            val updates = async { events.watch("one", false).take(3).toList() }
            val (first, id) = subscription('a')
            first.event(id, "subscribed", 42)
            first.close(1001, "restart")
            val (next, sub) = subscription('b')
            next.event(sub, "subscribed", 0, "new")
            next.event(sub, "transfer.changed", 1, "new")
            assertEquals(
                listOf(TransferEvent.SUBSCRIBED, TransferEvent.SUBSCRIBED, TransferEvent.CHANGED),
                updates.await(),
            )
            assertEquals(4, server.requestCount)
        }
    }

    @Test
    fun wrongEpochRestartsTheSubscriptionWithoutApplyingTheStaleFrame() = runBlocking {
        withTimeout(7000) {
            server.enqueue(ticketResponse('a'))
            server.enqueue(socketResponse())
            server.enqueue(ticketResponse('b'))
            server.enqueue(socketResponse())
            val updates = async { events.watch("one", false).toList() }
            val (first, id) = subscription('a')
            first.event(id, "subscribed", 1)
            first.event(id, "transfer.changed", 2, "wrong")
            val (second, replacement) = subscription('b')
            second.event(replacement, "subscribed", 0, "new")
            second.event(replacement, "scope.ended", 1, "new")
            assertEquals(
                listOf(TransferEvent.SUBSCRIBED, TransferEvent.SUBSCRIBED, TransferEvent.ENDED),
                updates.await(),
            )
        }
    }

    @Test
    fun unsafeRevisionCannotEndAValidScope() = runBlocking {
        withTimeout(7000) {
            server.enqueue(ticketResponse('a'))
            server.enqueue(socketResponse())
            server.enqueue(MockResponse.Builder().code(410).build())
            val updates = async { events.watch("one", false).toList() }
            val (socket, id) = subscription('a')
            socket.event(id, "subscribed", 1)
            socket.send("""{"v":1,"sub":"$id","type":"scope.ended","epoch":"a","rev":9007199254740992}""")
            assertEquals(listOf(TransferEvent.SUBSCRIBED, TransferEvent.ENDED), updates.await())
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun expiredAndDeniedTicketsRetryUntilHttpEndsAccess() = runBlocking {
        withTimeout(7000) {
            server.enqueue(ticketResponse('a', "2001-01-01T00:00:00Z"))
            server.enqueue(ticketResponse('b'))
            server.enqueue(socketResponse())
            val updates = async { events.watch("one", true).toList() }
            val (socket, sub) = subscription('b')
            server.enqueue(MockResponse.Builder().code(401).build())
            socket.send("""{"v":1,"sub":"$sub","type":"error","code":"DENIED"}""")
            assertEquals(listOf(TransferEvent.ENDED), updates.await())
            assertEquals(4, server.requestCount)
            server.enqueue(MockResponse.Builder().code(410).build())
            assertEquals(listOf(TransferEvent.ENDED), events.watch("two", false).toList())
            assertEquals(5, server.requestCount)
        }
    }

    @Test
    fun stoppingWhileWaitingForATicketCancelsHttpWithoutOpeningASocket() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun requestHeadersEnd(call: Call, request: Request) {
                started.complete(Unit)
            }

            override fun canceled(call: Call) {
                cancelled.complete(Unit)
            }
        }).build()
        withTimeout(5000) {
            val watcher = launch { TransferEvents(root, client).watch("one", false).first() }
            try {
                started.await()
                watcher.cancelAndJoin()
                cancelled.await()
            } finally {
                server.enqueue(ticketResponse('a'))
            }
            assertTrue(server.requestCount <= 1)
        }
    }
}
