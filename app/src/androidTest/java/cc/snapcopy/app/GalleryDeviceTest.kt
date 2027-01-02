package cc.snapcopy.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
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
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.ui.AlertBadgeColor
import cc.snapcopy.app.ui.BurnOrange
import cc.snapcopy.app.ui.SnapCopyScreen
import cc.snapcopy.app.ui.SnapCopyTheme
import cc.snapcopy.app.ui.SuccessBadgeColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class GalleryDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val previews = mutableListOf<File>()
    private val toasts = mutableListOf<String>()

    @After
    fun removePreviews() {
        previews.forEach { it.delete() }
    }

    private fun documents() = List(60) { TransferFile("doc-$it", "$it.pdf", 10, null) }

    private fun previewFile() =
        File.createTempFile("preview", ".png", compose.activity.cacheDir).also(previews::add)

    private fun photo(
        key: String,
        width: Int,
        height: Int,
        filename: String = "$key.jpg"
    ): TransferFile {
        val output = previewFile()
        output.writeBytes(photoBytes(width, height))
        return TransferFile(key, filename, 12, Uri.fromFile(output).toString())
    }

    private fun photoBytes(
        width: Int,
        height: Int,
        color: Int = android.graphics.Color.rgb(56, 90, 72),
        draw: Bitmap.() -> Unit = {}
    ): ByteArray {
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(color)
            image.draw()
            val output = ByteArrayOutputStream()
            check(image.compress(Bitmap.CompressFormat.PNG, 100, output))
            return output.toByteArray()
        } finally {
            image.recycle()
        }
    }

    @Test
    fun securePreviewRendersInBothTheCoverAndItsTile() {
        val bytes = photoBytes(120, 60)
        var loads = 0
        val image = TransferFile("image", "private.png", bytes.size.toLong(), null) {
            loads++
            bytes
        }
        val screen = mutableStateOf(GalleryState(id = "share", secure = true, files = listOf(image)))
        showGallery(screen)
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
        showGallery(screen)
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
    fun orderedCoverFluidRowsAndAccessibleDocumentNames() {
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
                selected = listed.mapTo(mutableSetOf(), TransferFile::key)
            ),
        )
        compose.setContent {
            SnapCopyTheme {
                Box(
                    Modifier
                        .width(340.dp)
                        .fillMaxHeight()
                ) {
                    Gallery(screen.value, onToggle = { key ->
                        val state = screen.value
                        screen.value = state.copy(selected = state.selected - key)
                    })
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
        compose.onNodeWithText(longName, useUnmergedTree = true).assertDoesNotExist()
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
        compose.onNode(hasText("Download") and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun refreshRecoversAMissingPreviewAndReloadsAReplacementAtTheSameUrl() {
        val output = previewFile()
        val file = TransferFile("image", "image.png", 12, Uri.fromFile(output).toString())
        val screen = mutableStateOf(
            GalleryState(
                id = "photos",
                files = listOf(file),
                selected = setOf("image")
            )
        )
        showGallery(screen)

        // The empty file fails to decode. A refresh must retry even if the list is identical.
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("brand-cover", useUnmergedTree = true).fetchSemanticsNodes()
                .isNotEmpty()
        }
        output.writeBytes(photoBytes(120, 60))
        compose.runOnIdle { screen.value = screen.value.copy(listRevision = 1) }

        fun waitForAspect(key: String, expected: Float) {
            compose.waitUntil(10_000) {
                val size = compose.onNodeWithTag("tile-$key").fetchSemanticsNode().size
                kotlin.math.abs(size.width.toFloat() / size.height - expected) < .05f
            }
            compose.onNodeWithTag("cover-$key", useUnmergedTree = true).assertIsDisplayed()
        }

        waitForAspect(file.key, 2f)
        output.writeBytes(photoBytes(120, 90))
        val replacement = file.copy(uuid = "c11b5bb1-2389-4fc0-89b5-f8c182cb37c7")
        compose.runOnIdle {
            screen.value = screen.value.withFiles(listOf(replacement)).copy(listRevision = 2)
        }
        waitForAspect(replacement.key, 4f / 3)
        compose.onNodeWithTag("tile-image").assertDoesNotExist()
    }

    @Composable
    private fun Gallery(
        state: GalleryState,
        onBack: () -> Unit = {},
        onToggle: (String) -> Unit = {},
        onCancel: () -> Unit = {},
        onRefresh: () -> Unit = {},
    ) {
        SnapCopyScreen(
            state = state,
            onBack = onBack,
            onToggle = onToggle,
            onDownload = {},
            onOption = {},
            onScan = {},
            onCancel = onCancel,
            onRetryList = onRefresh,
            showToast = { toasts.add(it) },
            onFailure = {},
            onDismissNotice = {},
        )
    }

    private fun showGallery(
        state: State<GalleryState>,
        onBack: () -> Unit = {},
        onRefresh: () -> Unit = {},
    ) {
        compose.setContent {
            SnapCopyTheme {
                Gallery(state.value, onBack = onBack, onRefresh = onRefresh)
            }
        }
    }

    @Test
    fun pullDownExpandsTheCoverAndRefreshesAnEmptyTransfer() {
        val state = mutableStateOf(GalleryState(id = "empty"))
        var refreshes = 0
        showGallery(state) { refreshes++ }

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
    fun downloadCoverAndSelectionStayAlignedWithAndWithoutBurn() {
        val file = photo("portrait", 80, 100)
        val state = mutableStateOf(GalleryState(id = "share", files = listOf(file)))
        showGallery(state)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("cover-portrait", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        val cover = compose.onNodeWithTag("gallery-header").fetchSemanticsNode().boundsInRoot
        val title = compose.onNode(heading and hasText("Download")).assertIsDisplayed().fetchSemanticsNode()
        assertEquals(cover.center.x, title.boundsInRoot.center.x, 1f)
        val counts = compose.onNodeWithText("1 file · 0 selected").assertIsDisplayed().fetchSemanticsNode()
        assertEquals(cover.center.x, counts.boundsInRoot.center.x, 1f)

        fun checkTile() {
            val tile = compose.onNodeWithTag("tile-portrait").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val marker = compose.onNodeWithTag("marker-portrait", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(cover.bottom, tile.top, 1f)
            assertTrue(marker.right < tile.center.x && marker.bottom < tile.center.y)
        }
        checkTile()
        compose.runOnIdle {
            state.value = state.value.copy(
                secure = true, files = listOf(file.copy(burn = true)), selected = setOf(file.key)
            )
        }
        checkTile()
        val burn = compose.onNodeWithTag("burn-portrait", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode()
        assertTrue(burn.boundsInRoot.left > cover.center.x)
        compose.onNodeWithText("Burn", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("tile-portrait").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Selected. Burn after saving")
        )
        compose.runOnIdle {
            state.value = state.value.withFiles(emptyList()).copy(burned = setOf(file.key))
        }
        compose.onNodeWithTag("tile-portrait").assertDoesNotExist()
        compose.onNodeWithText("1 saved · 1 burned").assertIsDisplayed()
        compose.onNodeWithText("No files left in this share.", substring = true).assertIsDisplayed()
    }

    private fun assertWhiteTextContrast(background: Color) {
        val contrast = 1.05f / (background.luminance() + .05f)
        assertTrue("White text contrast was $contrast", contrast >= 4.5f)
    }

    @Test
    fun statusBadgesUseColoredTextWithoutIconsOrFilenames() {
        val file = TransferFile("doc", "notes.pdf", 450, null)
        val gallery = GalleryState(id = "share", files = listOf(file))
        val state = mutableStateOf(gallery)
        showGallery(state)
        val marker = compose.onNodeWithTag("marker-doc", useUnmergedTree = true)

        fun checkBadge(label: String, expected: Color, next: GalleryState) {
            compose.runOnIdle { state.value = next }
            val pixels = marker.assertIsDisplayed().assert(hasText(label)).captureToImage().toPixelMap()
            assertTrue("Wrong $label text color", (0 until pixels.height).any { y ->
                (0 until pixels.width).any { x ->
                    val pixel = pixels[x, y]
                    kotlin.math.abs(pixel.red - expected.red) < .03f &&
                        kotlin.math.abs(pixel.green - expected.green) < .03f &&
                        kotlin.math.abs(pixel.blue - expected.blue) < .03f
                }
            })
            compose.onNodeWithContentDescription(file.filename).assertExists()
            compose.onNodeWithText(file.filename, useUnmergedTree = true).assertDoesNotExist()
        }

        fun result(result: SaveResult) = gallery.copy(results = mapOf(file.key to result))
        checkBadge("Saved", SuccessBadgeColor, result(SaveResult.Saved))
        checkBadge("Failed", AlertBadgeColor, result(SaveResult.Failed("Offline")))
        checkBadge("Uploaded", SuccessBadgeColor, result(SaveResult.Sent))
        checkBadge("Transferred", SuccessBadgeColor, result(SaveResult.Transferred))
        checkBadge("Burned", AlertBadgeColor, result(SaveResult.Burned))
        checkBadge("Pending", BurnOrange, result(SaveResult.Saved).copy(unconfirmed = setOf(file.key)))
        checkBadge("Deleted", AlertBadgeColor, gallery.copy(
            files = emptyList(), deleted = mapOf(file.key to IndexedValue(0, file))
        ))
        compose.onNodeWithTag("tile-doc").assertHasNoClickAction()
        compose.onNodeWithTag("burn-doc", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle {
            state.value = gallery.copy(progress = BatchProgress(fraction = 1f, confirmingKey = file.key, burning = true))
        }
        marker.assert(hasText("Burning"))
    }

    @Test
    @SdkSuppress(minSdkVersion = 31)
    fun coverSoftensPhotoDetailOnlyBehindTheCaption() {
        val bytes = photoBytes(240, 180, android.graphics.Color.WHITE) {
            val canvas = Canvas(this)
            val stripe = Paint().apply { strokeWidth = 4f }
            for (x in 2 until width step 8) {
                canvas.drawLine(x.toFloat(), 0f, x.toFloat(), height.toFloat(), stripe)
            }
        }
        val photo = TransferFile("striped", "striped.png", bytes.size.toLong(), null) { bytes }
        showGallery(mutableStateOf(GalleryState(id = "photos", secure = true, files = listOf(photo))))
        val header = compose.onNodeWithTag("gallery-header")
        val counts = compose.onNodeWithText("1 file · 0 selected")

        // Stay between Back and the left edge of the counts even with Lock in the header.
        fun PixelMap.stripeRange(y: Int): Float {
            val samples = (width / 5 until width / 4).map { x -> this[x, y].red }
            return samples.max() - samples.min()
        }

        compose.waitUntil(10_000) {
            val pixels = header.captureToImage().toPixelMap()
            pixels.stripeRange(pixels.height / 3) > .7f
        }
        fun checkFrost() {
            val top = header.fetchSemanticsNode().boundsInRoot.top
            val y = (counts.fetchSemanticsNode().boundsInRoot.center.y - top).toInt()
            val pixels = header.captureToImage().toPixelMap()
            val detail = pixels.stripeRange(y)
            assertTrue("Stripe contrast behind counts was $detail", detail < .06f)
            assertTrue("Photo obscured by a dark shadow", pixels[pixels.width / 4, y].red > .16f)
        }
        checkFrost()
        compose.onNodeWithTag("gallery").performTouchInput { swipeUp() }
        checkFrost()
    }

    @Test
    fun brightCoverKeepsBothLinesReadableWhenExpandedAndCollapsed() {
        val bytes = photoBytes(120, 90, android.graphics.Color.WHITE)
        val photo = TransferFile("bright", "bright.png", bytes.size.toLong(), null) { bytes }
        showGallery(mutableStateOf(GalleryState(id = "photos", secure = true, files = listOf(photo))))

        val header = compose.onNodeWithTag("gallery-header")
        val heading = compose.onNode(hasText("Download") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val counts = compose.onNodeWithText("1 file · 0 selected")
        compose.waitUntil(10_000) {
            val pixels = header.captureToImage().toPixelMap()
            pixels[pixels.width / 4, pixels.height / 2].luminance() > .7f
        }

        fun checkContrast() {
            val pixels = header.captureToImage().toPixelMap()
            val top = header.fetchSemanticsNode().boundsInRoot.top
            for (line in listOf(heading, counts)) {
                val y = (line.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.y - top).toInt()
                // Sample beside the centered text, clear of the glyphs and header buttons.
                assertWhiteTextContrast(pixels[pixels.width / 4, y])
            }
        }

        val expanded = header.fetchSemanticsNode().size.height
        checkContrast()
        compose.onNodeWithTag("gallery").performTouchInput { swipeUp() }
        assertTrue(header.fetchSemanticsNode().size.height < expanded)
        checkContrast()
    }

    @Test
    fun backAndOptionsStayAlignedAsTheCoverCollapses() {
        val file = photo("header", 120, 90)
        val screen = mutableStateOf(GalleryState(id = "photos", files = listOf(file)))
        showGallery(screen)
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
        val title = compose.onNode(hasText("Download") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assertIsDisplayed().fetchSemanticsNode()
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
        showGallery(state, onBack = { backs++ }) {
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
        val files = documents()
        val state = mutableStateOf(GalleryState(id = "docs", files = files))
        var refreshes = 0
        showGallery(state) {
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
        val files = documents()
        val gallery = GalleryState(id = "docs", files = files)
        val state = mutableStateOf(gallery)
        showGallery(state)
        compose.onNodeWithTag("gallery").performScrollToKey("doc-30")
        val tile = compose.onNodeWithTag("tile-doc-30")
        val top = tile.assertIsDisplayed().getUnclippedBoundsInRoot().top

        compose.runOnIdle { state.value = gallery.copy(loading = true, refreshing = true) }
        compose.onNodeWithTag("gallery").assertDoesNotExist()
        compose.onNodeWithTag("brand-cover", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("60 files", substring = true).assertDoesNotExist()
        compose.onNode(hasText("Download") and hasClickAction()).assertDoesNotExist()

        compose.runOnIdle { state.value = gallery.copy(listRevision = 1) }
        assertEquals(top, tile.assertIsDisplayed().getUnclippedBoundsInRoot().top)
    }

    @Test
    fun gridDragScrollsBeforeItCanRefresh() {
        val files = documents()
        val state = mutableStateOf(GalleryState(id = "docs", files = files))
        var refreshes = 0
        showGallery(state) { refreshes++ }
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
        showGallery(state) {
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
                    Gallery(screen.value, onCancel = {
                        cancelled = true
                        screen.value = screen.value.copy(progress = null)
                    })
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
