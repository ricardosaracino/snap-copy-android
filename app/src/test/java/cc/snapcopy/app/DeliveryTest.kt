package cc.snapcopy.app

import cc.snapcopy.app.data.DeliveryChanged
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.InvalidTransferException
import cc.snapcopy.app.data.SaveOutcome
import cc.snapcopy.app.data.StandardApi
import cc.snapcopy.app.data.TransferEvents
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant

class DeliveryTest {
    private val id = "1ce81d67-d09c-4fe9-a44f-540363f97001"
    private val uuid = "cadb6aad-c0f3-4d9c-90f1-9f34c107a217"
    private val lease = "a".repeat(43)
    private val expires = "2099-01-01T00:00:00Z"
    private val file = TransferFile(uuid, "a", 3, null, Instant.parse(expires), burn = true)
    private val claim = "X-Snap-Copy-Claim"
    private val flag = "X-Snap-Copy-Burn"
    private val path = "/api/v2/transfer/$id/claim/$uuid"

    private fun original() = MockResponse.Builder().addHeader(claim, lease).addHeader(flag, "1")

    @Test
    fun validateFlagsAndConfirmOnlyAfterPublishingWithTheSameClaimOnRetry() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            var writes = 0
            val api = StandardApi({ _, _, input, size, requests, progress ->
                requests.copyOriginal(input, ByteArrayOutputStream(), size, progress)
                assertEquals(2, server.requestCount)
                writes++
            }, server.url("/api/v2/"))
            val entry = """{"uuid":"$uuid","filename":"a","burn":true,"size":3,"expiresAt":"$expires"}"""
            server.enqueue(MockResponse.Builder().body("""{"files":[$entry]}""").build())
            server.enqueue(original().chunkedBody("abc", 2).build())
            server.enqueue(MockResponse.Builder().code(503).build())
            server.enqueue(MockResponse.Builder().body("""{"burned":true}""").build())
            val listed = api.list(id, TransferRequests()).single()
            assertEquals(file, listed)
            val result = api.save(id, listed, Destination.Downloads, TransferRequests { assertEquals(listed, it) }) {}
            assertEquals(SaveOutcome.BURNED, result)
            assertEquals(1, writes)
            repeat(2) { assertNull(server.takeRequest().headers[claim]) }
            repeat(2) {
                val post = server.takeRequest()
                assertEquals("POST", post.method)
                assertEquals("$path/confirm", post.target)
                assertEquals(lease, post.headers[claim])
                assertNull(post.headers["Authorization"])
            }
        }
    }

    @Test
    fun rejectMissingBurnAndIncompleteOriginalMetadata() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = StandardApi({ _, _, _, _, _, _ -> error("Unexpected write") }, server.url("/"))
            for (json in listOf(
                """{"files":[{"uuid":"$uuid","size":3,"expiresAt":"$expires"}]}""",
                """{"files":[{"uuid":"$uuid","burn":false,"size":3}]}""",
                """{"files":[{"uuid":"$uuid","burn":true,"expiresAt":"$expires"}]}""",
            )) {
                server.enqueue(MockResponse.Builder().body(json).build())
                val error = runCatching { api.list(id, TransferRequests()) }.exceptionOrNull()
                assertTrue(error is InvalidTransferException)
            }
        }
    }

    @Test
    fun releaseKnownClaimsOnChangedSettingsTruncationFailedPublicationAndCancellation() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            var writes = 0
            val api = StandardApi({ _, _, input, size, requests, progress ->
                writes++
                requests.copyOriginal(input, ByteArrayOutputStream(), size, progress)
                throw IOException("Provider rejected publication")
            }, server.url("/api/v2/"))
            val responses = listOf(
                MockResponse.Builder().addHeader(claim, lease).body("abc"),
                original().chunkedBody("ab", 1),
                original().body("abc"),
                original().body("abc"),
                original().code(206).body("abc"),
            )
            responses.forEachIndexed { index, response ->
                server.enqueue(response.build())
                server.enqueue(MockResponse.Builder().code(204).build())
                val requests = TransferRequests()
                val error = runCatching {
                    api.save(id, file, Destination.Downloads, requests) { if (index == 3) requests.cancel() }
                }.exceptionOrNull()
                assertTrue(error != null)
                if (index == 0) assertTrue(error is DeliveryChanged)
                assertEquals("GET", server.takeRequest().method)
                val release = server.takeRequest()
                assertEquals("DELETE", release.method)
                assertEquals(path, release.target)
                assertEquals(lease, release.headers[claim])
            }
            assertEquals(3, writes)
        }
    }

    @Test
    fun missingGrantBlocksSaveButAnUnconfirmedReceiptKeepsLocalSuccess() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            var writes = 0
            val api = StandardApi({ _, _, input, _, _, _ ->
                assertEquals(3, input.readBytes().size)
                writes++
            }, server.url("/api/v2/"))
            val normal = file.copy(burn = false)
            server.enqueue(MockResponse.Builder().body("abc").build())
            val result = runCatching { api.save(id, normal, Destination.Downloads, TransferRequests()) {} }
            assertTrue(result.exceptionOrNull() is DeliveryChanged)
            server.enqueue(MockResponse.Builder().addHeader(claim, lease).body("abc").build())
            server.enqueue(MockResponse.Builder().code(410).build())
            assertEquals(SaveOutcome.UNCONFIRMED, api.save(id, normal, Destination.Downloads, TransferRequests()) {})
            assertEquals(1, writes)
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun subscribeToTransferChangesAndIgnoreOldRevisions() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("""{"ticket":"$lease","expiresAt":"$expires"}""").build())
            server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (!text.contains(lease)) return
                    fun event(type: String, rev: Int) {
                        webSocket.send("""{"v":1,"sub":"1","type":"$type","rev":$rev,"epoch":"e"}""")
                    }
                    event("subscribed", 2)
                    event("transfer.changed", 1)
                    event("transfer.changed", 3)
                }
            }).build())
            val events = TransferEvents(server.url("/api/v2/"))
            withTimeout(5000) { events.watch(id, true).take(2).toList() }
            assertEquals("/api/v2/event-tickets", server.takeRequest().target)
            assertEquals("/api/v2/events", server.takeRequest().target)
        }
    }
}
