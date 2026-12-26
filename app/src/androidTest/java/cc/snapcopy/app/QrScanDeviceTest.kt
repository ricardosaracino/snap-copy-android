package cc.snapcopy.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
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

    private fun assertCenteredActions(vararg labels: String): Float {
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val pill = compose.onNodeWithTag("gallery-actions")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(screen.center.x, pill.center.x, 1f)
        val buttons = labels.map {
            compose.onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        assertEquals(pill.center.x, (buttons.first().left + buttons.last().right) / 2f, 1f)
        val spacing = buttons[1].center.x - buttons[0].center.x
        for ((left, right) in buttons.zipWithNext()) {
            assertTrue(left.right <= right.left)
            assertEquals(left.width, right.width, 1f)
            assertEquals(left.center.y, right.center.y, 1f)
            assertEquals(spacing, right.center.x - left.center.x, 1f)
        }
        return pill.width
    }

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
        val compactWidth = assertCenteredActions("Dedup", "Scan")
        val cleanup = compose.onNodeWithText("Dedup")
        val buttonWidth = cleanup.fetchSemanticsNode().boundsInRoot.width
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
        compose.onNodeWithText("Folder").assertDoesNotExist()
        val standardWidth = assertCenteredActions("Dedup", "Scan", "Download")
        assertEquals(buttonWidth, standardWidth - compactWidth, 1f)
        compose.runOnIdle { gallery.value = gallery.value.copy(secure = true) }
        val secureWidth = assertCenteredActions("Lock", "Dedup", "Scan", "Download")
        assertEquals(buttonWidth, secureWidth - standardWidth, 1f)
        compose.runOnIdle {
            gallery.value = gallery.value.copy(results = mapOf("a" to SaveResult.Failed("Offline")))
        }
        assertEquals(secureWidth, assertCenteredActions("Lock", "Dedup", "Scan", "Retry failed"), 1f)
        val back = compose.onNodeWithContentDescription("Back").assertIsEnabled()
        val options = compose.onNodeWithContentDescription("Options").assertIsEnabled()
        compose.onNodeWithText("Scan").performClick()
        compose.runOnIdle { busy.value = true }
        compose.onNodeWithText("Scan").assertIsNotEnabled()
        back.assertIsNotEnabled()
        options.assertIsNotEnabled()
        cleanup.assertIsNotEnabled()
        compose.runOnIdle { busy.value = false }
        back.assertIsEnabled()
        options.assertIsEnabled()
        compose.runOnIdle {
            gallery.value = gallery.value.copy(preparing = true)
        }
        compose.onNodeWithText("Scan").assertIsNotEnabled()
        cleanup.assertIsNotEnabled()
        assertEquals(4, scans)
        compose.runOnIdle { gallery.value = GalleryState() }
        assertEquals(compactWidth, assertCenteredActions("Dedup", "Scan"), 1f)
    }

}
