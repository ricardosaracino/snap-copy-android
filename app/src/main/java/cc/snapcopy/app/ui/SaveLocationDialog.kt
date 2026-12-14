package cc.snapcopy.app.ui

import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.core.net.toUri
import cc.snapcopy.app.R
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.folderDisplayName

private data class FolderItem(val title: String, val description: String, val icon: Int = R.drawable.ic_folder)

private val downloads = FolderItem("Downloads", "Internal storage / Download", R.drawable.ic_download)
private val snapCopy = FolderItem("Snap Copy", "Download / Snap Copy")
private val browse = FolderItem("Browse folders", "Choose another location")

@Composable
internal fun SaveLocationDialog(
    current: Destination,
    onDismiss: () -> Unit,
    onDownloads: () -> Unit,
    onBrowse: () -> Unit,
) {
    val active = when (current) {
        Destination.Downloads -> snapCopy
        Destination.DownloadRoot -> downloads
        is Destination.Folder -> customFolder(current)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save location") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FolderOption(active, checked = true, onClick = onDismiss)
                if (Build.VERSION.SDK_INT >= 29 && active != downloads) {
                    FolderOption(downloads) {
                        onDismiss()
                        onDownloads()
                    }
                }
                FolderOption(browse) {
                    onDismiss()
                    onBrowse()
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun customFolder(folder: Destination.Folder): FolderItem {
    val tree = remember(folder) { folder.uri.toUri() }
    val local = remember(tree) { localFolder(tree) }
    if (local != null) return local

    val resolver = LocalContext.current.contentResolver
    val item by produceState(FolderItem("Custom folder", "Loading folder name…"), tree) {
        val name = resolver.folderDisplayName(tree)
        value = if (name == null) FolderItem("Custom folder", "Folder name unavailable")
                else FolderItem(name, "Custom folder")
    }
    return item
}

private fun localFolder(tree: Uri): FolderItem? {
    // Other document providers can use opaque IDs. Ask them for a display name instead.
    if (tree.authority != "com.android.externalstorage.documents" || !DocumentsContract.isTreeUri(tree)) return null
    val id = DocumentsContract.getTreeDocumentId(tree)
    if (!id.startsWith("primary:")) return null
    val path = id.removePrefix("primary:").trimEnd('/')
    if (path == Environment.DIRECTORY_DOWNLOADS) return downloads
    if (path.isEmpty()) return FolderItem("Internal storage", "Custom folder")
    return FolderItem(path.substringAfterLast('/'), "Internal storage / " + path.replace("/", " / "))
}

@Composable
private fun FolderOption(item: FolderItem, checked: Boolean = false, onClick: () -> Unit) {
    ListItem(
        supportingContent = { Text(item.description) },
        leadingContent = { Icon(painterResource(item.icon), contentDescription = null) },
        trailingContent = {
            if (checked) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick)
            .semantics { if (checked) selected = true },
    ) {
        Text(item.title)
    }
}
