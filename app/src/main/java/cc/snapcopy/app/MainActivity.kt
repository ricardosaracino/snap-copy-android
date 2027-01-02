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
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cc.snapcopy.app.data.AndroidStorage
import cc.snapcopy.app.data.CleanupAccess
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.SecureApi
import cc.snapcopy.app.data.StandardApi
import cc.snapcopy.app.data.TransferEvent
import cc.snapcopy.app.data.TransferEvents
import cc.snapcopy.app.data.TransferLink
import cc.snapcopy.app.data.downloadsPickerStart
import cc.snapcopy.app.data.isUploadPath
import cc.snapcopy.app.data.transferLink
import cc.snapcopy.app.data.uploadFile
import cc.snapcopy.app.ui.DeduplicateDialog
import cc.snapcopy.app.ui.GalleryDialog
import cc.snapcopy.app.ui.PrivacyDialog
import cc.snapcopy.app.ui.SaveLocationDialog
import cc.snapcopy.app.ui.SnapCopyScreen
import cc.snapcopy.app.ui.SnapCopyTheme
import cc.snapcopy.app.ui.ThemeDialog
import cc.snapcopy.app.ui.TransferKeyDialog
import cc.snapcopy.app.ui.clearGalleryOnOpen
import cc.snapcopy.app.ui.useSystemColors
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

  private var starts by mutableIntStateOf(0)

  private var openingChildActivity = false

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

      if (restored != null && !clearGalleryOnOpen) {
        model.open(TransferLink(restored, savedInstanceState.getBoolean("secureTransfer")))
      } else if (savedInstanceState == null) {
        handle(intent)
      }
    }

    observeGalleryEvents(model)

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
              val scanned = result.data?.getStringExtra(SCANNED_LINK)
              result.data?.removeExtra(SCANNED_LINK)
              transferLink(scanned)?.let(model::open)
            }
          }

        val needsKey = state.keyPrompt != null
        var dialog by rememberSaveable(state.id, state.secure, needsKey) {
          mutableStateOf<GalleryDialog?>(null)
        }

        val picker =
          rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
            model.folderPicked(uri?.toString())
          }

        val documents = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
          val resolver = applicationContext.contentResolver
          val sources = uris.associate { uri -> uri.toString() to { resolver.uploadFile(uri) } }
          model.sender.picked(sources)
        }

        val cleanupAccess = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
          val uri = if (result.resultCode == RESULT_OK) result.data?.data else null
          model.cleanupAccessReturned(uri?.toString())
        }

        LaunchedEffect(state.launchPicker) {
          if (state.launchPicker) {
            model.pickerLaunched()
            launchSystemActivity(model::pickerUnavailable) {
              picker.openChild((model.currentDestination as? Destination.Folder)?.uri?.toUri())
            }
          }
        }

        SnapCopyScreen(
          state = state,
          onBack = {
            if (state.send != null) {
              model.home()
            } else if (!model.state.value.locked) {
              finish()
            }
          },
          onToggle = model::toggle,
          onDownload = model::download,
          onOption = { option ->
            if (option == GalleryDialog.FOLDER && model.currentDestination == null) {
              model.folder()
            } else {
              dialog = option
            }
          },
          onDeduplicate = model::deduplicate,
          onChoose = {
            if (model.sender.startPicker()) {
              launchSystemActivity(model.sender::pickerUnavailable) {
                documents.openChild(arrayOf("*/*"))
              }
            }
          },
          onUpload = model.sender::upload,
          onBurn = model.sender::toggleBurn,
          onRelock = model::relock,
          onScan = {
            if (!scanOpen && !model.state.value.locked) {
              scanOpen = true
              camera.openChild(Intent(this, QrCameraActivity::class.java))
            }
          },
          scanBusy = scanOpen,
          onCancel = model::cancel,
          onRetryList = model::reload,
          onFailure = model::showFailure,
          onDismissNotice = model::dismissNotice,
        )

        state.keyPrompt?.takeUnless { state.locked }?.let { prompt ->
          // Discard even a partially entered key when the app is reopened.
          key(state.id, state.send?.creatingKey, starts) {
            TransferKeyDialog(
              prompt,
              onUnlock = model::unlock,
              onCancel = model::dismissKey,
              creating = state.send?.creatingKey == true,
            )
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

        if (!needsKey) {
          val dismiss = { dialog = null }
          when (dialog) {
            GalleryDialog.THEME -> ThemeDialog(
              systemColors = systemColors,
              onSelect = {
                useSystemColors = it
                systemColors = it
                dismiss()
              },
              onDismiss = dismiss,
            )

            GalleryDialog.FOLDER -> model.currentDestination?.let { current ->
              SaveLocationDialog(
                current = current,
                onDismiss = dismiss,
                onDownloads = model::useDownloads,
                onBrowse = model::folder,
              )
            }

            GalleryDialog.PRIVACY -> PrivacyDialog(
              clearGallery = clearGalleryOnOpen,
              onSelect = {
                clearGalleryOnOpen = it
                dismiss()
              },
              onDismiss = dismiss,
            )

            null -> Unit
          }
        }
      }
    }
  }

  private fun <I> ActivityResultLauncher<I>.openChild(input: I) {
    launch(input)
    openingChildActivity = true
  }

  private fun requestCleanupAccess(
    access: CleanupAccess,
    launcher: ActivityResultLauncher<Intent>,
  ) {
    launchSystemActivity(model::cleanupAccessUnavailable) {
      if (access == CleanupAccess.ALL_FILES && Build.VERSION.SDK_INT >= 30) {
        val action = Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION
        try {
          launcher.openChild(Intent(action, "package:$packageName".toUri()))
        } catch (_: ActivityNotFoundException) {
          // Some devices only expose the list of apps with special access.
          launcher.openChild(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
      } else {
        launcher.openChild(OpenDocumentTree().createIntent(this, downloadsPickerStart()))
      }
    }
  }

  override fun onStart() {
    model.onForeground(showSplash = starts > 0)
    starts++

    super.onStart()
  }

  override fun onResume() {
    super.onResume()
    openingChildActivity = false
  }

  override fun onStop() {
    // The scanner, folder picker and access settings are part of the current transfer.
    if (!isChangingConfigurations && !openingChildActivity) {
      model.onBackground(clearGallery = clearGalleryOnOpen)
    }
    super.onStop()
  }

  override fun onSaveInstanceState(outState: Bundle) {
    if (!clearGalleryOnOpen && model.state.value.send == null) {
      outState.putString("transferId", model.state.value.id)
      outState.putBoolean("secureTransfer", model.state.value.secure)
    }

    super.onSaveInstanceState(outState)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)

    setIntent(intent)

    handle(intent)
  }

  private fun handle(intent: Intent) {
    val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
    if (intent.action != Intent.ACTION_VIEW) return
    val link = transferLink(intent.dataString)
    val sending = intent.data?.path?.isUploadPath() == true
    if (sending) intent.data = null
    if (fromHistory && (sending || clearGalleryOnOpen)) return
    if (link != null) {
      model.open(link)
    } else if (sending) {
      model.incompleteLink()
    }
  }
}

internal fun LifecycleOwner.observeGalleryEvents(
  model: GalleryViewModel,
  watch: (String, Boolean) -> Flow<TransferEvent> = TransferEvents.shared::watch,
) {
  lifecycleScope.launch {
    repeatOnLifecycle(Lifecycle.State.STARTED) {
      launch { model.sender.observeReceipts() }
      model.observeTransfers(watch)
    }
  }
}

internal inline fun launchSystemActivity(onUnavailable: () -> Unit, launch: () -> Unit) {
  try {
    launch()
  } catch (_: ActivityNotFoundException) {
    onUnavailable()
  } catch (_: SecurityException) {
    onUnavailable()
  }
}
