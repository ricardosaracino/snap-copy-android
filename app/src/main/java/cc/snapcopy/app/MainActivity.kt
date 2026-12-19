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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cc.snapcopy.app.data.AndroidStorage
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.TransferApi
import cc.snapcopy.app.data.transferId
import cc.snapcopy.app.ui.SaveLocationDialog
import cc.snapcopy.app.ui.SnapCopyScreen
import cc.snapcopy.app.ui.SnapCopyTheme

class MainActivity : ComponentActivity() {

  private var starts by mutableIntStateOf(0)

  private val model by
  viewModels<GalleryViewModel> {

    viewModelFactory {

      initializer {

        val storage = AndroidStorage(applicationContext)

        GalleryViewModel(TransferApi(storage), storage)
      }
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {

    super.onCreate(savedInstanceState)

    // Keep Android from previewing the previous transfer before our first frame.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      setRecentsScreenshotEnabled(false)
    }

    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    )

    if (model.state.value.id == null) {
      val restored = savedInstanceState?.getString("transferId")

      if (restored != null) {
        model.open(restored)
      } else {
        handle(intent)
      }
    }

    setContent {

      SnapCopyTheme {

        // Read the current value immediately instead of replaying the pre-stop gallery.
        val state by key(starts) { model.state.collectAsStateWithLifecycle() }

        var scanOpen by rememberSaveable { mutableStateOf(false) }

        val camera =
          rememberLauncherForActivityResult(StartActivityForResult()) { result ->

            scanOpen = false

            if (result.resultCode == RESULT_OK) {
              result.data?.getStringExtra(SCANNED_TRANSFER_ID)?.let(model::open)
            }
          }

        var showFolders by rememberSaveable { mutableStateOf(false) }

        val picker =
          rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->

            model.folderPicked(uri?.toString())
          }

        LaunchedEffect(state.launchPicker) {

          if (state.launchPicker) {
            model.pickerLaunched()

            try {

              picker.launch((model.currentDestination as? Destination.Folder)?.uri?.toUri())

            } catch (_: ActivityNotFoundException) {

              model.pickerUnavailable()
            } catch (_: SecurityException) {

              model.pickerUnavailable()
            }
          }
        }

        SnapCopyScreen(
          state = state,
          onBack = {

            if (!model.state.value.locked) {
              finish()
            }
          },
          onToggle = model::toggle,
          onDownload = model::download,
          onFolder = {

            if (model.currentDestination == null) {
              model.folder()
            } else {
              showFolders = true
            }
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
          model.currentDestination?.let { current ->

            SaveLocationDialog(
              current = current,
              onDismiss = { showFolders = false },
              onDownloads = { model.useDownloads(atRoot = true) },
              onBrowse = model::folder,
            )
          }
        }
      }
    }
  }

  override fun onStart() {

    model.onForeground(showSplash = starts > 0)
    starts++

    super.onStart()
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

    if (intent.action == Intent.ACTION_VIEW) {
      transferId(intent.dataString)?.let(model::open)
    }
  }
}
