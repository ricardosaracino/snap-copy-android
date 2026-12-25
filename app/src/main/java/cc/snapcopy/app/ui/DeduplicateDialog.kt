package cc.snapcopy.app.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cc.snapcopy.app.Cleanup
import cc.snapcopy.app.data.DeleteOrder
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.DuplicatePlan

@Composable
internal fun DeduplicateDialog(
  cleanup: Cleanup,
  onScan: (DeleteOrder) -> Unit,
  onDelete: () -> Unit,
  onCancel: () -> Unit,
) {

  when (cleanup) {
    is Cleanup.Choose -> ChooseOrder(cleanup.destination, onScan, onCancel)
    is Cleanup.Review -> ConfirmDeletion(cleanup.plan, onDelete, onCancel)
    is Cleanup.Working -> CleanupProgress(cleanup, onCancel)
    is Cleanup.Result -> SnapCopyDialog(cleanup.title, "Close", onCancel) {
      Text(if (cleanup.deleted == 1) "1 file deleted." else "${cleanup.deleted} files deleted.")
      if (cleanup.skipped > 0) {
        Text(if (cleanup.skipped == 1) "1 file skipped." else "${cleanup.skipped} files skipped.")
      }
      cleanup.detail?.let { Text(it) }
    }
  }
}

@Composable
private fun ChooseOrder(
  destination: Destination,
  onScan: (DeleteOrder) -> Unit,
  onCancel: () -> Unit,
) {

  var choice by rememberSaveable(destination) { mutableStateOf<DeleteOrder?>(null) }

  SnapCopyDialog(
    title = "Deduplicate files",
    action = "Continue",
    onAction = { choice?.let(onScan) },
    onCancel = onCancel,
    enabled = choice != null,
  ) {
    Text(saveLocationLabel(destination))
    val scope = if (destination is Destination.Folder) {
      "All accessible files in this folder will be checked, including files saved by other apps."
    } else {
      "Only files saved by Snap Copy will be checked."
    }
    Text(
      "$scope Subfolders are skipped. Files are compared by content and sorted by last modified.",
    )
    Row(
      Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      for (order in DeleteOrder.entries) {
        DialogOption(
          label = if (order == DeleteOrder.OLDEST_FIRST) "Keep newest" else "Keep oldest",
          active = choice == order,
          modifier = Modifier.weight(1f).fillMaxHeight(),
        ) { choice = order }
      }
    }
  }
}

@Composable
private fun ConfirmDeletion(plan: DuplicatePlan, onDelete: () -> Unit, onCancel: () -> Unit) {

  val size = Formatter.formatFileSize(LocalContext.current, plan.bytes)
  val count = if (plan.count == 1) "1 duplicate" else "${plan.count} duplicates"
  val keep = if (plan.order == DeleteOrder.OLDEST_FIRST) "newest" else "oldest"

  SnapCopyDialog(
    title = "Delete duplicate files?",
    action = "Delete",
    onAction = onDelete,
    onCancel = onCancel,
    destructive = true,
  ) {
    Text(saveLocationLabel(plan.destination))
    Text("$count · $size", style = MaterialTheme.typography.titleSmall)
    Text("Keep the $keep copy of each file.")
    if (plan.skipped > 0) {
      Text("Files skipped during the scan: ${plan.skipped}.")
    }
    Text("Snap Copy can’t undo deletions.", color = MaterialTheme.colorScheme.error)
  }
}

@Composable
private fun CleanupProgress(progress: Cleanup.Working, onCancel: () -> Unit) {

  ProgressDialog(
    title = if (progress.deleting) "Deleting duplicates" else "Checking for duplicates",
    cancelling = progress.cancelling,
    onCancel = onCancel,
  ) {
    if (progress.total == 0) {
      DialogProgress()
    } else {
      Text("${progress.checked} of ${progress.total} checked")
      DialogProgress(progress.checked.toFloat() / progress.total)
    }
    if (progress.deleting) {
      Text("Files deleted: ${progress.deleted}")
    }
  }
}
