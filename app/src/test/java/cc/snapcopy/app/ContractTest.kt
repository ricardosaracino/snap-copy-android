package cc.snapcopy.app

import cc.snapcopy.app.data.*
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
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

class ContractTest {
    @Test fun cancelInterruptsABlockedOriginalRead() = runBlocking {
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
            val api = TransferApi(
                writer = { _, _, input, _, _, _ ->
                    assertEquals(7, input.read())
                    readStarted.complete(Unit)
                    input.read()
                },
                base = server.url("/api/"),
            )
            val outcome = async(Dispatchers.Default) {
                runCatching {
                    api.save("batch", TransferFile("f", "f.bin", body.contentLength, null), Destination.Downloads, requests) { _, _ -> }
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

    @Test fun linksDecodeOneSegmentOnce() {
        assertEquals("a/b + %2F", transferId("https://snapcopy.cc/download/a%2Fb%20+%20%252F?x=1#top"))
        assertEquals("abc", transferId("https://snapcopy.cc/download/abc"))
        for (invalid in listOf(
            "http://snapcopy.cc/download/a",
            "https://elsewhere.cc/download/a",
            "https://user@snapcopy.cc/download/a",
            "https://snapcopy.cc:8000/download/a",
            "https://snapcopy.cc/download/",
            "https://snapcopy.cc/download/a/",
            "https://snapcopy.cc/download/a/b",
        )) {
            assertNull(invalid, transferId(invalid))
        }
    }

    @Test fun namesPreserveUnicodeAndAvoidCollisions() {
        assertEquals("café+1.jpg", outputFilename("attachment; filename=fallback.jpg; filename*=UTF-8''caf%C3%A9+1.jpg", "item"))
        assertEquals("semi;colon.pdf", outputFilename("attachment; filename=\"semi;colon.pdf\"", "item"))
        assertEquals("safe.txt", outputFilename("attachment; filename=safe.txt; filename*=UTF-8''%ZZ", "item"))
        assertEquals("name.bin", outputFilename(null, "../name.bin"))
        assertEquals("download", outputFilename(null, ".."))
        assertEquals("a (2).pdf", availableName("a.pdf", setOf("a.pdf", "a (1).pdf")))
        assertEquals(".notes (1)", availableName(".notes", setOf(".notes")))
    }

    @Test fun mosaicAndCoverFollowApiOrder() {
        val doc = TransferFile("doc", "notes.txt", 248, null)
        val files = listOf(doc) + listOf("a", "b", "wide", "wider", "last").map {
            TransferFile(it, "$it.jpg", 1, it)
        }
        val shapes = mapOf("a" to .6f, "b" to .7f, "wide" to 1.4f, "wider" to 2f, "last" to 1f)
        assertEquals("a", coverFile(files, shapes)?.encFilename)
        assertEquals("b", coverFile(files, shapes + ("a" to 0f))?.encFilename)
        val failedAspects = files.asSequence().map(TransferFile::encFilename).associateWith { 0f }
        assertNull(coverFile(files, failedAspects))
        val tiles = mosaic(files, shapes, 2)
        assertEquals(files, tiles.map(Tile::file))
        assertEquals(listOf(1, 1, 2, 2, 2, 2), tiles.map(Tile::span))
        assertEquals(1.6f, tiles[0].rowRatio, .001f)
        assertEquals(tiles[0].rowRatio, tiles[1].rowRatio, 0f)
        val withFailedPreview = mosaic(files, shapes + ("a" to 0f), 3)
        assertEquals(listOf(1, 1, 1), withFailedPreview.asSequence().take(3).map { (val span) -> span }.toList())
        assertEquals(2.7f, withFailedPreview[1].rowRatio, .001f)
        assertEquals(listOf(1, 1, 1), mosaic(files.filter { (encFilename) -> encFilename in setOf("a","b","last") }, shapes, 3).map(Tile::span))
    }

    @Test fun realHttpPathsAndOriginalBytes() = runBlocking {
        MockWebServer().use { server ->
            val listing = """{"files":[{"encFilename":"ZmlsZQ","filename":"file","size":3,"thumbnailUrl":"/thumbnail/a%2Fb/ZmlsZQ","thumbnailLargeUrl":"/api/thumbnail-large/a%2Fb/ZmlsZQ"},{"encFilename":"old","filename":"old","thumbnailUrl":"/thumbnail/old"}]}"""
            val original = byteArrayOf(0, 12, -1)
            server.enqueue(MockResponse.Builder().body(listing).build())
            server.enqueue(
                MockResponse.Builder()
                    .addHeader("Content-Disposition", "attachment; filename*=UTF-8''r%C3%A9sum%C3%A9")
                    .body(Buffer().write(original))
                    .build(),
            )
            server.start()
            val base = server.url("/api/")
            val api = TransferApi(
                writer = { _, name, stream, _, _, _ ->
                    assertEquals("résumé", name)
                    assertArrayEquals(original, stream.readBytes())
                },
                base = base,
            )
            val requests = TransferRequests()
            val (item, legacyOnly) = api.list("a/b %", requests)
            assertEquals("${base}thumbnail-large/a%2Fb/ZmlsZQ", item.thumbnailUrl)
            assertNull(legacyOnly.thumbnailUrl)
            api.save("a/b %", item, Destination.Downloads, requests) { _, _ -> }
            assertEquals(2, server.requestCount)
            assertEquals("/api/download/a%2Fb%20%25", server.takeRequest().target)
            assertEquals("/api/download/a%2Fb%20%25/ZmlsZQ", server.takeRequest().target)
        }
    }
}
