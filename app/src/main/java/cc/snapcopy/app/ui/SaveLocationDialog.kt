package cc.snapcopy.app.ui

import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import cc.snapcopy.app.R
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.folderDisplayName
import cc.snapcopy.app.data.primaryStoragePath

private enum class FolderChoice {

  CURRENT,
  DOWNLOADS,
  BROWSE,
}

private data class FolderItem(
  val title: String,
  val description: String,
  val icon: Int = R.drawable.ic_folder,
)

private val downloads =
  FolderItem("Downloads", "Internal storage / Download", R.drawable.ic_download)

private val browse = FolderItem("Browse folders", "Choose another location")

@Composable
internal fun SaveLocationDialog(
  current: Destination,
  onDismiss: () -> Unit,
  onDownloads: () -> Unit,
  onBrowse: () -> Unit,
) {
  val active = folderItem(current)
  val selected = if (active == downloads) FolderChoice.DOWNLOADS else FolderChoice.CURRENT

  ChoiceDialog(
    title = GalleryDialog.FOLDER.title,
    current = selected,
    onContinue = { choice ->
      onDismiss()
      when (choice) {
        FolderChoice.CURRENT -> Unit
        FolderChoice.DOWNLOADS -> onDownloads()
        FolderChoice.BROWSE -> onBrowse()
      }
    },
    onCancel = onDismiss,
  ) { choice, select ->
    FolderOption(active, choice == selected) { select(selected) }

    if (Build.VERSION.SDK_INT >= 29 && active != downloads) {
      FolderOption(downloads, choice == FolderChoice.DOWNLOADS) { select(FolderChoice.DOWNLOADS) }
    }

    FolderOption(browse, choice == FolderChoice.BROWSE) { select(FolderChoice.BROWSE) }
  }
}

@Composable
private fun folderItem(destination: Destination): FolderItem =
  when (destination) {
    Destination.Downloads -> downloads
    is Destination.Folder -> customFolder(destination)
  }

@Composable
internal fun saveLocationLabel(destination: Destination): String {
  val item = folderItem(destination)
  return if (destination is Destination.Folder) item.title else item.description
}

@Composable
private fun customFolder(folder: Destination.Folder): FolderItem {
  val tree = remember(folder) { folder.uri.toUri() }

  remember(tree) { localFolder(tree) }?.let { return it }

  val resolver = LocalContext.current.contentResolver

  val item by produceState(FolderItem("Custom folder", "Loading folder name…"), tree, resolver) {
    val name = resolver.folderDisplayName(tree)

    value =
      if (name == null) {
        FolderItem("Custom folder", "Folder name unavailable")
      } else {
        FolderItem(name, "Custom folder")
      }
  }

  return item
}

private fun localFolder(tree: Uri): FolderItem? {
  val path = tree.primaryStoragePath() ?: return null

  if (path == Environment.DIRECTORY_DOWNLOADS) {
    return downloads
  }

  if (path.isEmpty()) {
    return FolderItem("Internal storage", "Custom folder")
  }

  return FolderItem(path.substringAfterLast('/'), "Internal storage / " + path.replace("/", " / "))
}

@Composable
private fun FolderOption(item: FolderItem, checked: Boolean, onClick: () -> Unit) {
  DialogOption(
    label = item.title,
    active = checked,
    description = item.description,
    icon = item.icon,
    onClick = onClick,
  )
}
