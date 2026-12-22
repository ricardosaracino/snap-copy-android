package cc.snapcopy.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.ui.SnapCopyScreen
import cc.snapcopy.app.ui.SnapCopyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QrScanDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun scanAndDeduplicateAreAvailableBeforeAndDuringTransfers() {
        val gallery = mutableStateOf(GalleryState())
        val busy = mutableStateOf(false)
        var scans = 0
        var cleanups = 0
        compose.setContent {
            SnapCopyTheme {
                SnapCopyScreen(
                    state = gallery.value,
                    onBack = {}, onToggle = {}, onDownload = {}, onFolder = {},
                    onDeduplicate = { cleanups++ },
                    onScan = { scans++ },
                    onCancel = {}, onRetryList = {}, onFailure = {},
                    scanBusy = busy.value,
                ) {}
            }
        }
        val cover = compose.onNodeWithTag("brand-cover", useUnmergedTree = true)
        cover.assertIsDisplayed()
        val instructions = compose.onNodeWithText("Scan a Snap Copy QR code to open a transfer.")
        instructions.assertIsDisplayed()
        assertTrue(instructions.fetchSemanticsNode().boundsInRoot.top > cover.fetchSemanticsNode().boundsInRoot.bottom)
        compose.onNodeWithContentDescription("Snap Copy").assertIsDisplayed()
        compose.onNodeWithText("Snap Copy").assertDoesNotExist()
        val cleanup = compose.onNodeWithText("Deduplicate")
        cleanup.assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, cleanups) }

        compose.onNodeWithText("Scan").assertIsDisplayed().performClick()
        compose.runOnIdle {
            gallery.value = GalleryState(id = "error", listError = "Couldn’t load this transfer.")
        }
        compose.onNodeWithText("Scan").assertIsDisplayed().performClick()
        compose.runOnIdle { gallery.value = GalleryState(id = "empty") }
        compose.onNodeWithText("Scan").assertIsDisplayed().performClick()
        compose.onNodeWithText("Download").assertDoesNotExist()
        compose.runOnIdle {
            gallery.value = GalleryState(
                id = "files",
                files = listOf(TransferFile("a", "a.txt", 1, null)),
                selected = setOf("a")
            )
        }
        val folder = compose.onNodeWithText("Folder").fetchSemanticsNode().boundsInRoot
        val scan = compose.onNodeWithText("Scan").fetchSemanticsNode().boundsInRoot
        val deduplicate = cleanup.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(deduplicate.left >= folder.right)
        assertTrue(scan.left >= deduplicate.right)
        compose.onNodeWithText("Scan").performClick()
        compose.runOnIdle { busy.value = true }
        compose.onNodeWithText("Scan").assertIsNotEnabled()
        cleanup.assertIsNotEnabled()
        compose.runOnIdle {
            busy.value = false
            gallery.value = gallery.value.copy(preparing = true)
        }
        compose.onNodeWithText("Scan").assertIsNotEnabled()
        cleanup.assertIsNotEnabled()
        assertEquals(4, scans)
    }

}
