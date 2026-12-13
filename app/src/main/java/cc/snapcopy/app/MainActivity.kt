package cc.snapcopy.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
        handle(intent)
        setContent {
            SnapCopyTheme {
                val state by model.state.collectAsStateWithLifecycle()
                var showFolders by rememberSaveable { mutableStateOf(false) }
                val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { uri -> model.folderPicked(uri?.toString()) }
                LaunchedEffect(state.launchPicker) {
                    if (state.launchPicker) {
                        model.pickerLaunched()
                        picker.launch(model.currentTree?.toUri())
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
                            Column {
                                TextButton(onClick = {
                                    showFolders = false
                                    model.useDownloads(atRoot = true)
                                }) { Text("Internal storage / Download") }
                                TextButton(onClick = {
                                    showFolders = false
                                    model.useDownloads(atRoot = false)
                                }) { Text("Download / Snap Copy (default)") }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                showFolders = false
                                model.folder()
                            }) { Text("Browse folders") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showFolders = false }) { Text("Cancel") }
                        },
                    )
                }
            }
        }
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
