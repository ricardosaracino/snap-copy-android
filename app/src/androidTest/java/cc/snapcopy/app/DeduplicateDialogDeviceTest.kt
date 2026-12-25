package cc.snapcopy.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.snapcopy.app.data.DeleteOrder
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.Duplicate
import cc.snapcopy.app.data.DuplicatePlan
import cc.snapcopy.app.data.SavedFile
import cc.snapcopy.app.ui.DeduplicateDialog
import cc.snapcopy.app.ui.SnapCopyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeduplicateDialogDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun deletingRequiresAnOrderAndASeparateConfirmation() {
        val destination = Destination.DownloadRoot
        val choice = Cleanup.Choose(destination)
        val dialog = mutableStateOf<Cleanup>(choice)
        val old = SavedFile("1", "a", 10, 1)
        val recent = SavedFile("2", "b", 10, 2)
        var deletions = 0
        compose.setContent {
            SnapCopyTheme {
                DeduplicateDialog(
                    cleanup = dialog.value,
                    onScan = { order ->
                        val pair = if (order == DeleteOrder.NEWEST_FIRST) {
                            Duplicate(old, recent, "hash")
                        } else {
                            Duplicate(recent, old, "hash")
                        }
                        dialog.value = Cleanup.Review(
                            DuplicatePlan(destination, order, listOf(pair), 0),
                        )
                    },
                    onCancel = { dialog.value = choice },
                    onDelete = {
                        deletions++
                        dialog.value = Cleanup.Result("Cleanup complete", 1)
                    },
                )
            }
        }

        compose.onNodeWithText("Continue").assertIsNotEnabled()
        compose.onNodeWithText(
            "Only files saved by Snap Copy will be checked. Subfolders are skipped. " +
                "Files are compared by content and sorted by last modified."
        ).assertExists()
        val oldest = compose.onNodeWithText("Keep oldest").performScrollTo().performClick()
        val newest = compose.onNodeWithText("Keep newest")
        val left = newest.fetchSemanticsNode().boundsInRoot
        val right = oldest.assertIsSelected().fetchSemanticsNode().boundsInRoot
        assertEquals(left.top, right.top)
        assertTrue(left.right <= right.left)
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Keep the oldest copy of each file.").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        newest.performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Keep the newest copy of each file.").assertExists()
        compose.runOnIdle { assertEquals(0, deletions) }
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("1 file deleted.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, deletions) }
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Deduplicate files").assertIsDisplayed()
    }

    @Test
    fun emptyAndPartialResultsShowActualCounts() {
        val result = mutableStateOf(Cleanup.Result("No duplicates found", 0))
        compose.setContent {
            SnapCopyTheme {
                DeduplicateDialog(result.value, onScan = {}, onDelete = {}, onCancel = {})
            }
        }
        compose.onNodeWithText("No duplicates found").assertIsDisplayed()
        compose.onNodeWithText("0 files deleted.").assertIsDisplayed()
        compose.runOnIdle { result.value = Cleanup.Result("Cleanup complete", 3, skipped = 1) }
        compose.onNodeWithText("3 files deleted.").assertIsDisplayed()
        compose.onNodeWithText("1 file skipped.").assertIsDisplayed()
    }
}
