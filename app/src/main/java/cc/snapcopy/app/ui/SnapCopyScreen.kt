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
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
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

  Box(
    Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background),
  ) {
    // Restore the scroll position when the splash gives way to the same transfer.
    val galleryState = key(state.id, state.secure, state.galleryHidden) {
      rememberSaveableStateHolder()
    }

    if (showGallery) {
      galleryState.SaveableStateProvider("gallery") {
        val counts = remember(state.results, state.files.size, state.selected.size, send != null) {
          state.gallerySummary()
        }

        val upload = remember(send?.deadline, state.secure) {
          send?.deadline?.let {
            val time = DateTimeFormatter.ofPattern("h:mm:ss\u202Fa", Locale.US)
              .withZone(ZoneId.systemDefault()).format(it)
            UploadHeader(
              title = if (state.secure) "Send with Secure Copy" else "Send with Standard Copy",
              deadline = "You can add files until $time.",
            )
          }
        }

        TransferGallery(
          state = state,
          counts = counts,
          onToggle = onToggle,
          onFailure = onFailure,
          onRefresh = requestRefresh,
          upload = upload,
        )
      }
    } else {
      TransferStatus(loading = state.loading, error = state.listError, onRetry = onRetryList)
    }

    if (!state.galleryHidden) {
      if (showGallery || send != null) {
        HeaderBackButton(onClick = onBack, enabled = available)
      }
      GalleryOptions(
        enabled = available,
        folderEnabled = !state.loading,
        onSelect = onOption,
        modifier = Modifier.align(Alignment.TopEnd),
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

      val showLock = state.secure && !state.galleryHidden && (send == null || showGallery)
      val showTransfer = showGallery && state.files.isNotEmpty()
      val actionCount = 2 + (if (showLock) 1 else 0) + (if (showTransfer) 1 else 0)

      FloatingControlSurface(Modifier.testTag("gallery-actions")) {
        Row(
          modifier = Modifier
            .animateContentSize(alignment = Alignment.Center)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            // Keep the four-button spacing even when only Dedup and Scan are visible.
            .fillMaxWidth(actionCount / 4f),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (showLock) {
            PillAction(R.drawable.ic_lock, "Lock", available, onRelock)
          }

          if (send != null) {
            PillAction(
              R.drawable.ic_folder,
              "Choose files",
              available && showGallery && !state.refreshing,
              onChoose,
            )
          } else {
            PillAction(
              R.drawable.ic_deduplicate,
              "Dedup",
              available && !state.loading && !state.refreshing,
              onDeduplicate,
            )
          }

          PillAction(R.drawable.ic_qr_code, "Scan", available, onScan)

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
              available && !state.refreshing && (retry || state.selected.isNotEmpty()),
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

    val expandedHeight = expandedCoverHeight(maxWidth, maxHeight, safeTop + 64.dp)

    val headerHeight =
      if (showScanInstruction) {
        expandedHeight.coerceAtMost(maxHeight * .4f)
      } else {
        expandedHeight
      }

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
private fun RowScope.PillAction(icon: Int, label: String, enabled: Boolean, action: () -> Unit) {
  TextButton(
    onClick = action,
    modifier = Modifier.weight(1f),
    enabled = enabled,
    contentPadding = PaddingValues(vertical = 3.dp),
  ) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      Icon(painterResource(icon), null, Modifier.size(23.dp))

      Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Normal,
        textAlign = TextAlign.Center,
      )
    }
  }
}

internal fun fileCount(count: Int): String = if (count == 1) "1 file" else "$count files"

private fun GalleryState.gallerySummary(): String {
  if (results.isEmpty()) return "${fileCount(files.size)} · ${selected.size} selected"

  val failed = results.values.count { it is SaveResult.Failed }
  return saveSummary(results.size - failed, failed, ignoredCount, send != null)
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
    Text(
      "$action keeps your phone awake while this app is open. " +
        "The screen dims after 30 seconds of inactivity. Touch to brighten.",
    )
  }
}
