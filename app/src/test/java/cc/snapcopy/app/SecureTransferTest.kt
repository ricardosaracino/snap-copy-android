package cc.snapcopy.app

import cc.snapcopy.app.data.InvalidSecureData
import cc.snapcopy.app.data.SecureApi
import cc.snapcopy.app.data.SecureManifest
import cc.snapcopy.app.data.TransferLink
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.TransferUnavailable
import cc.snapcopy.app.data.chunkSize
import cc.snapcopy.app.data.encodeTransferKey
import cc.snapcopy.app.data.encryptedFilename
import cc.snapcopy.app.data.encryptedSize
import cc.snapcopy.app.data.fileUuid
import cc.snapcopy.app.data.matchingTransferKeys
import cc.snapcopy.app.data.originalSize
import cc.snapcopy.app.data.transferLink
import cc.snapcopy.app.data.validTransferKey
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureTransferTest {
    private val id = "a0000000-0000-4000-8000-000000000001"
    private val manifest = """
        {
            "version":2,
            "kdf":{"algorithm":"Argon2id","iterations":2,"memoryMiB":64},
            "salt":"CAgICAgICAgICAgICAgICA",
            "nonce":"CQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJ",
            "wrappedTransferKey":"BWv69VQUnOmGa3ZGn3Uff4O-tWMJ91Xdmk8rA0uPNmN-Y0E72FVupmNeh0yXWHsw"
        }
    """.trimIndent()

    @Test
    fun routesPreserveModeAndNeverUseKeysFromTheUrl() {
        val secure = "https://snapcopy.cc/secure/download/"
        assertEquals(
            TransferLink(id, secure = true),
            transferLink(secure + id.uppercase() + "?key=x#secret"),
        )
        assertEquals(TransferLink(id), transferLink("https://snapcopy.cc/download/$id"))
        for (bad in listOf(
            secure, secure + "not-a-uuid", secure + id + "/more", secure + id + "%2Fmore",
            secure.replace("https", "http") + id, secure.replace(".cc", ".cc.evil") + id,
            secure.replace("snapcopy", "user@snapcopy") + id, secure + "%2e%2e",
        )) {
            assertNull(bad, transferLink(bad))
        }
    }

    @Test
    fun keyNormalizationAndLengthMatchTheBrowser() {
        assertEquals(" café ", encodeTransferKey(" cafe\u0301 ")!!.decodeToString())
        assertNull(encodeTransferKey("  abc  "))
        assertNull(encodeTransferKey("😀😀😀"))
        assertEquals(1024, encodeTransferKey("😀".repeat(256))!!.size)
        assertNull(encodeTransferKey("😀".repeat(257)))
    }

    @Test
    fun keyConfirmationPreservesWhitespaceAndChecksNormalizedLimits() {
        assertTrue(matchingTransferKeys("cafe\u0301", "café"))
        assertFalse(matchingTransferKeys(" café ", "café"))
        assertFalse(matchingTransferKeys("Café", "café"))
        assertFalse(validTransferKey("  abe\u0301  "))
        assertTrue(validTransferKey("cafe\u0301"))
        assertTrue(validTransferKey("é".repeat(512)))
        assertFalse(validTransferKey("é".repeat(513)))
    }

    @Test
    fun sizesRequireCompleteAuthenticatedRecords() {
        val chunk = chunkSize.toLong()
        for (size in listOf(0L, 1L, chunk - 1, chunk, chunk + 1, 2 * chunk)) {
            assertEquals(size, originalSize(encryptedSize(size)))
        }
        assertEquals(41L, encryptedSize(0))
        for (length in listOf(-1L, 40L, encryptedSize(chunk) + 1, Long.MAX_VALUE)) {
            assertThrows(InvalidSecureData::class.java) { originalSize(length) }
        }
    }

    @Test
    fun rejectsUnknownManifestFieldsAndNoncanonicalValues() {
        SecureManifest(JSONObject(manifest))
        for (invalid in listOf(
            JSONObject(manifest).put("version", 1),
            JSONObject(manifest).put("files", true),
            JSONObject(manifest).put("salt", "CAgICAgICAgICAgICAgICB"),
            JSONObject(manifest).apply { getJSONObject("kdf").put("memoryMiB", 128) },
            JSONObject(manifest).apply { getJSONObject("kdf").put("extra", 1) },
        )) {
            assertThrows(InvalidSecureData::class.java) { SecureManifest(invalid) }
        }
    }

    @Test
    fun secureFileIdentityAndEncryptedNameAreIndependent() {
        val uuid = "90000000-0000-4fab-b123-000000000002"
        val encrypted = "CwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLIyUgTT5AzfxUo55ridBc7A3POpsEoIBPjx1QWZ6KW38"
        val entry = JSONObject().put("uuid", uuid).put("filename", encrypted)
        assertEquals(uuid, fileUuid(entry.opt("uuid")))
        assertEquals(encrypted, entry.encryptedFilename())
        for (invalid in listOf(null, JSONObject.NULL, 1)) {
            entry.put("filename", invalid)
            assertThrows(InvalidSecureData::class.java) { entry.encryptedFilename() }
        }
    }

    @Test
    fun lockedSecureClientCannotFetchAListing() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("""{"files":[]}""").build())
            val api = SecureApi(
                id, { _, _, _, _, _, _ -> error("Unexpected write") }, server.url("/api/v2/"),
            )
            val result = runCatching { api.list(id, TransferRequests()) }
            assertTrue(result.exceptionOrNull() is InvalidSecureData)
            assertEquals(0, server.requestCount)
            api.close()
        }
    }

    @Test
    fun invalidOrExpiredManifestsStopBeforeListingAndNeverSendTheKey() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            fun response(expiry: String, body: String = manifest) =
                MockResponse.Builder().addHeader("Transfer-Expires-At", expiry).body(body).build()

            val validExpiry = "2099-01-01T00:00:00Z"
            val invalid = InvalidSecureData::class.java
            val unavailable = TransferUnavailable::class.java
            val cases = listOf(
                MockResponse.Builder().body(manifest).build() to invalid,
                response("invalid") to invalid,
                response("2000-01-01T00:00:00Z") to unavailable,
                response(validExpiry, manifest.replace("Argon2id", "other")) to invalid,
                response(validExpiry, "<html>") to invalid,
                MockResponse.Builder().code(404).build() to unavailable,
                MockResponse.Builder().code(410).build() to unavailable,
            )
            for ((response, expected) in cases) {
                server.enqueue(response)
                val api = SecureApi(
                    id, { _, _, _, _, _, _ -> error("Unexpected write") }, server.url("/api/v2/"),
                )
                val bytes = "test key".encodeToByteArray()
                val result = runCatching { api.unlock(bytes, TransferRequests()) }
                assertEquals(expected, result.exceptionOrNull()?.javaClass)
                assertTrue(bytes.all { it == 0.toByte() })
                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals("/api/v2/secure/manifest/$id", request.target)
                assertNull(request.headers["Authorization"])
                assertEquals(0L, request.bodySize)
                api.close()
            }
            assertEquals(cases.size, server.requestCount)
        }
    }
}
