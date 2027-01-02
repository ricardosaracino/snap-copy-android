package cc.snapcopy.app

import androidx.compose.ui.unit.dp
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.FileNames
import cc.snapcopy.app.data.InvalidTransferException
import cc.snapcopy.app.data.StandardApi
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.TransferUnavailable
import cc.snapcopy.app.data.outputFilename
import cc.snapcopy.app.data.transferLink
import cc.snapcopy.app.ui.Tile
import cc.snapcopy.app.ui.coverFile
import cc.snapcopy.app.ui.expandedCoverHeight
import cc.snapcopy.app.ui.mosaic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import okio.Buffer
import okio.BufferedSink
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

class ContractTest {
    private val transfer = "1ce81d67-d09c-4fe9-a44f-540363f97001"
    private val uuid = "cadb6aad-c0f3-4d9c-90f1-9f34c107a217"
    private val replacement = "cadb6aad-c0f3-4d9c-90f1-9f34c107a218"

    private val claim = "c".repeat(43)
    private fun originalResponse() = MockResponse.Builder().addHeader("X-Snap-Copy-Claim", claim)
    private fun MockWebServer.confirmation() {
        enqueue(MockResponse.Builder().body("""{"burned":false}""").build())
    }

    @Test
    fun cancelInterruptsABlockedOriginalRead() = runBlocking {
        MockWebServer().use { server ->
            val readStarted = CompletableDeferred<Unit>()
            val releaseBody = CountDownLatch(1)
            val body = object : MockResponseBody {
                override val contentLength = 2L

                override fun writeTo(sink: BufferedSink) {
                    sink.writeByte(7).flush()
                    releaseBody.await(15, TimeUnit.SECONDS)
                    sink.writeByte(8)
                }
            }
            server.enqueue(originalResponse().body(body).build())
            server.enqueue(MockResponse.Builder().code(204).build())
            server.start()
            val requests = TransferRequests()
            val api = StandardApi(
                writer = { _, _, input, _, _, _ ->
                    assertEquals(7, input.read())
                    readStarted.complete(Unit)
                    input.read()
                },
                base = server.url("/api/v2/"),
            )
            val outcome = async(Dispatchers.Default) {
                runCatching {
                    api.save(
                        "batch",
                        TransferFile(uuid, "f.bin", body.contentLength, null),
                        Destination.Downloads,
                        requests
                    ) {}
                }.exceptionOrNull()
            }
            try {
                withTimeout(5.seconds) { readStarted.await() }
                requests.cancel()
                assertTrue(withTimeout(5.seconds) { outcome.await() } is CancellationException)
            } finally {
                releaseBody.countDown()
            }
        }
    }

    @Test
    fun linksDecodeOneSegmentOnce() {
        assertEquals(
            "a/b + %2F",
            transferLink("https://snapcopy.cc/download/a%2Fb%20+%20%252F?x=1#top")?.id
        )
        assertEquals("abc", transferLink("https://snapcopy.cc/download/abc")?.id)
        for (invalid in listOf(
            "http://snapcopy.cc/download/a",
            "https://elsewhere.cc/download/a",
            "https://user@snapcopy.cc/download/a",
            "https://snapcopy.cc:8000/download/a",
            "https://snapcopy.cc/download/",
            "https://snapcopy.cc/download/a/",
            "https://snapcopy.cc/download/a/b",
            "https://snapcopy.cc/download/.",
            "https://snapcopy.cc/download/%2E%2e",
            "https://snapcopy.cc/download/%20",
            "https://snapcopy.cc/download/a%00b",
        )) {
            assertNull(invalid, transferLink(invalid))
        }
    }

    @Test
    fun namesPreserveUnicodeAndFallBackToSafeNames() {
        assertEquals(
            "café+1.jpg",
            outputFilename(
                "attachment; filename=fallback.jpg; filename*=UTF-8''caf%C3%A9+1.jpg",
                "item"
            )
        )
        val longName = "a".repeat(12_000) + ".txt"
        assertEquals(longName, outputFilename("attachment; filename=\"$longName\"", "item"))
        assertEquals(
            "semi;colon.pdf",
            outputFilename("attachment; filename=\"semi;colon.pdf\"", "item")
        )
        assertEquals(
            "safe.txt",
            outputFilename("attachment; filename=safe.txt; filename*=UTF-8''%ZZ", "item")
        )
        assertEquals("name.bin", outputFilename(null, "../name.bin"))
        assertEquals("download", outputFilename(null, ".."))
        assertEquals("fallback.txt", outputFilename("filename*=UTF-8''..; filename=fallback.txt", "listed.txt"))
        assertEquals("listed.txt", outputFilename("filename=.", "folder/listed.txt"))
        assertEquals("a_b.txt", outputFilename(null, "folder\\a\u0000b.txt"))
    }

    @Test
    fun nameCollisionsOnlyReserveSuccessfullyCreatedFiles() {
        val names = FileNames(mutableSetOf("a.pdf", "a (1).pdf", ".notes"))
        assertEquals("a (2).pdf", names.create("a.pdf") { it })
        assertEquals(".notes (1)", names.create(".notes") { it })
        assertThrows(IOException::class.java) {
            names.create("a.pdf") { throw IOException("Creation failed") }
        }
        assertEquals("a (3).pdf", names.create("a.pdf") { it })
        assertEquals("a (4).pdf", names.create("a (4).pdf") { it })
        assertEquals("a (5).pdf", names.create("a.pdf") { it })
    }

    @Test
    fun expandedCoverFitsShortAndTallScreensAndRespectsTheCollapsedHeader() {
        assertEquals(224.dp, expandedCoverHeight(360.dp, 640.dp, 88.dp))
        assertEquals(300.dp, expandedCoverHeight(400.dp, 900.dp, 88.dp))
        assertEquals(96.dp, expandedCoverHeight(640.dp, 240.dp, 96.dp))
    }

    @Test
    fun mosaicAndCoverFollowApiOrder() {
        val doc = TransferFile("doc", "notes.txt", 248, null)
        val files = listOf(doc) + listOf("a", "b", "wide", "wider", "last").map {
            TransferFile(it, "$it.jpg", 1, it)
        }
        val shapes = files.drop(1).zip(listOf(.6f, .7f, 1.4f, 2f, 1f)).toMap()
        val firstFailed = shapes + (files[1] to 0f)
        assertEquals("a", coverFile(files, shapes)?.key)
        assertEquals("b", coverFile(files, firstFailed)?.key)
        val failedAspects = files.associateWith { 0f }
        assertNull(coverFile(files, failedAspects))
        val tiles = mosaic(files, shapes, 2)
        assertEquals(files, tiles.map(Tile::file))
        assertEquals(listOf(1, 1, 2, 2, 2, 2), tiles.map(Tile::span))
        assertEquals(1.6f, tiles[0].rowRatio, .001f)
        assertEquals(tiles[0].rowRatio, tiles[1].rowRatio, 0f)
        val withFailedPreview = mosaic(files, firstFailed, 3)
        assertEquals(
            listOf(1, 1, 1),
            withFailedPreview.asSequence().take(3).map { (val span) -> span }.toList()
        )
        assertEquals(2.7f, withFailedPreview[1].rowRatio, .001f)
        assertEquals(
            listOf(1, 1, 1),
            mosaic(
                files.filter { it.key in setOf("a", "b", "last") },
                shapes,
                3
            ).map(Tile::span)
        )
    }

    @Test
    fun rejectsAmbiguousFileListsAndIgnoresExternalPreviews() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = StandardApi(
                { _, _, _, _, _, _ -> fail("Listing must not write files") },
                server.url("/api/v2/")
            )
            val entry = """{"burn":false,"uuid":"$uuid","filename":"a.jpg","size":1,"expiresAt":"2099-01-01T00:00:00Z"}"""
            for (entries in listOf(
                "$entry,$entry", """{"burn":false,"uuid":".."}""", """{"burn":false,"uuid":" "}""",
                """{"burn":false,"uuid":null}""", """{"burn":false,"uuid":1}""", """{"filename":"a.jpg"}""", "{}",
                """{"burn":false,"uuid":"${uuid.uppercase()}"}""", """{"burn":false,"uuid":"1-2-3-4-5"}""",
                """{"burn":false,"uuid":"$uuid/other"}""", """{"burn":false,"uuid":"${uuid.replace("-4d9c", "-1d9c")}"}""",
                """{"burn":false,"uuid":"${uuid.replace("-90f1", "-30f1")}"}""",
                """$entry,{"burn":false,"uuid":"$uuid","filename":"different.jpg"}""",
            )) {
                server.enqueue(MockResponse.Builder().body("""{"files":[$entries]}""").build())
                val error = runCatching { api.list(transfer, TransferRequests()) }.exceptionOrNull()
                assertTrue(entries, error is InvalidTransferException)
            }
            val preview = "/thumbnail/large/$transfer/$uuid"
            for (path in listOf(
                "https://example.com/api/v2$preview", "//example.com$preview",
                "/api/v1$preview", "$preview/extra", "/thumbnail/large/$transfer/$replacement",
                "/thumbnail/large/$replacement/$uuid", "/thumbnail/large/$transfer/a.jpg",
                "${server.url("/")}api/v2$preview?untrusted=1",
            )) {
                val remote = """{"burn":false,"uuid":"$uuid","thumbnailLargeUrl":"$path","size":1,"expiresAt":"2099-01-01T00:00:00Z"}"""
                server.enqueue(MockResponse.Builder().body("""{"files":[$remote]}""").build())
                val file = api.list(transfer, TransferRequests()).single()
                assertNull(path, file.thumbnailUrl)
                assertEquals("download", file.filename)
            }
        }
    }

    @Test
    fun rejectsPartialResponsesAndUsesListedSizeForChunkedBodies() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().code(206).body("abc").build())
            server.enqueue(MockResponse.Builder().code(204).build())
            server.enqueue(originalResponse().body("ab").build())
            server.enqueue(MockResponse.Builder().code(204).build())
            server.enqueue(originalResponse().chunkedBody("abc", 2).build())
            server.confirmation()
            server.start()
            val writes = mutableListOf<Long?>()
            val api = StandardApi({ _, _, input, length, _, _ ->
                writes.add(length)
                assertEquals("abc", input.bufferedReader().readText())
            }, server.url("/api/v2/"))
            val file = TransferFile(uuid, "a.txt", 3, null)
            repeat(3) {
                val error = runCatching {
                    api.save("batch", file, Destination.Downloads, TransferRequests()) {}
                }.exceptionOrNull()
                assertTrue(error is IOException)
                assertTrue(writes.isEmpty())
            }
            api.save("batch", file, Destination.Downloads, TransferRequests()) {}
            assertEquals(listOf(3L), writes)
        }
    }

    @Test
    fun expiryWhileWaitingForHeadersStopsBeforeCreatingAnOutput() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(originalResponse().body("abc").build())
            server.enqueue(MockResponse.Builder().code(204).build())
            server.start()
            val deadline = Instant.parse("2026-12-15T12:00:00Z")
            val api = StandardApi(
                writer = { _, _, _, _, _, _ -> fail("Unexpected write") },
                base = server.url("/api/v2/"),
                now = { if (server.requestCount == 0) deadline.minusSeconds(1) else deadline },
            )
            val file = TransferFile(uuid, "a.txt", 3, null, expiresAt = deadline)
            repeat(2) {
                val error = runCatching {
                    api.save(transfer, file, Destination.Downloads, TransferRequests()) {}
                }.exceptionOrNull()
                assertTrue(error is TransferUnavailable)
            }
            assertEquals(2, server.requestCount)
            assertEquals("GET", server.takeRequest().method)
            assertEquals("DELETE", server.takeRequest().method)
        }
    }

    @Test
    fun downloadBufferIsReusedAndClearedEvenAfterFailureOrCancellation() {
        val batch = TransferRequests()
        val output = object : ByteArrayOutputStream() {
            lateinit var buffer: ByteArray

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                buffer = bytes
                super.write(bytes, offset, length)
            }
        }
        val bytes = byteArrayOf(7, 8, 9)
        batch.copyOriginal(bytes.inputStream(), output, 3) {}
        val buffer = output.buffer
        assertArrayEquals(bytes, output.toByteArray())
        assertTrue(buffer.all { it == 0.toByte() })

        assertThrows(IOException::class.java) {
            batch.copyOriginal(bytes.inputStream(), output, 4) {}
        }
        assertSame(buffer, output.buffer)
        assertTrue(buffer.all { it == 0.toByte() })

        assertThrows(CancellationException::class.java) {
            batch.copyOriginal(bytes.inputStream(), output, null) { batch.cancel() }
        }
        assertSame(buffer, output.buffer)
        assertTrue(buffer.all { it == 0.toByte() })
    }

    @Test
    fun folderListingsAreScopedToTheBatchAndDestination() {
        val batch = TransferRequests()
        val names = batch.folderNames("one") { mutableSetOf("a") }
        assertEquals("a (1)", names.create("a") { it })
        val cached = batch.folderNames("one") { error("Unexpected second folder query") }
        assertEquals("a (2)", cached.create("a") { it })
        val other = batch.folderNames("two") { mutableSetOf() }
        assertEquals("a", other.create("a") { it })
        batch.invalidateFolderNames()
        val refreshed = batch.folderNames("two") { mutableSetOf("c") }
        assertEquals("c (1)", refreshed.create("c") { it })
        val freshBatch = TransferRequests().folderNames("two") { mutableSetOf() }
        assertEquals("c", freshBatch.create("c") { it })
    }

    @Test
    fun realHttpPathsAndOriginalBytes() = runBlocking {
        MockWebServer().use { server ->
            val expiry = "2099-12-15T10:15:00.456Z"
            val listing = """
                {"files":[
                    {"burn":false,"uuid":"$uuid","filename":"file","size":3,"expiresAt":"$expiry",
                        "thumbnailLargeUrl":"/api/v2/thumbnail/large/$transfer/$uuid"},
                    {"burn":false,"uuid":"$replacement","filename":"file","size":3,"expiresAt":"$expiry","thumbnailUrl":"/thumbnail/$transfer/$replacement"}
                ]}
            """.trimIndent()
            val original = byteArrayOf(0, 12, -1)
            server.enqueue(MockResponse.Builder().body(listing).build())
            server.enqueue(
                originalResponse()
                    .addHeader("Content-Disposition", "attachment; filename*=UTF-8''r%C3%A9sum%C3%A9")
                    .body(Buffer().write(original))
                    .build(),
            )
            server.confirmation()
            server.enqueue(MockResponse.Builder().code(404).build())
            server.start()
            val base = server.url("/api/v2/")
            val api = StandardApi(
                writer = { _, name, stream, _, _, _ ->
                    assertEquals("résumé", name)
                    assertArrayEquals(original, stream.readBytes())
                },
                base = base,
            )
            val requests = TransferRequests()
            val (item, other) = api.list(transfer, requests)
            assertEquals(uuid, item.uuid)
            assertEquals("file", item.filename)
            assertEquals("${base}thumbnail/large/$transfer/$uuid", item.thumbnailUrl)
            assertEquals("${base}thumbnail/$transfer/$replacement", other.thumbnailUrl)
            assertEquals(Instant.parse(expiry), item.expiresAt)
            assertEquals(Instant.parse(expiry), other.expiresAt)
            api.save(transfer, item, Destination.Downloads, requests) {}
            val stale = runCatching {
                api.save(transfer, other, Destination.Downloads, requests) {}
            }.exceptionOrNull()
            assertTrue(stale is TransferUnavailable)
            assertEquals(4, server.requestCount)
            assertEquals("/api/v2/download/$transfer", server.takeRequest().target)
            assertEquals("/api/v2/download/$transfer/$uuid", server.takeRequest().target)
            val confirmed = server.takeRequest()
            assertEquals("POST", confirmed.method)
            assertEquals("/api/v2/transfer/$transfer/claim/$uuid/confirm", confirmed.target)
            assertEquals(claim, confirmed.headers["X-Snap-Copy-Claim"])
            assertEquals("/api/v2/download/$transfer/$replacement", server.takeRequest().target)
        }
    }

    @Test
    fun localKeysAndMalformedIdsNeverReachTheDownloadRoute() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = StandardApi({ _, _, _, _, _, _ -> fail("Unexpected write") }, server.url("/api/v2/"))
            val local = TransferFile(null, "report", 2, null, localKey = uuid)
            val malformed = TransferFile("../other", "report", 2, null)
            for (file in listOf(local, malformed)) {
                val error = runCatching {
                    api.save(transfer, file, Destination.Downloads, TransferRequests()) {}
                }.exceptionOrNull()
                assertTrue(error is InvalidTransferException)
            }
            assertEquals(0, server.requestCount)
        }
    }
}
