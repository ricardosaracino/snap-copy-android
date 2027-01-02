package cc.snapcopy.app

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.InvalidSecureData
import cc.snapcopy.app.data.InvalidTransferException
import cc.snapcopy.app.data.ReverseApi
import cc.snapcopy.app.data.SecureApi
import cc.snapcopy.app.data.SecureKeys
import cc.snapcopy.app.data.SecureManifest
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.UploadFile
import cc.snapcopy.app.data.chunkSize
import cc.snapcopy.app.data.transferHttp
import cc.snapcopy.app.data.transferLink
import cc.snapcopy.app.ui.SnapCopyScreen
import cc.snapcopy.app.ui.SnapCopyTheme
import cc.snapcopy.app.ui.TransferKeyDialog
import kotlinx.coroutines.runBlocking
import okhttp3.MultipartBody
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class ReverseCopyDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val id = "00000000-0000-4000-8000-000000000001"

    @Test
    fun encryptedMultipartOpensWithTheExistingDownloadImplementation() {
        val password = "sample key".encodeToByteArray()
        SecureKeys.create(id, password).use { sender ->
            assertTrue(password.all { it == 0.toByte() })
            val json = sender.manifest.json.toString()
            assertFalse(json.contains("sample key"))
            val manifest = SecureManifest(JSONObject(json))
            SecureKeys.open(id, "sample key".encodeToByteArray(), manifest).use { receiver ->
                for (size in listOf(0, 3, chunkSize, chunkSize + 5)) {
                    val data = ByteArray(size) { it.toByte() }
                    val preview = byteArrayOf(4, 3, 2, 1)
                    val file = TransferFile(
                        null, "résumé.jpg", if (size == 3) null else size.toLong(), null, localKey = "local",
                    )
                    val source = UploadFile(file, { preview }) { data.inputStream() }
                    val payload = source.multipart(sender) {}
                    val encryptedName = requireNotNull(source.encryptedName)
                    assertEquals(file.filename, receiver.filename(encryptedName))
                    assertEquals(2, payload.parts.size)
                    for ((index, part) in payload.parts.withIndex()) {
                        assertFalse(part.headers.toString().contains(file.filename))
                        assertTrue(part.headers.toString().contains(encryptedName))
                        val sink = Buffer()
                        part.body.writeTo(sink)
                        val expected = if (index == 0) data else preview
                        receiver.stream(
                            sink.inputStream(), encryptedName, expected.size.toLong(), index == 1, TransferRequests(),
                        ).use { assertArrayEquals(expected, it.readBytes()) }
                    }
                    val retry = source.multipart(sender) {}
                    assertEquals(payload.parts.first().headers, retry.parts.first().headers)
                }
            }
        }
    }

    @Test
    fun uploadRetryAndSecureReadsSeparateThePublishedUuidFromTheEncryptedName() = runBlocking {
        val link = requireNotNull(transferLink("https://snapcopy.cc/secure/send/$id#${"x".repeat(43)}"))
        val row = TransferFile(null, "private.jpg", 3, null, localKey = "selection")
        val source = UploadFile(row, { byteArrayOf(4, 5) }) { byteArrayOf(1, 2, 3).inputStream() }
        val first = "89b6f6e9-6284-4c5c-8f9c-3b30ac5d0411"
        val replacement = "89b6f6e9-6284-4c5c-8f9c-3b30ac5d0412"
        var uuid = first
        var attempts = 0
        val paths = mutableListOf<String>()
        val parts = mutableListOf<ByteArray>()
        val names = mutableSetOf<String>()
        val expiry = "2099-01-01T00:00:00Z"
        val keys = SecureKeys.create(id, "sample key".encodeToByteArray())
        val manifest = keys.manifest.json.toString()
        fun entry() = JSONObject().put("burn", false).put("uuid", uuid).put("filename", source.encryptedName)
            .put("size", parts.first().size).put("expiresAt", expiry).put("thumbnailUrl", "/thumbnail/$id/$uuid")

        // Run the real multipart writer and authenticated readers without sending files off-device.
        val client = transferHttp.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            paths.add(path)
            val body = when (path) {
                "/api/v2/secure/upload/$id" -> {
                    val payload = request.body as MultipartBody
                    parts.clear()
                    for (part in payload.parts) {
                        names += part.headers!!["Content-Disposition"]!!.substringAfter("filename=")
                        val bytes = Buffer()
                        part.body.writeTo(bytes)
                        parts += bytes.readByteArray()
                    }
                    when (++attempts) {
                        1 -> throw IOException("Lost response")
                        2 -> entry().put("filename", uuid)
                        3 -> entry().apply { remove("uuid") }
                        else -> entry()
                    }.toString().toResponseBody()
                }
                "/api/v2/secure/manifest/$id" -> manifest.toResponseBody()
                "/api/v2/secure/download/$id" -> """{"files":[${entry()}]}""".toResponseBody()
                "/api/v2/secure/thumbnail/$id/$uuid" -> parts[1].toResponseBody()
                "/api/v2/secure/download/$id/$uuid" -> parts[0].toResponseBody()
                "/api/v2/secure/transfer/$id/claim/$uuid/confirm" -> {
                    assertEquals("POST", request.method)
                    assertEquals("c".repeat(43), request.header("X-Snap-Copy-Claim"))
                    """{"burned":false}""".toResponseBody()
                }
                else -> throw IOException("Unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .apply {
                    if (path == "/api/v2/secure/download/$id/$uuid") header("X-Snap-Copy-Claim", "c".repeat(43))
                }.header("Transfer-Expires-At", expiry).body(body).build()
        }.build()

        keys.use {
            val api = ReverseApi(calls = client)
            suspend fun send() = api.upload(link, source, it) {}
            assertTrue(runCatching { send() }.exceptionOrNull() is IOException)
            repeat(2) { assertTrue(runCatching { send() }.exceptionOrNull() is InvalidTransferException) }
            send()
            assertEquals(4, attempts)
            assertEquals(setOf("\"${source.encryptedName}\""), names)
            assertEquals("selection", row.key)
        }

        val saved = mutableListOf<String>()
        val receiver = SecureApi(id, { _, name, input, _, _, _ ->
            saved += name
            assertArrayEquals(byteArrayOf(1, 2, 3), input.readBytes())
        }, calls = client)
        val requests = TransferRequests()
        val previewAfterLock = receiver.use { api ->
            api.unlock("sample key".encodeToByteArray(), requests)
            val file = api.list(id, requests).single()
            assertEquals(first, file.uuid)
            assertEquals(source.encryptedName, file.encryptedName)
            assertEquals(row.filename, file.filename)
            assertFalse(file.toString().contains(row.filename))
            val preview = requireNotNull(file.securePreview)
            assertArrayEquals(byteArrayOf(4, 5), preview(requests))
            api.save(id, file, Destination.Downloads, requests) {}
            assertEquals(listOf(row.filename), saved)
            uuid = replacement
            val next = api.list(id, requests).single()
            assertTrue(runCatching { preview(requests) }.exceptionOrNull() is InvalidSecureData)
            val updated = requireNotNull(next.securePreview)
            assertArrayEquals(byteArrayOf(4, 5), updated(requests))
            updated
        }
        assertTrue(runCatching { previewAfterLock(requests) }.exceptionOrNull() is InvalidSecureData)
        assertEquals(
            List(4) { "/api/v2/secure/upload/$id" } + listOf(
                "/api/v2/secure/manifest/$id", "/api/v2/secure/download/$id",
                "/api/v2/secure/thumbnail/$id/$first", "/api/v2/secure/download/$id/$first",
                "/api/v2/secure/transfer/$id/claim/$first/confirm",
                "/api/v2/secure/download/$id", "/api/v2/secure/thumbnail/$id/$replacement",
            ),
            paths,
        )
    }

    @Test
    fun secureSendingRequiresMatchingKeys() {
        var password: String? = null
        compose.setContent {
            SnapCopyTheme {
                TransferKeyDialog(KeyPrompt(), { password = it }, {}, creating = true)
            }
        }
        compose.onNodeWithText("Secure Copy").assertIsDisplayed()
        compose.onNodeWithText("Your key encrypts your files before upload. Your key stays on this device.")
            .assertIsDisplayed()
        compose.onNodeWithText(
            "Both fields must match and contain at least 4 characters. " +
                "We recommend 16 or more characters for stronger protection."
        ).assertIsDisplayed()
        compose.onNodeWithText("Key").assertIsDisplayed()
        compose.onNodeWithText("Confirm key").assertIsDisplayed()
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("abc")
        fields[1].performTextInput("abc")
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        fields[0].performTextReplacement("café")
        fields[1].performTextReplacement("cafe\u0301")
        compose.onNodeWithText("Continue").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("café", password) }
        fields[0].performTextInput("secret")
        fields[1].performTextInput("secre")
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        fields[1].performTextInput("t")
        compose.onNodeWithText("Continue").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals("secret", password) }
    }

    @Test
    fun generatedPassphraseReplacesTheKeyAndRequiresFreshConfirmation() {
        var submitted: String? = null
        compose.setContent {
            SnapCopyTheme {
                TransferKeyDialog(KeyPrompt(), { submitted = it }, {}, creating = true)
            }
        }
        val generate = hasText("Generate passphrase") and isEnabled()
        compose.waitUntil(5000) { compose.onAllNodes(generate).fetchSemanticsNodes().isNotEmpty() }
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("previous")
        fields[1].performTextInput("previous")
        compose.onNodeWithText("Continue").assertIsEnabled()
        compose.onNode(generate).performScrollTo().performClick()
        compose.onNodeWithContentDescription("Hide key").assertExists()
        compose.onNodeWithContentDescription("Show confirmation").assertExists()
        val text = SemanticsProperties.EditableText
        val phrase = fields[0].fetchSemanticsNode().config[text].text
        val words = compose.activity.assets.open("bip39_english.txt").bufferedReader().use { it.readLines().toSet() }
        assertEquals(2048, words.size)
        assertEquals(6, phrase.split(' ').size)
        assertTrue(phrase.split(' ').all { it in words })
        assertTrue(fields[1].fetchSemanticsNode().config[text].text.isEmpty())
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        compose.runOnIdle { assertTrue(submitted == null) }
        fields[1].performTextInput(phrase)
        compose.onNodeWithText("Continue").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(phrase, submitted) }
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Show key").assertExists()
    }

    @Test
    fun uploadSummaryStaysOnOneLineWhenABurnedTileDisappears() {
        val burn = TransferFile(null, "Lake.jpg", 80, null, localKey = "lake", burn = true)
        val kept = TransferFile(null, "Hill.jpg", 42, null, localKey = "hill")
        val screen = mutableStateOf(GalleryState(
            id = id, send = SendState(Instant.MAX), files = listOf(burn, kept),
            results = mapOf(burn.key to SaveResult.Burned, kept.key to SaveResult.Transferred),
        ))
        compose.setContent {
            SnapCopyTheme {
                SnapCopyScreen(
                    state = screen.value, onBack = {}, onToggle = {}, onDownload = {}, onOption = {},
                    onScan = {}, onCancel = {}, onRetryList = {}, onFailure = {}, onDismissNotice = {},
                )
            }
        }

        fun checkSummary() {
            compose.onNode(hasAnyAncestor(hasTestTag("gallery-header")) and hasText("2 sent · 2 transferred · 1 burned"))
                .assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(getLayout(layouts))
                    assertEquals(1, layouts.single().lineCount)
                    assertFalse(layouts.single().isLineEllipsized(0))
                }
        }

        compose.onNodeWithText("Burned").assertIsDisplayed()
        compose.onNodeWithText("Burn").assertDoesNotExist()
        compose.onNodeWithTag("burn-lake", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("burn-${kept.key}", useUnmergedTree = true).assertDoesNotExist()
        checkSummary()
        compose.runOnIdle {
            screen.value = screen.value.withFiles(listOf(kept)).copy(burned = setOf("burned-uuid"))
        }
        compose.onNodeWithTag("tile-lake").assertDoesNotExist()
        checkSummary()
    }

    @Test
    fun uploadReviewReusesGallerySelectionAndButtonsInEveryTheme() {
        val file = TransferFile(null, "Notes.txt", 32, null, localKey = "sample")
        val screen = mutableStateOf(GalleryState(
            id = id, files = listOf(file), send = SendState(Instant.MAX),
        ))
        val theme = mutableStateOf(0)
        var uploads = 0
        val edits = mutableListOf<String?>()
        compose.setContent {
            val config = Configuration(LocalConfiguration.current).apply {
                uiMode = if (theme.value == 2) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            }
            CompositionLocalProvider(LocalConfiguration provides config) {
                SnapCopyTheme(systemColors = theme.value != 0) {
                    SnapCopyScreen(
                        state = screen.value, onBack = {},
                        onToggle = { screen.value = screen.value.copy(selected = setOf(it)) },
                        onDownload = { error("Unexpected download") }, onOption = {}, onScan = {},
                        onCancel = {}, onRetryList = {}, onFailure = {}, onDismissNotice = {},
                        onUpload = { uploads++ },
                        onBurn = { edits.add(it) },
                    )
                }
            }
        }
        val header = hasAnyAncestor(hasTestTag("gallery-header"))
        val heading = header and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        val cover = compose.onNodeWithTag("gallery-header")
        val upload = compose.onNode(hasText("Upload") and hasClickAction())
        val burnAll = compose.onNodeWithContentDescription("Burn all")
        val title = compose.onNode(heading and hasText("Upload"))
        fun checkTitle() {
            title.assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(getLayout(layouts))
                    val layout = layouts.single()
                    val paragraph = layout.multiParagraph
                    assertFalse(
                        "Upload at ${layout.layoutInput.style.fontSize} needs ${paragraph.width} x " +
                            "${paragraph.height} in ${layout.size} over ${layout.lineCount} lines",
                        layout.hasVisualOverflow
                    )
                }
        }
        for (palette in 0..2) {
            compose.runOnIdle { theme.value = palette }
            compose.onNodeWithText("Choose files").assertIsDisplayed()
            checkTitle()
            compose.onNode(header and hasText("1 file · 0 selected")).assertIsDisplayed()
            val bounds = cover.fetchSemanticsNode().boundsInRoot
            assertEquals(bounds.center.x, title.fetchSemanticsNode().boundsInRoot.center.x, 1f)
            val grid = compose.onNodeWithTag("gallery").fetchSemanticsNode().boundsInRoot
            assertEquals(bounds.bottom, grid.top, 1f)
            val flame = burnAll.assertIsEnabled().fetchSemanticsNode().boundsInRoot
            val scan = compose.onNodeWithText("Scan").fetchSemanticsNode().boundsInRoot
            val send = upload.fetchSemanticsNode().boundsInRoot
            assertEquals(scan.size, flame.size)
            assertEquals(scan.right, flame.left, 1f)
            assertEquals(flame.right, send.left, 1f)
            assertEquals(scan.center.y, flame.center.y, 1f)
            compose.onNodeWithText("Burn").assertIsDisplayed()
            compose.onNodeWithContentDescription("Lock").assertDoesNotExist()
            compose.onNodeWithText("You can add files until", substring = true).assertDoesNotExist()
            compose.onNodeWithText("Burn all").assertDoesNotExist()
            compose.onNodeWithText("Tap a file", substring = true).assertDoesNotExist()
            compose.onNodeWithText("Download").assertDoesNotExist()
            upload.assertIsNotEnabled()
        }
        compose.onNodeWithContentDescription("Options").performClick()
        compose.onNodeWithText("Theme").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(edits.isEmpty()) }
        burnAll.performClick()
        compose.runOnIdle { screen.value = screen.value.copy(files = listOf(file.copy(burn = true))) }
        compose.onNodeWithContentDescription("Turn off burn for all").assertIsEnabled()
        val marker = compose.onNodeWithTag("marker-sample", useUnmergedTree = true).fetchSemanticsNode()
        val flame = compose.onNodeWithTag("burn-sample")
        assertTrue(marker.boundsInRoot.right < flame.fetchSemanticsNode().boundsInRoot.left)
        flame.performClick()
        compose.runOnIdle {
            assertEquals(listOf(null, file.key), edits)
            screen.value = screen.value.copy(files = listOf(file))
        }
        compose.onNodeWithTag("tile-sample").performClick()
        compose.runOnIdle { assertEquals(0, uploads) }
        upload.assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, uploads)
            screen.value = screen.value.copy(selected = emptySet(), results = mapOf(file.key to SaveResult.Sent))
        }
        compose.onNodeWithText("Uploaded").assertIsDisplayed()
        val height = cover.fetchSemanticsNode().boundsInRoot.height
        cover.performTouchInput { swipeUp() }
        val bounds = cover.fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.height < height)
        checkTitle()
        compose.onNode(header and hasText("1 sent")).assertIsDisplayed()
        val options = compose.onNodeWithContentDescription("Options")
        assertTrue(title.fetchSemanticsNode().boundsInRoot.right <= options.fetchSemanticsNode().boundsInRoot.left)
        upload.assertIsNotEnabled()
        compose.runOnIdle { screen.value = screen.value.copy(refreshing = true) }
        compose.onNodeWithText("Burn").assertDoesNotExist()
        flame.assertDoesNotExist()
        compose.runOnIdle {
            screen.value = screen.value.copy(secure = true, refreshing = false, results = emptyMap())
        }
        burnAll.assertIsEnabled()
        checkTitle()
        val lock = compose.onNodeWithContentDescription("Lock").assertIsDisplayed()
        assertTrue(title.fetchSemanticsNode().boundsInRoot.right <= lock.fetchSemanticsNode().boundsInRoot.left)
        assertEquals(lock.fetchSemanticsNode().boundsInRoot.right, options.fetchSemanticsNode().boundsInRoot.left, 1f)
        compose.onNode(header and hasText("1 file · 0 selected")).assertIsDisplayed()
        cover.performTouchInput { swipeUp() }
        checkTitle()
    }
}
