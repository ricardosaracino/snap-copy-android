package cc.snapcopy.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cc.snapcopy.app.data.AndroidStorage
import cc.snapcopy.app.data.TransferApi
import cc.snapcopy.app.data.transferId
import cc.snapcopy.app.ui.SnapCopyScreen
import cc.snapcopy.app.ui.SnapCopyTheme

class MainActivity : ComponentActivity() {
    private val model by viewModels<GalleryViewModel> {
        viewModelFactory {
            initializer {
                val storage = AndroidStorage(applicationContext)
                GalleryViewModel(TransferApi(storage), storage)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        if (model.state.value.id == null) {
            val restored = savedInstanceState?.getString("transferId")
            if (restored != null) model.open(restored) else handle(intent)
        }
        setContent {
            SnapCopyTheme {
                val state by model.state.collectAsStateWithLifecycle()
                var scanOpen by rememberSaveable { mutableStateOf(false) }
                val camera = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
                    scanOpen = false
                    if (result.resultCode == RESULT_OK) {
                        result.data?.getStringExtra(SCANNED_TRANSFER_ID)?.let(model::open)
                    }
                }
                var showFolders by rememberSaveable { mutableStateOf(false) }
                val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { uri -> model.folderPicked(uri?.toString()) }
                LaunchedEffect(state.launchPicker) {
                    if (state.launchPicker) {
                        model.pickerLaunched()
                        try {
                            picker.launch(model.currentTree?.toUri())
                        } catch (_: ActivityNotFoundException) {
                            model.pickerUnavailable()
                        } catch (_: SecurityException) {
                            model.pickerUnavailable()
                        }
                    }
                }
                SnapCopyScreen(
                    state = state,
                    onBack = { if (!model.state.value.locked) finish() },
                    onToggle = model::toggle,
                    onDownload = model::download,
                    onFolder = {
                        if (Build.VERSION.SDK_INT >= 29) showFolders = true else model.folder()
                    },
                    onScan = {
                        if (!scanOpen && !model.state.value.locked) {
                            scanOpen = true
                            camera.launch(Intent(this, QrCameraActivity::class.java))
                        }
                    },
                    scanBusy = scanOpen,
                    onCancel = model::cancel,
                    onRetryList = model::reload,
                    onFailure = model::showFailure,
                    onDismissNotice = model::dismissNotice,
                )
                if (showFolders) {
                    AlertDialog(
                        onDismissRequest = { showFolders = false },
                        title = { Text("Save location") },
                        text = {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                FolderOption(R.drawable.ic_folder, "Snap Copy", "Download / Snap Copy") {
                                    showFolders = false
                                    model.useDownloads(atRoot = false)
                                }
                                FolderOption(R.drawable.ic_download, "Downloads", "Internal storage / Download") {
                                    showFolders = false
                                    model.useDownloads(atRoot = true)
                                }
                                FolderOption(R.drawable.ic_folder, "Browse folders", "Choose another location") {
                                    showFolders = false
                                    model.folder()
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showFolders = false }) { Text("Cancel") }
                        },
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("transferId", model.state.value.id)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) transferId(intent.dataString)?.let(model::open)
    }
}

@Composable
private fun FolderOption(icon: Int, title: String, description: String, onClick: () -> Unit) {
    ListItem(
        supportingContent = { Text(description) },
        leadingContent = { Icon(painterResource(icon), contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    ) {
        Text(title)
    }
}
