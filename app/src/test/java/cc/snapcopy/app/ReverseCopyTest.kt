package cc.snapcopy.app

import cc.snapcopy.app.data.ReverseApi
import cc.snapcopy.app.data.ReverseError
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.UploadFile
import cc.snapcopy.app.data.transferLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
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
    private val firstUuid = "a0000000-0000-4000-8000-000000000002"
    private val secondUuid = "b0000000-0000-4000-8000-000000000003"
    private val token = "t".repeat(43)
    private val url = "https://snapcopy.cc/send/$id#$token"
    private val window = "\"serverTime\":\"2020-01-01T00:00:00Z\",\"expiresAt\":\"2020-01-01T00:10:00Z\""
    private fun response(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()
    private fun status(readable: Boolean) = response("""{$window,"readable":$readable}""")

    private fun withReadySender(
        vararg responses: MockResponse,
        test: suspend (MockWebServer, Sender, MutableStateFlow<GalleryState>) -> Unit,
    ) = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(status(false))
            responses.forEach(server::enqueue)
            server.start()
            val state = MutableStateFlow(GalleryState())
            val sender = Sender(this, state, ReverseApi(server.url("/api/v2/"))) {}
            try {
                sender.open(requireNotNull(transferLink(url)))
                state.await { it.send?.deadline != null }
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
    fun cancellingAnUploadKeepsAcknowledgedFilesAndLeavesTheRestSelected() = withReadySender(
        status(false),
        response("""{"uuid":"$firstUuid"}"""),
    ) { server, sender, state ->
        assertTrue(sender.startPicker())
        sender.picked(listOf("a", "b", "c").associateWith { key ->
            { UploadFile(TransferFile(null, "$key.txt", 1, null, localKey = key)) { key.byteInputStream() } }
        })
        state.await { !it.locked }
        sender.upload()
        // Hold the second acknowledgement until cancellation interrupts the pending request.
        try {
            withTimeout(5000) {
                while (server.requestCount < 4) delay(10)
            }
            sender.cancel()
            val cancelled = state.await { !it.locked }
            assertEquals(mapOf("a" to SaveResult.Sent), cancelled.results)
            assertEquals(setOf("b", "c"), cancelled.selected)
            assertFalse(cancelled.retryFailed)
            assertNull(cancelled.notice)
            assertEquals(4, server.requestCount)
        } finally {
            server.enqueue(response("""{"uuid":"$secondUuid"}"""))
        }
    }

    @Test
    fun aNewScanAfterClosingStartsWithAFreshCheckAndAllowsRetry() = withReadySender(
        response("", 503),
        status(false),
    ) { _, sender, state ->
        val link = requireNotNull(transferLink(url))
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
    fun choosingAndTogglingOnlyStagesFilesAndRetryKeepsCompletedUploads() = withReadySender(
        status(false),
        response("""{"uuid":"$firstUuid"}"""),
        response("""{"code":"FILE_TOO_LARGE"}""", 413),
        status(true),
        response("""{"uuid":"$secondUuid"}"""),
    ) { server, sender, state ->
        assertTrue(state.value.send!!.deadline!! > Instant.now().plusSeconds(500))
        assertTrue(sender.startPicker())
        sender.picked(listOf("a", "b", "c", "a").associateWith { key ->
            { UploadFile(TransferFile(null, "sample.txt", null, null, localKey = key)) { key.byteInputStream() } }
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
    fun addingDocumentsSkipsStagedProvidersAndRetriesOnlyUnavailableSelections() = withReadySender(
        status(false), response("""{"uuid":"$firstUuid"}"""),
    ) { _, sender, state ->
        val reads = mutableListOf<String>()
        fun document(id: String): () -> UploadFile = {
            reads.add(id)
            UploadFile(TransferFile(null, "notes.txt", 1, null, localKey = id)) { id.byteInputStream() }
        }

        assertTrue(sender.startPicker())
        sender.picked(mapOf("a" to document("a"), "b" to document("b")))
        val staged = state.await { !it.locked }
        state.value = staged.copy(selected = setOf("a"))
        sender.upload()
        state.await { !it.locked }

        assertTrue(sender.startPicker())
        sender.picked(mapOf("a" to document("a"), "c" to { throw IllegalStateException() }))
        assertTrue(state.await { !it.locked }.notice!!.contains("couldn’t be opened"))
        assertTrue(sender.startPicker())
        sender.picked(mapOf("b" to document("b"), "c" to document("c")))
        val updated = state.await { !it.locked }
        assertEquals(listOf("a", "b", "c"), reads)
        assertEquals(listOf("notes.txt", "notes (1).txt", "notes (2).txt"), updated.files.map { it.filename })
        assertEquals(mapOf("a" to SaveResult.Sent), updated.results)
        assertEquals(setOf("c"), updated.selected)
        assertEquals(1, updated.ignoredCount)
        assertNull(updated.notice)

        assertTrue(sender.startPicker())
        sender.picked(emptyMap())
        assertEquals(updated, state.value)
        assertTrue(sender.startPicker())
        sender.pickerUnavailable()
        assertFalse(state.value.locked)
        assertTrue(state.value.notice!!.contains("file picker"))
        assertEquals(updated.files, state.value.files)
    }

    @Test
    fun failedAcknowledgementsRetryTheSameLocalRowUntilAValidUuidArrives() = withReadySender(
        status(false), response("""{"filename":"a.txt"}"""),
        status(true), response("""{"uuid":"bad"}"""),
        status(true), response("""{"uuid":"${firstUuid.uppercase()}"}"""),
        status(true), MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build(),
        status(true), response("""{"uuid":"$secondUuid","filename":"a.txt"}"""),
    ) { server, sender, state ->
        assertTrue(sender.startPicker())
        val row = TransferFile(null, "a.txt", 1, null, localKey = "selection")
        sender.picked(mapOf("document" to { UploadFile(row) { "a".byteInputStream() } }))
        state.await { !it.locked }
        repeat(4) {
            sender.upload()
            val failed = state.await { !it.locked }
            assertTrue(failed.results[row.key] is SaveResult.Failed)
            assertEquals(listOf(row), failed.batchTargets(failed.retryFailed))
        }
        sender.upload()
        val sent = state.await { !it.locked }
        assertNull(sent.files.single().uuid)
        assertEquals(mapOf(row.key to SaveResult.Sent), sent.results)
        assertEquals(11, server.requestCount)
        val uploads = List(11) { server.takeRequest() }.filter { it.method == "POST" }
        assertEquals(5, uploads.size)
        for (request in uploads) {
            assertEquals("/api/v2/upload/$id", request.target)
            assertTrue(request.body!!.utf8().contains("filename=\"a.txt\""))
        }
    }

    @Test
    fun failedUploadKeepsProgressIndeterminateForRemainingFiles() = withReadySender(
        status(false),
        response("", 413),
        response("""{"uuid":"$secondUuid"}"""),
        response("""{"uuid":"$firstUuid"}"""),
    ) { _, sender, state ->
        assertTrue(sender.startPicker())
        val starts = mutableListOf<BatchProgress>()
        sender.picked(listOf("a", "b", "c").associateWith { key ->
            {
                UploadFile(TransferFile(null, "$key.txt", 1L, null, localKey = key)) {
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
        assertEquals(listOf("a"), done.batchTargets(done.retryFailed).map { it.key })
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
    fun aClosedLinkDoesNotSendStagedBytesOrCreateAnotherTransfer() = withReadySender(
        response("", 404),
    ) { server, sender, state ->
        assertTrue(sender.startPicker())
        sender.picked(mapOf("a" to {
            UploadFile(TransferFile(null, "a", 1, null, localKey = "a")) { error("Unexpected read") }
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
