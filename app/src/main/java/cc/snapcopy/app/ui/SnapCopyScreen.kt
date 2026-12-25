package cc.snapcopy.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cc.snapcopy.app.BatchProgress
import cc.snapcopy.app.GalleryState
import cc.snapcopy.app.R
import cc.snapcopy.app.SaveResult
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun SnapCopyScreen(
  state: GalleryState,
  onBack: () -> Unit,
  onToggle: (String) -> Unit,
  onDownload: (retryFailed: Boolean) -> Unit,
  onFolder: () -> Unit,
  onScan: () -> Unit,
  onCancel: () -> Unit,
  onRetryList: () -> Unit,
  onFailure: (String) -> Unit,
  scanBusy: Boolean = false,
  onDeduplicate: () -> Unit = {},
  onColors: () -> Unit = {},
  onRelock: () -> Unit = {},
  onDismissNotice: () -> Unit,
) {

  BackHandler(enabled = state.locked) {}

  val showGallery =
    state.id != null && state.keyPrompt == null && !state.loading && state.listError == null

  val saved = remember(state.results) { state.results.values.count { it == SaveResult.Saved } }

  val failed = state.results.size - saved

  val refreshMessages = remember(state.id, state.secure) { SnackbarHostState() }

  // Only pulls and explicit retries request a confirmation. Foreground reloads stay quiet.
  var requestedRevision by rememberSaveable(state.id, state.secure, state.keyPrompt != null) {
    mutableStateOf<Int?>(null)
  }

  val requestRefresh by rememberUpdatedState<() -> Unit> {
    if (!state.locked && !state.refreshing) {
      requestedRevision = state.listRevision + 1
      onRetryList()
    }
  }

  val confirmed = requestedRevision == state.listRevision
  val accessibility = LocalAccessibilityManager.current

  LaunchedEffect(confirmed, state.listRevision) {
    if (confirmed) {
      val timeout = accessibility?.calculateRecommendedTimeoutMillis(2_000L, containsText = true)
      delay((timeout ?: 2_000L).milliseconds)
      requestedRevision = null
    }
  }

  LaunchedEffect(state.refreshError, refreshMessages) {

    val message = state.refreshError ?: return@LaunchedEffect
    requestedRevision = null

    if (refreshMessages.showSnackbar(
        message,
        actionLabel = "Retry",
      ) == SnackbarResult.ActionPerformed
    ) {
      requestRefresh()
    }
  }

  Box(
    Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background),
  ) {

    // Restore the scroll position when the splash gives way to the same transfer.
    val galleryState = key(state.id, state.secure, state.keyPrompt != null) {
      rememberSaveableStateHolder()
    }

    if (showGallery) {
      galleryState.SaveableStateProvider("gallery") {

        val counts =
          if (state.results.isNotEmpty()) {
            saveSummary(saved, failed, state.ignoredCount)
          } else {
            val noun = if (state.files.size == 1) "file" else "files"
            "${state.files.size} $noun · ${state.selected.size} selected"
          }

        TransferGallery(
          state.files,
          state.selected,
          state.results,
          state.locked,
          counts,
          onBack,
          onToggle,
          onFailure,
          refreshing = state.refreshing,
          listRevision = state.listRevision,
          showRefreshConfirmation = confirmed && !state.refreshing && !state.locked,
          onRefresh = requestRefresh,
        )
      }
    } else {
      TransferStatus(loading = state.loading, error = state.listError, onRetry = onRetryList)
    }

    if (state.keyPrompt == null) {
      Surface(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End),
          )
          .padding(end = 12.dp, top = 4.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .94f),
        contentColor = MaterialTheme.colorScheme.primary,
        shape = CircleShape,
      ) {
        val enabled = !state.locked && !scanBusy
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onColors, enabled = enabled) {
            Icon(painterResource(R.drawable.ic_palette), contentDescription = "App colors")
          }
          if (state.secure) {
            TextButton(onClick = onRelock, enabled = enabled) { Text("Lock") }
          }
        }
      }
    }

    Surface(
      modifier =
        Modifier
          .align(Alignment.BottomEnd)
          .windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
          )
          .padding(end = 12.dp, bottom = 8.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .94f),
      shape = CircleShape,
    ) {

      Row(
        Modifier
          .horizontalScroll(rememberScrollState(), reverseScrolling = true)
          .padding(horizontal = 6.dp, vertical = 2.dp),
      ) {

        val available = !state.locked && !scanBusy
        if (showGallery && state.files.isNotEmpty()) {
          val retry = failed > 0
          PillAction(
            if (retry) R.drawable.ic_retry else R.drawable.ic_download,
            if (retry) "Retry failed" else "Download",
            available && !state.refreshing && (retry || state.selected.isNotEmpty()),
          ) { onDownload(retry) }
        }

        PillAction(
          R.drawable.ic_folder,
          "Folder",
          available && !state.loading,
          onFolder,
        )

        PillAction(
          R.drawable.ic_deduplicate,
          "Deduplicate",
          available && !state.loading && !state.refreshing,
          onDeduplicate,
        )

        PillAction(R.drawable.ic_qr_code, "Scan", available, onScan)
      }
    }

    SnackbarHost(
      hostState = refreshMessages,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .safeDrawingPadding()
        .padding(bottom = 68.dp),
    )

    state.progress?.let { DownloadProgress(it, onCancel) }

    state.notice?.let { message ->
      SnapCopyDialog("Snap Copy", "Close", onDismissNotice) { Text(message) }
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
private fun PillAction(icon: Int, label: String, enabled: Boolean, action: () -> Unit) {

  TextButton(
    onClick = action,
    enabled = enabled,
    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
  ) {

    Column(horizontalAlignment = Alignment.CenterHorizontally) {

      Icon(painterResource(icon), null, Modifier.size(23.dp))

      Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Normal)
    }
  }
}

internal fun saveSummary(saved: Int, failed: Int, ignored: Int): String {

  val noun = if (saved == 1) "file" else "files"

  return "$saved $noun saved · $failed failed · $ignored ignored"
}

@Composable
private fun DownloadProgress(progress: BatchProgress, cancel: () -> Unit) {

  ProgressDialog("Downloading files", progress.cancelling, cancel) {
    KeepDownloadScreenAwake()

    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        saveSummary(progress.saved, progress.failed, progress.ignored),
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
      "Downloading keeps your phone awake while this app is open. " +
        "The screen dims after 30 seconds of inactivity. Touch to brighten.",
    )
  }
}
