package cc.snapcopy.app

import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.ui.SaveLocationDialog
import cc.snapcopy.app.ui.SnapCopyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SaveLocationDialogDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun assertActive(title: String, vararg following: String) {
        compose.onAllNodes(isSelected()).assertCountEquals(1)
        val active = compose.onNodeWithText(title).assertIsDisplayed().assertIsSelected()
        val bottom = active.fetchSemanticsNode().boundsInRoot.bottom
        for (other in following) {
            val row = compose.onNodeWithText(other).assertIsDisplayed()
            assertTrue(
                "$other must follow $title",
                row.fetchSemanticsNode().boundsInRoot.top >= bottom
            )
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun returningToDownloadsReplacesTheCustomFolderAndAppearsOnlyOnce() {
        val tree = DocumentsContract.buildTreeDocumentUri(
            "com.android.externalstorage.documents", "primary:Pictures/Trip",
        )
        val folder = Destination.Folder(tree.toString())
        val current = mutableStateOf<Destination>(folder)
        var dismissals = 0
        compose.setContent {
            SnapCopyTheme {
                SaveLocationDialog(
                    current = current.value,
                    onDismiss = { dismissals++ },
                    onDownloads = { current.value = Destination.Downloads },
                    onBrowse = { error("Unexpected picker") },
                )
            }
        }
        assertActive("Trip", "Downloads", "Browse folders")
        val proceed = compose.onNodeWithText("Continue").assertIsNotEnabled()
        compose.onNodeWithText("Downloads").performClick().assertIsSelected()
        proceed.assertIsEnabled()
        compose.runOnIdle {
            assertEquals(folder, current.value)
            assertEquals(0, dismissals)
        }
        compose.onNodeWithText("Trip").performClick().assertIsSelected()
        proceed.assertIsNotEnabled()
        compose.onNodeWithText("Downloads").performClick()
        proceed.performClick()
        assertActive("Downloads", "Browse folders")
        compose.onNodeWithText("Snap Copy").assertDoesNotExist()
        proceed.assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, dismissals) }
    }

    @Test
    fun pickedFolderShowsItsNameAndPathAboveOtherChoices() {
        val tree = DocumentsContract.buildTreeDocumentUri(
            "com.android.externalstorage.documents", "primary:Pictures/Trip + Café",
        )
        var browsed = false
        compose.setContent {
            SnapCopyTheme {
                SaveLocationDialog(
                    current = Destination.Folder(tree.toString()),
                    onDismiss = {},
                    onDownloads = { error("Unexpected change to Downloads") },
                    onBrowse = { browsed = true },
                )
            }
        }
        assertActive("Trip + Café", "Browse folders")
        compose.onNodeWithText("Internal storage / Pictures / Trip + Café").assertIsDisplayed()
        compose.onNodeWithText("Snap Copy").assertDoesNotExist()
        if (Build.VERSION.SDK_INT >= 29) assertActive("Trip + Café", "Downloads")
        else compose.onNodeWithText("Downloads").assertDoesNotExist()
        compose.onNodeWithText("Browse folders").performClick().assertIsSelected()
        compose.runOnIdle { assertFalse(browsed) }
        compose.onNodeWithText("Continue").assertIsEnabled().performClick()
        compose.runOnIdle { assertTrue(browsed) }
    }

    @Test
    fun cancelDiscardsThePendingFolder() {
        val open = mutableStateOf(true)
        compose.setContent {
            SnapCopyTheme {
                if (open.value) {
                    SaveLocationDialog(
                        current = Destination.Downloads,
                        onDismiss = { open.value = false },
                        onDownloads = { error("Unexpected change to Downloads") },
                        onBrowse = { error("Unexpected picker") },
                    )
                }
            }
        }
        compose.onNodeWithText("Browse folders").performClick().assertIsSelected()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Save location").assertDoesNotExist()
        compose.runOnIdle { open.value = true }
        assertActive("Downloads", "Browse folders")
        compose.onNodeWithText("Continue").assertIsNotEnabled()
    }
}
