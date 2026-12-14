package cc.snapcopy.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.ui.SnapCopyScreen
import cc.snapcopy.app.ui.SnapCopyTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class GalleryDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun photo(key: String, width: Int, height: Int, filename: String = "$key.jpg"): TransferFile {
        val output = File.createTempFile("preview", ".png", compose.activity.cacheDir)
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        image.eraseColor(android.graphics.Color.rgb(56, 90, 72))
        output.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        return TransferFile(key, filename, 12, Uri.fromFile(output).toString())
    }

    @Test fun orderedCoverFluidRowsCaptionsAndDocumentFallback() {
        val longName = "a-long-original-photo-name-that-must-ellipsize-while-remaining-accessible.jpg"
        val docs = TransferFile("doc", "notes.pdf", 450, null)
        val bad = TransferFile("bad", "missing.png", 23, "file:///missing-snapcopy-test-preview.png")
        val a = photo("a", 60, 90)
        val b = photo("b", 60, 90, longName)
        val wide = photo("wide", 120, 60)
        val listed = listOf(docs, bad, a, b, wide)
        val screen = mutableStateOf(
            GalleryState(id = "ui", files = listed, selected = listed.mapTo(mutableSetOf(), TransferFile::encFilename)),
        )
        compose.setContent {
            SnapCopyTheme {
                Box(Modifier.width(340.dp).fillMaxHeight()) {
                    SnapCopyScreen(
                        state = screen.value,
                        onBack = {},
                        onToggle = { key ->
                            val state = screen.value
                            screen.value = state.copy(selected = state.selected - key)
                        },
                        onDownload = {},
                        onFolder = {},
                        onScan = {},
                        onCancel = {},
                        onRetryList = {},
                        onFailure = {},
                    ) {}
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("cover-a").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("gallery").performScrollToKey("a")
        compose.onNodeWithTag("tile-a").performClick()
        compose.onNodeWithContentDescription(longName).assertExists()
        compose.onNodeWithTag("tile-a").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not selected"))
        compose.onNodeWithTag("gallery").performScrollToKey("wide")
        val wideNode = compose.onNodeWithTag("tile-wide")
        compose.waitUntil(10_000) {
            val grid = compose.onNodeWithTag("gallery").fetchSemanticsNode().size
            val size = wideNode.fetchSemanticsNode().size
            (size.width == grid.width) && (size.width > size.height)
        }
        compose.runOnIdle { screen.value = GalleryState(id = "docs", files = listOf(docs), selected = setOf("doc")) }
        compose.onNodeWithTag("brand-cover", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("notes.pdf").assertExists()
        compose.runOnIdle { screen.value = GalleryState(id = "empty") }
        compose.onNodeWithTag("brand-cover", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("This transfer is empty.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Download").assertDoesNotExist()
    }

    @Test fun modalBlocksBackAndMakesCancellationExplicit() {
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
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale.value)) {
                SnapCopyTheme {
                    SnapCopyScreen(
                        state = screen.value,
                        onBack = {},
                        onToggle = {},
                        onDownload = {},
                        onFolder = {},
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
        compose.onNodeWithText("Downloading keeps your phone awake", substring = true).assertIsDisplayed()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.onNodeWithText("Downloading files").assertIsDisplayed()
        compose.runOnIdle { fontScale.value = 2f }
        compose.onNodeWithText("Cancel").assertIsDisplayed().performClick()
        compose.onNodeWithText("Downloading files").assertDoesNotExist()
        assertTrue(cancelled)
    }
}
