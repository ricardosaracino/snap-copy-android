package cc.snapcopy.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.ui.SnapCopyScreen
import cc.snapcopy.app.ui.SnapCopyTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class GalleryDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun photo(
        key: String,
        width: Int,
        height: Int,
        filename: String = "$key.jpg"
    ): TransferFile {
        val output = File.createTempFile("preview", ".png", compose.activity.cacheDir)
        writePhoto(output, width, height)
        return TransferFile(key, filename, 12, Uri.fromFile(output).toString())
    }

    private fun writePhoto(output: File, width: Int, height: Int) {
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        image.eraseColor(android.graphics.Color.rgb(56, 90, 72))
        output.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    @Test
    fun securePreviewRendersInBothTheCoverAndItsTile() {
        val output = File.createTempFile("secure-preview", ".png", compose.activity.cacheDir)
        writePhoto(output, 120, 60)
        val bytes = output.readBytes()
        var loads = 0
        val image = TransferFile("image", "private.png", bytes.size.toLong(), null) {
            loads++
            bytes
        }
        val screen = mutableStateOf(GalleryState(id = "share", secure = true, files = listOf(image)))
        showRefreshGallery(screen) {}
        compose.waitUntil(10_000) {
            val tile = compose.onNodeWithTag("tile-image").fetchSemanticsNode().size
            kotlin.math.abs(tile.width - 2 * tile.height) <= 2
        }
        compose.onNodeWithTag("cover-image", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("tile-image").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, loads) }
    }

    @Test
    fun secureCoverAndVisibleTileShareOneRequestAndCancelItWhenLocked() {
        val requests = mutableListOf<TransferRequests>()
        val image = TransferFile("secure", "private.png", 12, null) { request ->
            requests.add(request)
            awaitCancellation()
        }
        val screen = mutableStateOf(GalleryState(id = "share", secure = true, files = listOf(image)))
        showRefreshGallery(screen) {}
        compose.onNodeWithTag("tile-secure").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, requests.size)
            requests.single().checkActive()
            screen.value = GalleryState(id = "share", secure = true, keyPrompt = KeyPrompt())
        }
        compose.onNodeWithTag("tile-secure").assertDoesNotExist()
        compose.runOnIdle {
            val failure = runCatching { requests.single().checkActive() }.exceptionOrNull()
            assertTrue(failure is CancellationException)
        }
    }

    @Test
    fun orderedCoverFluidRowsCaptionsAndDocumentFallback() {
        val longName =
            "a-long-original-photo-name-that-must-ellipsize-while-remaining-accessible.jpg"
        val docs = TransferFile("doc", "notes.pdf", 450, null)
        val bad =
            TransferFile("bad", "missing.png", 23, "file:///missing-snapcopy-test-preview.png")
        val a = photo("a", 60, 90)
        val b = photo("b", 60, 90, longName)
        val wide = photo("wide", 120, 60)
        val listed = listOf(docs, bad, a, b, wide)
        val screen = mutableStateOf(
            GalleryState(
                id = "ui",
                files = listed,
                selected = listed.mapTo(mutableSetOf(), TransferFile::slug)
            ),
        )
        compose.setContent {
            SnapCopyTheme {
                Box(
                    Modifier
                        .width(340.dp)
                        .fillMaxHeight()
                ) {
                    SnapCopyScreen(
                        state = screen.value,
                        onBack = {},
                        onToggle = { key ->
                            val state = screen.value
                            screen.value = state.copy(selected = state.selected - key)
                        },
                        onDownload = {},
                        onOption = {},
                        onScan = {},
                        onCancel = {},
                        onRetryList = {},
                        onFailure = {},
                    ) {}
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("cover-a").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("5 files · 5 selected").assertIsDisplayed()
        compose.onNodeWithTag("gallery").performScrollToKey("a")
        compose.onNodeWithTag("tile-a").performClick()
        compose.onNodeWithContentDescription(longName).assertExists()
        compose.onNodeWithTag("tile-a").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "Not selected"
            )
        )
        compose.onNodeWithTag("gallery").performScrollToKey("wide")
        val wideNode = compose.onNodeWithTag("tile-wide")
        compose.waitUntil(10_000) {
            val grid = compose.onNodeWithTag("gallery").fetchSemanticsNode().size
            val size = wideNode.fetchSemanticsNode().size
            (size.width == grid.width) && (size.width > size.height)
        }
        compose.runOnIdle {
            screen.value = GalleryState(id = "docs", files = listOf(docs), selected = setOf("doc"))
        }
        compose.onNodeWithTag("brand-cover", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("1 file · 1 selected").assertDoesNotExist()
        compose.onNodeWithContentDescription("notes.pdf").assertExists()
        compose.runOnIdle { screen.value = GalleryState(id = "empty") }
        compose.onNodeWithTag("brand-cover", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("0 files", substring = true).assertDoesNotExist()
        compose.onNodeWithText("This transfer is empty.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Download").assertDoesNotExist()
    }

    @Test
    fun refreshRecoversAMissingPreviewAndReloadsAReplacementAtTheSameUrl() {
        val output = File.createTempFile("recover", ".png", compose.activity.cacheDir)
        val file = TransferFile("image", "image.png", 12, Uri.fromFile(output).toString())
        val screen = mutableStateOf(
            GalleryState(
                id = "photos",
                files = listOf(file),
                selected = setOf("image")
            )
        )
        compose.setContent {
            SnapCopyTheme {
                SnapCopyScreen(
                    state = screen.value,
                    onBack = {}, onToggle = {}, onDownload = {}, onOption = {}, onScan = {},
                    onCancel = {}, onRetryList = {}, onFailure = {},
                ) {}
            }
        }

        // The empty file fails to decode. A refresh must retry even if the list is identical.
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("brand-cover", useUnmergedTree = true).fetchSemanticsNodes()
                .isNotEmpty()
        }
        writePhoto(output, 120, 60)
        compose.runOnIdle { screen.value = screen.value.copy(listRevision = 1) }

        fun waitForAspect(expected: Float) {
            compose.waitUntil(10_000) {
                val size = compose.onNodeWithTag("tile-image").fetchSemanticsNode().size
                kotlin.math.abs(size.width.toFloat() / size.height - expected) < .05f
            }
            compose.onNodeWithTag("cover-image", useUnmergedTree = true).assertIsDisplayed()
        }

        waitForAspect(2f)
        writePhoto(output, 120, 90)
        compose.runOnIdle {
            screen.value = screen.value.copy(files = listOf(file.copy(size = 24)), listRevision = 2)
        }
        waitForAspect(4f / 3)
    }

    private val toasts = mutableListOf<String>()

    private fun showRefreshGallery(
        state: State<GalleryState>,
        onBack: () -> Unit = {},
        onRefresh: () -> Unit
    ) {
        compose.setContent {
            SnapCopyTheme {
                SnapCopyScreen(
                    state = state.value,
                    onBack = onBack,
                    onToggle = {},
                    onDownload = {},
                    onOption = {},
                    onScan = {},
                    onCancel = {},
                    onRetryList = onRefresh,
                    showToast = { toasts.add(it) },
                    onFailure = {},
                ) {}
            }
        }
    }

    @Test
    fun pullDownExpandsTheCoverAndRefreshesAnEmptyTransfer() {
        val state = mutableStateOf(GalleryState(id = "empty"))
        var refreshes = 0
        showRefreshGallery(state) { refreshes++ }

        val grid = compose.onNodeWithTag("gallery")
        val expandedTop = grid.getUnclippedBoundsInRoot().top
        grid.performTouchInput { swipeUp() }
        assertTrue(grid.getUnclippedBoundsInRoot().top < expandedTop)

        grid.performTouchInput { swipeDown() }
        compose.runOnIdle { assertEquals(1, refreshes) }
        assertEquals(expandedTop.value, grid.getUnclippedBoundsInRoot().top.value, 1f)
        compose.onNodeWithText("This transfer is empty.", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertTrue(toasts.isEmpty()) }
        compose.runOnIdle { state.value = state.value.copy(listRevision = 1) }
        compose.runOnIdle { assertEquals(listOf("Files refreshed"), toasts) }
    }

    @Test
    fun backAndOptionsStayAlignedAsTheCoverCollapses() {
        val file = photo("header", 120, 90)
        val screen = mutableStateOf(GalleryState(id = "photos", files = listOf(file)))
        showRefreshGallery(screen) {}
        val back = compose.onNodeWithContentDescription("Back")
        val options = compose.onNodeWithContentDescription("Options")
        val header = compose.onNodeWithTag("gallery-header")

        val left = back.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val right = options.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val cover = header.fetchSemanticsNode().boundsInRoot
        assertEquals(left.size, right.size)
        assertEquals(left.center.y, right.center.y, 1f)
        assertEquals(left.left - cover.left, cover.right - right.right, 1f)

        compose.onNodeWithTag("gallery").performTouchInput { swipeUp() }
        assertTrue(header.fetchSemanticsNode().boundsInRoot.height < cover.height)
        assertEquals(left, back.fetchSemanticsNode().boundsInRoot)
        assertEquals(right, options.fetchSemanticsNode().boundsInRoot)
        val title = compose.onNodeWithText("Snap Copy").assertIsDisplayed().fetchSemanticsNode()
        assertTrue(title.boundsInRoot.left > left.right)
        assertTrue(title.boundsInRoot.right < right.left)

        compose.runOnIdle { screen.value = screen.value.copy(preparing = true) }
        back.assertIsNotEnabled()
        options.assertIsNotEnabled()
        compose.runOnIdle { screen.value = GalleryState() }
        back.assertDoesNotExist()
        options.assertIsDisplayed()
    }

    @Test
    fun headerPullConfirmsOnceAfterSuccessAndKeepsBackClickable() {
        val file = photo("mountains", 120, 90)
        val state = mutableStateOf(GalleryState(id = "photos", files = listOf(file)))
        var refreshes = 0
        var backs = 0
        showRefreshGallery(state, onBack = { backs++ }) {
            refreshes++
            state.value = state.value.copy(refreshing = true)
        }

        compose.runOnIdle { assertTrue(toasts.isEmpty()) }
        // A successful foreground reload has no corresponding user gesture.
        compose.runOnIdle { state.value = state.value.copy(listRevision = 1) }
        compose.runOnIdle { assertTrue(toasts.isEmpty()) }

        val header = compose.onNodeWithTag("gallery-header")
        header.performTouchInput { swipeDown(startY = centerY, endY = centerY + 220.dp.toPx()) }
        compose.runOnIdle { assertEquals(1, refreshes) }
        compose.runOnIdle { assertTrue(toasts.isEmpty()) }
        header.performTouchInput { swipeDown(startY = centerY, endY = centerY + 220.dp.toPx()) }
        compose.runOnIdle {
            assertEquals(1, refreshes)
            state.value = state.value.copy(refreshing = false, listRevision = 2)
        }

        compose.runOnIdle { assertEquals(listOf("Files refreshed"), toasts) }
        compose.onNodeWithContentDescription("Back").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, backs) }
        compose.runOnIdle { assertEquals(1, toasts.size) }
    }

    @Test
    fun headerPullRefreshesInPlaceWithTheCoverCollapsed() {
        val files = List(60) { TransferFile("doc-$it", "$it.pdf", 10, null) }
        val state = mutableStateOf(GalleryState(id = "docs", files = files))
        var refreshes = 0
        showRefreshGallery(state) {
            refreshes++
            state.value = state.value.copy(refreshing = true)
        }

        val grid = compose.onNodeWithTag("gallery")
        val header = compose.onNodeWithTag("gallery-header")
        val expanded = header.fetchSemanticsNode().size.height
        grid.performTouchInput { swipeUp() }
        grid.performScrollToKey("doc-30")
        val collapsed = header.fetchSemanticsNode().size.height
        assertTrue(collapsed < expanded)
        val tile = compose.onNodeWithTag("tile-doc-30").assertIsDisplayed()
        val top = tile.getUnclippedBoundsInRoot().top

        fun assertPositionUnchanged() {
            assertEquals(collapsed, header.fetchSemanticsNode().size.height)
            assertEquals(top, tile.assertIsDisplayed().getUnclippedBoundsInRoot().top)
        }

        header.performTouchInput { swipeDown(startY = centerY, endY = centerY + 50.dp.toPx()) }
        compose.runOnIdle { assertEquals(0, refreshes) }
        assertPositionUnchanged()

        header.performTouchInput { swipeDown(startY = centerY, endY = centerY + 220.dp.toPx()) }
        compose.runOnIdle { assertEquals(1, refreshes) }
        assertPositionUnchanged()

        compose.runOnIdle {
            state.value = state.value.copy(
                files = files + TransferFile("new", "new.pdf", 10, null),
                refreshing = false,
                listRevision = 1
            )
        }
        compose.runOnIdle { assertEquals(listOf("Files refreshed"), toasts) }
        assertPositionUnchanged()
    }

    @Test
    fun foregroundLoadingHidesGalleryAndRestoresScrollWhenReady() {
        val files = List(60) { TransferFile("doc-$it", "$it.pdf", 10, null) }
        val gallery = GalleryState(id = "docs", files = files)
        val state = mutableStateOf(gallery)
        showRefreshGallery(state) {}
        compose.onNodeWithTag("gallery").performScrollToKey("doc-30")
        val tile = compose.onNodeWithTag("tile-doc-30")
        val top = tile.assertIsDisplayed().getUnclippedBoundsInRoot().top

        compose.runOnIdle { state.value = gallery.copy(loading = true, refreshing = true) }
        compose.onNodeWithTag("gallery").assertDoesNotExist()
        compose.onNodeWithTag("brand-cover", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("60 files", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Download").assertDoesNotExist()

        compose.runOnIdle { state.value = gallery.copy(listRevision = 1) }
        assertEquals(top, tile.assertIsDisplayed().getUnclippedBoundsInRoot().top)
    }

    @Test
    fun gridDragScrollsBeforeItCanRefresh() {
        val files = List(60) { TransferFile("doc-$it", "$it.pdf", 10, null) }
        val state = mutableStateOf(GalleryState(id = "docs", files = files))
        var refreshes = 0
        showRefreshGallery(state) { refreshes++ }
        val grid = compose.onNodeWithTag("gallery")
        grid.performScrollToKey("doc-30")
        fun position() = grid.fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()

        val before = position()
        grid.performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 220.dp.toPx(), durationMillis = 600)
        }
        val after = position()
        assertTrue(after > 0 && after < before)
        compose.runOnIdle { assertEquals(0, refreshes) }
    }

    @Test
    fun headerRefreshFailureShowsRetryAndOnlySuccessConfirms() {
        val state = mutableStateOf(GalleryState(id = "empty"))
        var refreshes = 0
        showRefreshGallery(state) {
            refreshes++
            state.value = if (refreshes == 1) {
                state.value.copy(refreshError = "Offline")
            } else {
                state.value.copy(refreshError = null, listRevision = 1)
            }
        }

        compose.onNodeWithTag("gallery-header").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 220.dp.toPx())
        }
        compose.runOnIdle { assertEquals(listOf("Offline"), toasts) }
        compose.onNodeWithText("Retry").performClick()
        compose.onNodeWithText("Retry").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf("Offline", "Files refreshed"), toasts)
            assertEquals(2, refreshes)
        }
    }

    @Test
    fun modalBlocksBackAndMakesCancellationExplicit() {
        val doc = TransferFile("d", "sample.pdf", 0, null)
        val screen = mutableStateOf(
            GalleryState(
                id = "batch",
                files = listOf(doc),
                selected = setOf("d"),
                progress = BatchProgress(fraction = .5f),
            ),
        )
        var cancelled = false
        val fontScale = mutableStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(
                    LocalDensity.current.density,
                    fontScale.value
                )
            ) {
                SnapCopyTheme {
                    SnapCopyScreen(
                        state = screen.value,
                        onBack = {},
                        onToggle = {},
                        onDownload = {},
                        onOption = {},
                        onScan = {},
                        onCancel = {
                            cancelled = true
                            screen.value = screen.value.copy(progress = null)
                        },
                        onRetryList = {},
                        onFailure = {},
                    ) {}
                }
            }
        }
        compose.onNodeWithText("Downloading files").assertIsDisplayed()
        compose.onNodeWithText("Downloading keeps your phone awake", substring = true)
            .assertIsDisplayed()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.onNodeWithText("Downloading files").assertIsDisplayed()
        compose.runOnIdle { fontScale.value = 2f }
        compose.onNodeWithText("Cancel").assertIsDisplayed().performClick()
        compose.onNodeWithText("Downloading files").assertDoesNotExist()
        assertTrue(cancelled)
    }
}
