package cc.snapcopy.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
                    onFolder = model::folder,
                    onCancel = model::cancel,
                    onRetryList = model::reload,
                    onFailure = model::showFailure,
                    onDismissNotice = model::dismissNotice,
                )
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
