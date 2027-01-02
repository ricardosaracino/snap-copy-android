package cc.snapcopy.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cc.snapcopy.app.BatchProgress
import cc.snapcopy.app.GalleryState
import cc.snapcopy.app.R
import cc.snapcopy.app.SaveResult
import kotlin.math.roundToInt

@Composable
internal fun SnapCopyScreen(
  state: GalleryState,
  onBack: () -> Unit,
  onToggle: (String) -> Unit,
  onDownload: (retryFailed: Boolean) -> Unit,
  onOption: (GalleryDialog) -> Unit,
  onScan: () -> Unit,
  onCancel: () -> Unit,
  onRetryList: () -> Unit,
  onFailure: (String) -> Unit,
  scanBusy: Boolean = false,
  onDeduplicate: () -> Unit = {},
  onRelock: () -> Unit = {},
  onChoose: () -> Unit = {},
  onUpload: () -> Unit = {},
  onBurn: (String?) -> Unit = {},
  showToast: (String) -> Unit = rememberToast(),
  onDismissNotice: () -> Unit,
) {
  val send = state.send
  BackHandler(enabled = send != null, onBack = onBack)
  BackHandler(enabled = state.locked) {}

  val showGallery =
    state.id != null && !state.galleryHidden && !state.loading && state.listError == null
  val available = !state.locked && !scanBusy

  // Only pulls and explicit retries request a confirmation. Foreground reloads stay quiet.
  var requestedRevision by rememberSaveable(state.id, state.secure, state.galleryHidden) {
    mutableStateOf<Int?>(null)
  }

  val requestRefresh by rememberUpdatedState<() -> Unit> {
    if (!state.locked && !state.refreshing) {
      requestedRevision = state.listRevision + 1
      onRetryList()
    }
  }

  LaunchedEffect(state.id, state.refreshError, state.listRevision) {
    val error = state.refreshError
    if (error != null) {
      requestedRevision = null
      showToast(error)
    } else if (requestedRevision == state.listRevision) {
      requestedRevision = null
      showToast("Files refreshed")
    }
  }

  ControlBackdrop(
    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
    background = {
      // Restore the scroll position when the splash gives way to the same transfer.
      val galleryState = key(state.id, state.secure, state.galleryHidden) {
        rememberSaveableStateHolder()
      }

      if (showGallery) {
        galleryState.SaveableStateProvider("gallery") {
          val counts = remember(
            state.results, state.burned.size, state.files.size, state.selected.size, send != null,
          ) {
            state.gallerySummary()
          }

          TransferGallery(
            state = state,
            counts = counts,
            onToggle = onToggle,
            onFailure = onFailure,
            onRefresh = requestRefresh,
            scanBusy = scanBusy,
            onBurn = onBurn,
          )
        }
      } else {
        TransferStatus(loading = state.loading, error = state.listError, onRetry = onRetryList)
      }
    },
  ) {
    if (!state.galleryHidden) {
      if (showGallery || send != null) {
        HeaderBackButton(onClick = onBack, enabled = available)
      }
      GalleryOptions(
        enabled = available,
        folderEnabled = !state.loading,
        onLock = if (state.secure && (send == null || showGallery)) onRelock else null,
        onSelect = onOption,
      )
    }

    Column(
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .windowInsetsPadding(
          WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
        )
        .padding(bottom = 8.dp)
        .widthIn(max = 480.dp)
        .fillMaxWidth(.8f),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      if (showGallery && state.refreshError != null) {
        FloatingControlSurface {
          TextButton(onClick = requestRefresh, enabled = available && !state.refreshing) {
            Text("Retry")
          }
        }
      }

      val showTransfer = showGallery && state.files.isNotEmpty()
      val burn = if (showTransfer && available) state.burnAction() else null
      val actionCount = 2 + (if (burn != null) 1 else 0) + (if (showTransfer) 1 else 0)

      FloatingControlSurface(Modifier.testTag("gallery-actions")) {
        Row(
          modifier = Modifier
            .animateContentSize(alignment = Alignment.Center)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            // Keep the four-button spacing even when only Dedup and Scan are visible.
            .fillMaxWidth(actionCount / 4f),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (send != null) {
            PillAction(
              R.drawable.ic_folder,
              "Choose files",
              available && showGallery && !state.refreshing,
              action = onChoose,
            )
          } else {
            PillAction(
              R.drawable.ic_deduplicate,
              "Dedup",
              available && !state.loading && !state.refreshing,
              action = onDeduplicate,
            )
          }

          PillAction(R.drawable.ic_qr_code, "Scan", available, action = onScan)

          if (burn != null) {
            PillAction(R.drawable.ic_burn, "Burn", enabled = true, description = burn) {
              onBurn(null)
            }
          }

          if (showTransfer) {
            val retry = remember(state.results, state.selected.isEmpty(), send != null) {
              state.retryFailed
            }
            PillAction(
              when {
                retry -> R.drawable.ic_retry
                send != null -> R.drawable.ic_upload
                else -> R.drawable.ic_download
              },
              when {
                retry -> "Retry failed"
                send != null -> "Upload"
                else -> "Download"
              },
              available && !state.refreshing && send?.changingBurn.isNullOrEmpty() &&
                (retry || state.selected.isNotEmpty()),
            ) { if (send == null) onDownload(retry) else onUpload() }
          }
        }
      }
    }

    state.progress?.let { TransferProgress(it, send != null, onCancel) }

    state.notice?.let { message ->
      SnapCopyDialog(DialogPage("Snap Copy", "Close", onDismissNotice) { Text(message) })
    }
  }
}

@Composable
private fun TransferStatus(loading: Boolean, error: String?, onRetry: () -> Unit) {
  BoxWithConstraints(Modifier.fillMaxSize()) {
    val safeTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()

    val showScanInstruction = !loading && error == null

    val headerHeight = expandedCoverHeight(maxWidth, maxHeight, safeTop + 64.dp)

    Column(Modifier.fillMaxSize()) {
      TransferCover(height = headerHeight, safeTop = safeTop)

      Box(
        modifier =
          Modifier
            .weight(1f)
            .fillMaxWidth()
            .windowInsetsPadding(
              WindowInsets.safeDrawing.only(
                WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
              ),
            )
            .padding(start = 24.dp, end = 24.dp, bottom = 64.dp),
        contentAlignment = if (showScanInstruction) Alignment.TopCenter else Alignment.Center,
      ) {
        if (loading) {
          CircularProgressIndicator(Modifier.size(24.dp))
        } else {
          Column(
            modifier = Modifier
              .verticalScroll(rememberScrollState())
              .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              error ?: "Scan a Snap Copy QR code to open a transfer.",
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )

            if (error != null) {
              TextButton(onClick = onRetry) { Text("Retry") }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun RowScope.PillAction(
  icon: Int,
  label: String,
  enabled: Boolean,
  description: String? = null,
  action: () -> Unit,
) {
  TextButton(
    onClick = action,
    modifier = Modifier.weight(1f),
    enabled = enabled,
    contentPadding = PaddingValues(vertical = 3.dp),
  ) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      Icon(painterResource(icon), description, Modifier.size(23.dp))

      Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Normal,
        textAlign = TextAlign.Center,
      )
    }
  }
}

private fun GalleryState.burnAction(): String? {
  if (send?.deadline == null || refreshing || send.changingBurn.isNotEmpty()) return null
  var action: String? = null
  for (file in files) {
    if (!canBurn(file.key)) continue
    if (!file.burn) return "Burn all"
    action = "Turn off burn for all"
  }
  return action
}

internal fun fileCount(count: Int): String = if (count == 1) "1 file" else "$count files"

private fun GalleryState.gallerySummary(): String {
  if (results.isEmpty() && burned.isEmpty()) {
    return "${fileCount(files.size)} · ${selected.size} selected"
  }

  // A burned upload moves from results to burned when its tile disappears.
  var removed = burned.size
  var transferred = 0
  var failed = 0
  for (result in results.values) {
    when (result) {
      SaveResult.Burned -> removed++
      SaveResult.Transferred -> transferred++
      is SaveResult.Failed -> failed++
      SaveResult.Saved, SaveResult.Sent -> Unit
    }
  }
  val completed = results.size - failed + burned.size
  val action = if (send == null) "saved" else "sent"
  return buildList {
    if (completed > 0) add("$completed $action")
    if (send != null && transferred + removed > 0) add("${transferred + removed} transferred")
    if (removed > 0) add("$removed burned")
    if (failed > 0) add("$failed failed")
    if (ignoredCount > 0) add("$ignoredCount ignored")
  }.joinToString(" · ")
}

private fun saveSummary(saved: Int, failed: Int, ignored: Int, sending: Boolean): String {
  val action = if (sending) "sent" else "saved"
  return "${fileCount(saved)} $action · $failed failed · $ignored ignored"
}

@Composable
private fun TransferProgress(progress: BatchProgress, sending: Boolean, cancel: () -> Unit) {
  val action = if (sending) "Uploading" else "Downloading"
  ProgressDialog("$action files", progress.cancelling, cancel) {
    KeepDownloadScreenAwake()

    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        saveSummary(progress.saved, progress.failed, progress.ignored, sending),
        modifier = Modifier.weight(1f),
      )
      progress.fraction?.let {
        Text(
          "${(it * 100).roundToInt()}%",
          Modifier.padding(start = 6.dp),
          color = MaterialTheme.colorScheme.primary,
          style = MaterialTheme.typography.titleSmall,
        )
      }
    }
    DialogProgress(progress.fraction)
    if (progress.confirmingKey != null || progress.burned > 0) {
      Text(
        when {
          progress.burning -> "Burning… · ${progress.burned} burned"
          progress.confirmingKey != null -> "Confirming transfer…"
          else -> "${progress.burned} burned"
        },
      )
    }
    Text(
      "$action keeps your phone awake while this app is open. " +
        "The screen dims after 30 seconds of inactivity. Touch to brighten.",
    )
  }
}
