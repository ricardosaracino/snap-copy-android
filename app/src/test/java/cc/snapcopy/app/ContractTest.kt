package cc.snapcopy.app

import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.FileNames
import cc.snapcopy.app.data.InvalidTransferException
import cc.snapcopy.app.data.StandardApi
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.outputFilename
import cc.snapcopy.app.data.transferLink
import cc.snapcopy.app.ui.Tile
import cc.snapcopy.app.ui.coverFile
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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

class ContractTest {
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
            server.enqueue(MockResponse.Builder().body(body).build())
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
                        TransferFile("f", "f.bin", body.contentLength, null),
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
    fun mosaicAndCoverFollowApiOrder() {
        val doc = TransferFile("doc", "notes.txt", 248, null)
        val files = listOf(doc) + listOf("a", "b", "wide", "wider", "last").map {
            TransferFile(it, "$it.jpg", 1, it)
        }
        val shapes = files.drop(1).zip(listOf(.6f, .7f, 1.4f, 2f, 1f)).toMap()
        val firstFailed = shapes + (files[1] to 0f)
        assertEquals("a", coverFile(files, shapes)?.slug)
        assertEquals("b", coverFile(files, firstFailed)?.slug)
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
                files.filter { (slug) -> slug in setOf("a", "b", "last") },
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
            val entry = """{"slug":"a","filename":"a.jpg"}"""
            for (entries in listOf(
                "$entry,$entry", """{"slug":".."}""", """{"slug":" "}""",
                """{"slug":null}""", """{"slug":1}""", """{"filename":"a.jpg"}""", "{}",
            )) {
                server.enqueue(MockResponse.Builder().body("""{"files":[$entries]}""").build())
                val error = runCatching { api.list("batch", TransferRequests()) }.exceptionOrNull()
                assertTrue(entries, error is InvalidTransferException)
            }
            val remote =
                """{"slug":"b","thumbnailLargeUrl":"https://example.com/api/photo"}"""
            server.enqueue(MockResponse.Builder().body("""{"files":[$remote]}""").build())
            val file = api.list("batch", TransferRequests()).single()
            assertNull(file.thumbnailUrl)
            assertEquals("download", file.filename)
        }
    }

    @Test
    fun rejectsPartialResponsesAndUsesListedSizeForChunkedBodies() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().code(206).body("abc").build())
            server.enqueue(MockResponse.Builder().code(204).build())
            server.enqueue(MockResponse.Builder().body("ab").build())
            server.enqueue(MockResponse.Builder().chunkedBody("abc", 2).build())
            server.start()
            val writes = mutableListOf<Long?>()
            val api = StandardApi({ _, _, input, length, _, _ ->
                writes.add(length)
                assertEquals("abc", input.bufferedReader().readText())
            }, server.url("/api/v2/"))
            val file = TransferFile("a", "a.txt", 3, null)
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
            val listing =
                """{"files":[{"slug":"ZmlsZQ","filename":"file","size":3,"expiresAt":"2026-12-15T10:15:00.456Z","thumbnailUrl":"/thumbnail/a%2Fb/ZmlsZQ","thumbnailLargeUrl":"/api/v2/thumbnail/large/a%2Fb/ZmlsZQ"},{"slug":"old","filename":"old","thumbnailUrl":"/thumbnail/old"}]}"""
            val original = byteArrayOf(0, 12, -1)
            server.enqueue(MockResponse.Builder().body(listing).build())
            server.enqueue(
                MockResponse.Builder()
                    .addHeader(
                        "Content-Disposition",
                        "attachment; filename*=UTF-8''r%C3%A9sum%C3%A9"
                    )
                    .body(Buffer().write(original))
                    .build(),
            )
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
            val (item, legacyOnly) = api.list("a/b %", requests)
            assertEquals("ZmlsZQ", item.slug)
            assertEquals("file", item.filename)
            assertEquals("${base}thumbnail/large/a%2Fb/ZmlsZQ", item.thumbnailUrl)
            assertNull(legacyOnly.thumbnailUrl)
            assertEquals(java.time.Instant.parse("2026-12-15T10:15:00.456Z"), item.expiresAt)
            assertNull(legacyOnly.expiresAt)
            api.save("a/b %", item, Destination.Downloads, requests) {}
            assertEquals(2, server.requestCount)
            assertEquals("/api/v2/download/a%2Fb%20%25", server.takeRequest().target)
            assertEquals("/api/v2/download/a%2Fb%20%25/ZmlsZQ", server.takeRequest().target)
        }
    }
}
