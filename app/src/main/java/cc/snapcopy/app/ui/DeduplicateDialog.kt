package cc.snapcopy.app.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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
  }
}

@Composable
private fun ChooseOrder(
  destination: Destination,
  onScan: (DeleteOrder) -> Unit,
  onCancel: () -> Unit,
) {

  var choice by rememberSaveable(destination) { mutableStateOf<DeleteOrder?>(null) }

  AlertDialog(
    onDismissRequest = onCancel,
    title = { Text("Deduplicate files") },
    text = {
      Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(saveLocationLabel(destination), color = MaterialTheme.colorScheme.primary)
        Text(
          if (destination is Destination.Folder) {
            "Check all accessible files in this folder, including files saved by other apps."
          } else {
            "Check only files saved by Snap Copy in this folder."
          },
        )
        Text("Subfolders are skipped. Files are compared by content and ordered by last modified.")
        Column(Modifier.selectableGroup()) {
          for (order in DeleteOrder.entries) {
            Row(
              Modifier
                .fillMaxWidth()
                .selectable(choice == order, role = Role.RadioButton) { choice = order }
                .padding(vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              RadioButton(selected = choice == order, onClick = null)
              Column {
                Text(
                  if (order == DeleteOrder.OLDEST_FIRST) {
                    "Delete oldest first"
                  } else {
                    "Delete newest first"
                  },
                  style = MaterialTheme.typography.titleSmall,
                )
                Text(order.keptCopy(), color = Muted)
              }
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = { choice?.let(onScan) }, enabled = choice != null) {
        Text("Continue")
      }
    },
    dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
  )
}

private fun DeleteOrder.keptCopy(): String =
  if (this == DeleteOrder.OLDEST_FIRST) "Keep the newest copy" else "Keep the oldest copy"

@Composable
private fun ConfirmDeletion(plan: DuplicatePlan, onDelete: () -> Unit, onCancel: () -> Unit) {

  val size = Formatter.formatFileSize(LocalContext.current, plan.bytes)
  val count = if (plan.count == 1) "1 duplicate" else "${plan.count} duplicates"

  AlertDialog(
    onDismissRequest = onCancel,
    title = { Text("Delete duplicate files?") },
    text = {
      Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(saveLocationLabel(plan.destination), color = MaterialTheme.colorScheme.primary)
        Text("$count · $size", style = MaterialTheme.typography.titleMedium)
        Text("${plan.order.keptCopy()} of each file.")
        if (plan.skipped > 0) {
          Text("Files skipped during the scan: ${plan.skipped}.")
        }
        Text("Snap Copy can’t undo deletions.", color = Amber)
      }
    },
    confirmButton = {
      TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    },
    dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
  )
}

@Composable
private fun CleanupProgress(progress: Cleanup.Working, onCancel: () -> Unit) {

  AlertDialog(
    onDismissRequest = {},
    title = { Text(if (progress.deleting) "Deleting duplicates" else "Checking for duplicates") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (progress.total == 0) {
          LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
          Text("${progress.checked} of ${progress.total} checked")
          LinearProgressIndicator(
            progress = { progress.checked.toFloat() / progress.total },
            modifier = Modifier.fillMaxWidth(),
          )
        }

        if (progress.deleting) {
          Text("Files deleted: ${progress.deleted}")
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onCancel, enabled = !progress.cancelling) {
        Text(if (progress.cancelling) "Cancelling…" else "Cancel")
      }
    },
  )
}
