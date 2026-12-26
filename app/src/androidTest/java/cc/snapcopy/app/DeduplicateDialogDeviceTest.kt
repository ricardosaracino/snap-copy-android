package cc.snapcopy.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.snapcopy.app.data.CleanupAccess
import cc.snapcopy.app.data.DeleteOrder
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.Duplicate
import cc.snapcopy.app.data.DuplicatePlan
import cc.snapcopy.app.data.SavedFile
import cc.snapcopy.app.ui.DeduplicateDialog
import cc.snapcopy.app.ui.SaveLocationDialog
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
    fun duplicateChoicesMatchTheFolderRows() {
        val showFolders = mutableStateOf(true)
        compose.setContent {
            SnapCopyTheme {
                if (showFolders.value) {
                    SaveLocationDialog(Destination.Downloads, {}, {}, {})
                } else {
                    DeduplicateDialog(Cleanup.Choose(Destination.Downloads), {}, {}, {}, {})
                }
            }
        }

        fun row(label: String) = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
        fun labelStart(label: String) = compose.onNodeWithText(label, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left

        val folder = row("Downloads")
        val start = labelStart("Downloads")
        val gap = row("Browse folders").top - folder.bottom
        compose.runOnIdle { showFolders.value = false }

        val newest = row("Keep newest")
        val oldest = row("Keep oldest")
        assertEquals(folder.width, newest.width)
        assertEquals(folder.width, oldest.width)
        assertEquals(start, labelStart("Keep newest"))
        assertEquals(start, labelStart("Keep oldest"))
        assertTrue(oldest.top >= newest.bottom)
        assertEquals(gap, oldest.top - newest.bottom)
        compose.onNodeWithText("Review older copies for deletion").assertExists()
        compose.onNodeWithText("Review newer copies for deletion").assertExists()
    }

    @Test
    fun accessDialogExplainsTheScopeAndWaitsForConsent() {
        val request = Cleanup.Access(Destination.Downloads, CleanupAccess.ALL_FILES)
        val requests = mutableListOf<Cleanup.Access>()
        var cancelled = false
        compose.setContent {
            SnapCopyTheme {
                DeduplicateDialog(
                    request,
                    onScan = { error("Unexpected scan") },
                    onDelete = { error("Unexpected delete") },
                    onCancel = { cancelled = true },
                    onAccess = { requests.add(it) },
                )
            }
        }
        compose.onNodeWithText("Check all files in Downloads?").assertIsDisplayed()
        compose.onNodeWithText("across shared storage", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle {
            assertTrue(cancelled)
            assertTrue(requests.isEmpty())
        }
        compose.onNodeWithText("Open settings").performClick()
        compose.runOnIdle { assertEquals(request, requests.single()) }
    }

    @Test
    fun deletingRequiresAnOrderAndASeparateConfirmation() {
        val destination = Destination.Downloads
        val choice = Cleanup.Choose(destination)
        val dialog = mutableStateOf<Cleanup>(choice)
        val old = SavedFile("1", "a", 10, 1)
        val recent = SavedFile("2", "b", 10, 2)
        val scans = mutableListOf<DeleteOrder>()
        var deletions = 0
        compose.setContent {
            SnapCopyTheme {
                DeduplicateDialog(
                    cleanup = dialog.value,
                    onAccess = { error("Unexpected folder request") },
                    onScan = { order ->
                        scans += order
                        val pair = if (order == DeleteOrder.NEWEST_FIRST) {
                            Duplicate(old, recent, "hash")
                        } else {
                            Duplicate(recent, old, "hash")
                        }
                        dialog.value = Cleanup.Review(
                            DuplicatePlan(destination, listOf(pair), 0),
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
            "Check all files in this folder, including files saved by other apps.",
            substring = true,
        ).assertExists()
        compose.onNodeWithText("Keep oldest").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Keep the oldest copy of each file.").assertDoesNotExist()
        compose.onNodeWithText("1 duplicate ·", substring = true).assertIsDisplayed()
        compose.onNodeWithText("This action can’t be undone.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(DeleteOrder.NEWEST_FIRST, scans.single()) }
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Keep newest").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Keep the newest copy of each file.").assertDoesNotExist()
        compose.onNodeWithText("This action can’t be undone.").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(DeleteOrder.OLDEST_FIRST, scans.last())
            assertEquals(0, deletions)
        }
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("1 file deleted.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, deletions) }
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Deduplicate files").assertIsDisplayed()
    }

    @Test
    fun oneDialogStaysOpenFromAccessThroughReviewAndDeletion() {
        val destination = Destination.Downloads
        val dialog = mutableStateOf<Cleanup>(Cleanup.Access(destination, CleanupAccess.ALL_FILES))
        val checking = Cleanup.Working(Cleanup.Operation.SCAN, total = 2)
        val deleting = Cleanup.Working(Cleanup.Operation.DELETE, total = 1)
        var deletions = 0
        var closed = false
        compose.setContent {
            SnapCopyTheme(systemColors = true) {
                DeduplicateDialog(
                    cleanup = dialog.value,
                    onAccess = { dialog.value = Cleanup.Working(Cleanup.Operation.CHECK_ACCESS) },
                    onScan = { dialog.value = checking },
                    onDelete = {
                        deletions++
                        dialog.value = deleting
                    },
                    onCancel = { closed = true },
                )
            }
        }
        val window = compose.onNode(isDialog()).fetchSemanticsNode().id
        fun checkPage(title: String) {
            compose.onNodeWithText(title).assertIsDisplayed()
            assertEquals(window, compose.onNode(isDialog()).fetchSemanticsNode().id)
        }

        checkPage("Check all files in Downloads?")
        compose.onNodeWithText("Open settings").performClick()
        checkPage("Checking folder access")
        compose.runOnIdle { dialog.value = Cleanup.Choose(destination) }
        checkPage("Deduplicate files")
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        compose.onNodeWithText("Keep newest").performScrollTo().performClick()
        compose.onNodeWithText("Continue").performClick()
        checkPage("Checking for duplicates")
        compose.onNodeWithText("Delete").assertDoesNotExist()
        compose.runOnIdle {
            val remove = SavedFile("1", "a", 10, 1)
            val keep = SavedFile("2", "b", 10, 2)
            val pairs = listOf(Duplicate(keep, remove, "hash"))
            dialog.value = Cleanup.Review(DuplicatePlan(destination, pairs, skipped = 0))
        }
        checkPage("Delete duplicate files?")
        compose.onNodeWithText("1 duplicate ·", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, deletions) }
        compose.onNodeWithText("Delete").performClick()
        checkPage("Deleting duplicates")
        compose.onNodeWithText("Delete").assertDoesNotExist()
        compose.onNodeWithText("Files deleted: 0").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, deletions)
            dialog.value = Cleanup.Result("Cleanup complete", 1)
        }
        checkPage("Cleanup complete")
        compose.onNodeWithText("1 file deleted.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        compose.onNodeWithText("Close").performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test
    fun emptyAndPartialResultsShowActualCounts() {
        val result = mutableStateOf<Cleanup>(Cleanup.Working(Cleanup.Operation.SCAN))
        compose.setContent {
            SnapCopyTheme {
                DeduplicateDialog(result.value, onScan = {}, onDelete = {}, onCancel = {}, onAccess = {})
            }
        }
        compose.onNodeWithText("Checking for duplicates").assertIsDisplayed()
        val window = compose.onNode(isDialog()).fetchSemanticsNode().id
        compose.runOnIdle { result.value = Cleanup.Result("No duplicates found", 0) }
        compose.onNodeWithText("No duplicates found").assertIsDisplayed()
        assertEquals(window, compose.onNode(isDialog()).fetchSemanticsNode().id)
        compose.onNodeWithText("Delete").assertDoesNotExist()
        compose.onNodeWithText("0 files deleted.").assertIsDisplayed()
        compose.runOnIdle { result.value = Cleanup.Result("Cleanup complete", 3, skipped = 1) }
        compose.onNodeWithText("3 files deleted.").assertIsDisplayed()
        compose.onNodeWithText("1 file skipped.").assertIsDisplayed()
    }
}
