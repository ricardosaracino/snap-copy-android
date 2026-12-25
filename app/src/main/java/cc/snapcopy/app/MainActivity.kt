package cc.snapcopy.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cc.snapcopy.app.data.AndroidStorage
import cc.snapcopy.app.data.CleanupAccess
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.SecureApi
import cc.snapcopy.app.data.StandardApi
import cc.snapcopy.app.data.TransferLink
import cc.snapcopy.app.data.downloadsPickerStart
import cc.snapcopy.app.data.transferLink
import cc.snapcopy.app.ui.DeduplicateDialog
import cc.snapcopy.app.ui.SaveLocationDialog
import cc.snapcopy.app.ui.SnapCopyScreen
import cc.snapcopy.app.ui.SnapCopyTheme
import cc.snapcopy.app.ui.ThemeDialog
import cc.snapcopy.app.ui.TransferKeyDialog
import cc.snapcopy.app.ui.useSystemColors

class MainActivity : ComponentActivity() {

  private var starts by mutableIntStateOf(0)

  private val model by viewModels<GalleryViewModel> {

    viewModelFactory {

      initializer {

        val storage = AndroidStorage(applicationContext)

        GalleryViewModel(StandardApi(storage), storage, { id -> SecureApi(id, storage) })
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
        model.open(TransferLink(restored, savedInstanceState.getBoolean("secureTransfer")))
      } else if (savedInstanceState == null) {
        handle(intent)
      }
    }

    setContent {

      var systemColors by remember { mutableStateOf(useSystemColors) }

      SnapCopyTheme(systemColors) {

        // The status bar always sits on the dark cover, even with a light gallery.
        val lightBackground = MaterialTheme.colorScheme.background.luminance() > .5f
        LaunchedEffect(lightBackground) {
          WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightNavigationBars = lightBackground
        }

        // Read the current value immediately instead of replaying the pre-stop gallery.
        val state by key(starts) { model.state.collectAsStateWithLifecycle() }

        if (state.secure) {
          DisposableEffect(window) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
          }
        }

        var scanOpen by rememberSaveable { mutableStateOf(false) }

        val camera =
          rememberLauncherForActivityResult(StartActivityForResult()) { result ->

            scanOpen = false

            if (result.resultCode == RESULT_OK) {
              transferLink(result.data?.getStringExtra(SCANNED_LINK))?.let(model::open)
            }
          }

        var showColors by rememberSaveable(state.id, state.secure) { mutableStateOf(false) }
        var showFolders by rememberSaveable(state.id, state.secure) { mutableStateOf(false) }

        val picker =
          rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->

            model.folderPicked(uri?.toString())
          }

        val cleanupAccess = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
          val uri = if (result.resultCode == RESULT_OK) result.data?.data else null
          model.cleanupAccessReturned(uri?.toString())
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
          onDeduplicate = model::deduplicate,
          onColors = { showColors = true },
          onRelock = model::relock,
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

        state.keyPrompt?.let { prompt ->
          key(state.id) {
            TransferKeyDialog(prompt, onUnlock = model::unlock, onCancel = model::dismissKey)
          }
        }

        state.cleanup?.let { cleanup ->
          DeduplicateDialog(
            cleanup = cleanup,
            onScan = model::scanDuplicates,
            onDelete = model::deleteDuplicates,
            onCancel = model::cancelCleanup,
            onAccess = { requestCleanupAccess(it.required, cleanupAccess) },
          )
        }

        if (showColors && state.keyPrompt == null) {
          ThemeDialog(
            systemColors = systemColors,
            onSelect = {
              useSystemColors = it
              systemColors = it
              showColors = false
            },
            onDismiss = { showColors = false },
          )
        }

        if (showFolders && (state.keyPrompt == null)) {
          model.currentDestination?.let { current ->

            SaveLocationDialog(
              current = current,
              onDismiss = { showFolders = false },
              onDownloads = model::useDownloads,
              onBrowse = model::folder,
            )
          }
        }
      }
    }
  }

  private fun requestCleanupAccess(
    access: CleanupAccess,
    launcher: ActivityResultLauncher<Intent>,
  ) {

    try {
      if (access == CleanupAccess.ALL_FILES && Build.VERSION.SDK_INT >= 30) {
        val action = Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION
        try {
          launcher.launch(Intent(action, "package:$packageName".toUri()))
        } catch (_: ActivityNotFoundException) {
          // Some devices only expose the list of apps with special access.
          launcher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
      } else {
        launcher.launch(OpenDocumentTree().createIntent(this, downloadsPickerStart()))
      }
    } catch (_: ActivityNotFoundException) {
      model.cleanupAccessUnavailable()
    } catch (_: SecurityException) {
      model.cleanupAccessUnavailable()
    }
  }

  override fun onStart() {

    model.onForeground(showSplash = starts > 0)
    starts++

    super.onStart()
  }

  override fun onSaveInstanceState(outState: Bundle) {

    outState.putString("transferId", model.state.value.id)
    outState.putBoolean("secureTransfer", model.state.value.secure)

    super.onSaveInstanceState(outState)
  }

  override fun onNewIntent(intent: Intent) {

    super.onNewIntent(intent)

    setIntent(intent)

    handle(intent)
  }

  private fun handle(intent: Intent) {

    if (intent.action == Intent.ACTION_VIEW) {
      transferLink(intent.dataString)?.let(model::open)
    }
  }
}
