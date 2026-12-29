package cc.snapcopy.app

import cc.snapcopy.app.data.ReverseApi
import cc.snapcopy.app.data.ReverseError
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.UploadFile
import cc.snapcopy.app.data.transferLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

class ReverseCopyTest {
    private val id = "00000000-0000-4000-8000-000000000001"
    private val token = "t".repeat(43)
    private val url = "https://snapcopy.cc/send/$id#$token"
    private val window = "\"serverTime\":\"2020-01-01T00:00:00Z\",\"expiresAt\":\"2020-01-01T00:10:00Z\""
    private fun response(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()
    private fun status(readable: Boolean) = response("""{$window,"readable":$readable}""")

    private fun withSender(
        vararg responses: MockResponse,
        test: suspend (MockWebServer, Sender, MutableStateFlow<GalleryState>) -> Unit,
    ) = runBlocking {
        MockWebServer().use { server ->
            responses.forEach(server::enqueue)
            server.start()
            val state = MutableStateFlow(GalleryState())
            val sender = Sender(this, state, ReverseApi(server.url("/api/v2/"))) {}
            try {
                test(server, sender, state)
            } finally {
                sender.close()
            }
        }
    }

    private suspend fun MutableStateFlow<GalleryState>.await(predicate: (GalleryState) -> Boolean) =
        withTimeout(5000) { first(predicate) }

    @Test
    fun privateLinksRequireTheExactOriginPathUuidAndFragment() {
        for (path in listOf("send", "secure/send")) {
            val valid = url.replace("/send/", "/$path/")
            val link = requireNotNull(transferLink(valid))
            assertEquals(id, link.id)
            assertEquals(token, link.grant?.token)
            assertEquals(path.startsWith("secure"), link.secure)
            assertFalse(link.toString().contains(token))
            for (invalid in listOf(
                valid.replace("https:", "http:"),
                valid.replace(".cc/", ".cc.example/"),
                valid.replace("snapcopy", "me@snapcopy"),
                valid.replace(".cc/", ".cc:8443/"),
                valid.replace(id, id.replace("4000", "6000")),
                valid.replace(id, "$id/"),
                valid.replace("#", "?token="),
                valid.replace("#", "?key=x#"),
                valid.substringBefore('#'), valid.dropLast(1), valid + "x", valid.dropLast(1) + "/",
            )) assertNull(transferLink(invalid))
        }
    }

    @Test
    fun aNewScanAfterClosingStartsWithAFreshCheckAndAllowsRetry() = withSender(
        status(false),
        response("", 503),
        status(false),
    ) { _, sender, state ->
        val link = requireNotNull(transferLink(url))
        sender.open(link)
        state.await { it.send?.deadline != null }
        sender.close()
        sender.open(link)
        assertTrue(state.value.loading)
        val failed = state.await { !it.loading }
        assertTrue(failed.listError != null)
        assertFalse(sender.startPicker())
        sender.checkLink()
        val ready = state.await { it.send?.deadline != null }
        assertNull(ready.listError)
        assertTrue(sender.startPicker())
    }

    @Test
    fun choosingAndTogglingOnlyStagesFilesAndRetryKeepsCompletedUploads() = withSender(
        status(false),
        status(false),
        response("""{"slug":"YQ"}"""),
        response("""{"code":"FILE_TOO_LARGE"}""", 413),
        status(true),
        response("""{"slug":"Yg"}"""),
    ) { server, sender, state ->
        sender.open(requireNotNull(transferLink(url)))
        val ready = state.await { it.send?.deadline != null }
        assertTrue(ready.send!!.deadline!! > Instant.now().plusSeconds(500))
        assertTrue(sender.startPicker())
        sender.picked(listOf("a", "b", "c", "a").map { key ->
            { UploadFile(TransferFile(key, "sample.txt", null, null), key) { key.byteInputStream() } }
        })
        val staged = state.await { !it.locked }
        assertEquals(listOf("sample.txt", "sample (1).txt", "sample (2).txt"), staged.files.map { it.filename })
        assertEquals(setOf("a", "b", "c"), staged.selected)
        assertEquals(1, server.requestCount)
        state.value = staged.copy(selected = setOf("a", "b"))
        sender.upload()
        val done = state.await { !it.locked }
        assertEquals(SaveResult.Sent, done.results["a"])
        assertTrue(done.results["b"] is SaveResult.Failed)
        assertEquals(1, done.ignoredCount)
        sender.upload()
        val retried = state.await { !it.locked }
        assertEquals(mapOf("a" to SaveResult.Sent, "b" to SaveResult.Sent), retried.results)
        assertEquals(6, server.requestCount)
        val requests = List(6) { server.takeRequest() }
        requests.forEach {
            assertEquals("Bearer $token", it.headers["Authorization"])
            assertFalse(it.target.contains(token))
            assertEquals(
                if (it.method == "GET") "/api/v2/receive/$id?mode=standard" else "/api/v2/upload/$id",
                it.target
            )
        }
        assertEquals(listOf("GET", "GET", "POST", "POST", "GET", "POST"), requests.map { it.method })
        for (index in listOf(3, 5)) {
            val payload = requests[index].body!!.utf8()
            assertTrue(payload.contains("name=\"file\"; filename=\"sample (1).txt\""))
            assertTrue(payload.contains("\r\n\r\nb\r\n"))
        }
    }

    @Test
    fun failedUploadKeepsProgressIndeterminateForRemainingFiles() = withSender(
        status(false),
        status(false),
        response("", 413),
        response("""{"slug":"Yg"}"""),
        response("""{"slug":"Yw"}"""),
    ) { _, sender, state ->
        sender.open(requireNotNull(transferLink(url)))
        state.await { it.send?.deadline != null }
        assertTrue(sender.startPicker())
        val starts = mutableListOf<BatchProgress>()
        sender.picked(listOf("a", "b", "c").map { key ->
            {
                UploadFile(TransferFile(key, "$key.txt", 1L, null), key) {
                    starts.add(requireNotNull(state.value.progress))
                    key.byteInputStream()
                }
            }
        })
        state.await { !it.locked }
        sender.upload()
        val done = state.await { !it.locked }
        assertEquals(listOf(0f, null, null), starts.map { it.fraction })
        assertEquals(1, starts.last().saved)
        assertEquals(1, starts.last().failed)
        assertTrue(done.retryFailed)
        assertEquals(listOf("a"), done.batchTargets(done.retryFailed).map { it.slug })
    }

    @Test
    fun secureManifestRetriesAndClosedLinksStayBoundToTheOriginalId() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response("", 201))
            server.enqueue(response("", 204))
            server.enqueue(response("", 409))
            server.enqueue(response("", 404))
            server.start()
            val api = ReverseApi(server.url("/api/v2/"))
            val link = requireNotNull(transferLink(url.replace("/send/", "/secure/send/")))
            val manifest = JSONObject().put("version", 2)
            repeat(2) { api.publish(link, manifest) }
            val conflict = runCatching { api.publish(link, manifest) }.exceptionOrNull()
            assertEquals(409, (conflict as ReverseError).status)
            val closed = runCatching { api.check(link) }.exceptionOrNull()
            assertTrue((closed as ReverseError).ended)
            repeat(3) {
                val request = server.takeRequest()
                assertEquals("PUT", request.method)
                assertEquals("/api/v2/secure/manifest/$id", request.target)
                assertEquals("Bearer $token", request.headers["Authorization"])
                assertEquals(manifest.toString(), request.body!!.utf8())
            }
            assertEquals("/api/v2/receive/$id?mode=secure", server.takeRequest().target)
        }
    }

    @Test
    fun aClosedLinkDoesNotSendStagedBytesOrCreateAnotherTransfer() = withSender(
        status(false),
        response("", 404),
    ) { server, sender, state ->
        sender.open(requireNotNull(transferLink(url)))
        state.await { it.send?.deadline != null }
        assertTrue(sender.startPicker())
        sender.picked(listOf({
            UploadFile(TransferFile("a", "a", 1, null), "a") { error("Unexpected read") }
        }))
        state.await { !it.locked }
        sender.upload()
        val ended = state.await { it.send == null }
        assertTrue(ended.files.isEmpty())
        assertTrue(ended.notice!!.contains("unavailable"))
        assertEquals(2, server.requestCount)
        repeat(2) { assertEquals("GET", server.takeRequest(1, TimeUnit.SECONDS)?.method) }
    }
}
