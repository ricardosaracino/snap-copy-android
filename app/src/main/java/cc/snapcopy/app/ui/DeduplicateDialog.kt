package cc.snapcopy.app.ui

import android.text.format.Formatter
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import cc.snapcopy.app.Cleanup
import cc.snapcopy.app.R
import cc.snapcopy.app.data.CleanupAccess
import cc.snapcopy.app.data.DeleteOrder
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.DuplicatePlan

@Composable
internal fun DeduplicateDialog(
  cleanup: Cleanup,
  onScan: (DeleteOrder) -> Unit,
  onDelete: () -> Unit,
  onCancel: () -> Unit,
  onAccess: (Cleanup.Access) -> Unit,
) {

  val page = when (cleanup) {
    is Cleanup.Access -> accessPage(cleanup, { onAccess(cleanup) }, onCancel)
    is Cleanup.Choose -> orderPage(cleanup.destination, onScan, onCancel)
    is Cleanup.Review -> reviewPage(cleanup.plan, onDelete, onCancel)
    is Cleanup.Working -> cleanupProgressPage(cleanup, onCancel)
    is Cleanup.Result -> DialogPage(cleanup.title, "Close", onCancel) {
      Text(if (cleanup.deleted == 1) "1 file deleted." else "${cleanup.deleted} files deleted.")
      if (cleanup.skipped > 0) {
        Text(if (cleanup.skipped == 1) "1 file skipped." else "${cleanup.skipped} files skipped.")
      }
      cleanup.detail?.let { Text(it) }
    }
  }
  SnapCopyDialog(page)
}

private fun accessPage(
  request: Cleanup.Access,
  onContinue: () -> Unit,
  onCancel: () -> Unit,
): DialogPage {

  val allFiles = request.required == CleanupAccess.ALL_FILES
  return DialogPage(
    title = if (allFiles) "Check all files in Downloads?" else "Allow folder access?",
    action = if (allFiles) "Open settings" else "Continue",
    onAction = onContinue,
    onCancel = onCancel,
  ) {
    if (allFiles) {
      Text(
        "All files access lets Snap Copy read and change files across shared storage. " +
          "Deduplicate checks only files directly in Downloads.",
      )
      Text("Allow Snap Copy to manage all files in Android settings, then return here.")
    } else {
      Text(saveLocationLabel(request.destination))
      Text("Select this folder in Android and allow access to include files saved by other apps.")
    }
    Text("You’ll review duplicates before deleting anything.")
  }
}

@Composable
private fun orderPage(
  destination: Destination,
  onScan: (DeleteOrder) -> Unit,
  onCancel: () -> Unit,
): DialogPage =
  choicePage(
    title = "Deduplicate files",
    onContinue = onScan,
    onCancel = onCancel,
  ) { choice, select ->
    Text(saveLocationLabel(destination))
    Text(
      "Check all files in this folder, including files saved by other apps. " +
        "Subfolders are skipped. Files are compared by content and sorted by last modified.",
    )
    DialogOption(
      label = "Keep newest",
      active = choice == DeleteOrder.OLDEST_FIRST,
      description = "Review older copies for deletion",
      icon = R.drawable.ic_deduplicate,
    ) { select(DeleteOrder.OLDEST_FIRST) }
    DialogOption(
      label = "Keep oldest",
      active = choice == DeleteOrder.NEWEST_FIRST,
      description = "Review newer copies for deletion",
      icon = R.drawable.ic_deduplicate,
    ) { select(DeleteOrder.NEWEST_FIRST) }
  }

private fun reviewPage(
  plan: DuplicatePlan,
  onDelete: () -> Unit,
  onCancel: () -> Unit,
): DialogPage =
  DialogPage(
    title = "Delete duplicate files?",
    action = "Delete",
    onAction = onDelete,
    onCancel = onCancel,
  ) {
    val size = Formatter.formatFileSize(LocalContext.current, plan.bytes)
    val count = if (plan.count == 1) "1 duplicate" else "${plan.count} duplicates"
    Text(saveLocationLabel(plan.destination))
    Text("$count · $size", style = MaterialTheme.typography.titleSmall)
    if (plan.skipped > 0) {
      Text("Files skipped during the scan: ${plan.skipped}.")
    }
    Text("This action can’t be undone.")
  }

private fun cleanupProgressPage(progress: Cleanup.Working, onCancel: () -> Unit): DialogPage =
  progressPage(
    title = when (progress.operation) {
      Cleanup.Operation.CHECK_ACCESS -> "Checking folder access"
      Cleanup.Operation.SCAN -> "Checking for duplicates"
      Cleanup.Operation.DELETE -> "Deleting duplicates"
    },
    cancelling = progress.cancelling,
    onCancel = onCancel,
  ) {
    if (progress.total == 0) {
      DialogProgress()
    } else {
      Text("${progress.checked} of ${progress.total} checked")
      DialogProgress(progress.checked.toFloat() / progress.total)
    }
    if (progress.operation == Cleanup.Operation.DELETE) {
      Text("Files deleted: ${progress.deleted}")
    }
  }
