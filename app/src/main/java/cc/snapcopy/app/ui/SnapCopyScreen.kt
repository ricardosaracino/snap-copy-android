package cc.snapcopy.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cc.snapcopy.app.BatchProgress
import cc.snapcopy.app.GalleryState
import cc.snapcopy.app.R
import cc.snapcopy.app.SaveResult
import kotlin.math.roundToInt

internal val Fuchsia = Color(0xFFE879F9)
internal val Charcoal = Color(0xFF18181B)
internal val Amber = Color(0xFFFBBF24)
internal val Muted = Color(0xFFCCCCD1)

@Composable
fun SnapCopyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Fuchsia,
            onPrimary = Color.Black,
            surface = Charcoal,
            onSurface = Color.White,
            background = Color.Black,
            onBackground = Color.White,
        ),
        content = content,
    )
}

@Composable
fun SnapCopyScreen(
    state: GalleryState,
    onBack: () -> Unit,
    onToggle: (String) -> Unit,
    onDownload: () -> Unit,
    onFolder: () -> Unit,
    onScan: () -> Unit,
    onCancel: () -> Unit,
    onRetryList: () -> Unit,
    onFailure: (String) -> Unit,
    scanBusy: Boolean = false,
    onDismissNotice: () -> Unit,
) {
    BackHandler(enabled = state.locked) {}
    val showGallery = (state.id != null) && !state.loading && (state.listError == null)
    val saved = remember(state.results) { state.results.values.count { it == SaveResult.Saved } }
    val failed = state.results.size - saved
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (showGallery) {
            key(state.id) {
                val counts = when {
                    state.files.isEmpty() -> "0 files"
                    state.results.isNotEmpty() -> saveSummary(saved, failed, state.ignoredCount)
                    else -> {
                        val noun = if (state.files.size == 1) "file" else "files"
                        "${state.files.size} $noun · ${state.selected.size} selected"
                    }
                }
                TransferGallery(
                    state.files, state.selected, state.results, state.locked, counts,
                    onBack, onToggle, onFailure,
                )
            }
        } else {
            Column(
                Modifier.align(Alignment.Center).safeDrawingPadding().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Snap Copy",
                    Modifier.semantics { heading() },
                    color = Color.White,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (state.loading) CircularProgressIndicator(Modifier.size(24.dp), color = Fuchsia)
                else {
                    Text(
                        state.listError ?: "Scan a Snap Copy QR code to open a transfer.",
                        color = Muted,
                        textAlign = TextAlign.Center,
                    )
                    if (state.listError != null) TextButton(onClick = onRetryList) { Text("Retry") }
                }
            }
        }
        Surface(
            modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            ).padding(end = 12.dp, bottom = 8.dp),
            color = Charcoal.copy(alpha = .94f), shape = CircleShape,
            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .14f)),
        ) {
            Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
                if (showGallery && state.files.isNotEmpty()) PillAction(
                    if (failed > 0) R.drawable.ic_retry else R.drawable.ic_download,
                    if (failed > 0) "Retry failed" else "Download",
                    !state.locked && !scanBusy && (failed > 0 || state.selected.isNotEmpty()),
                    onDownload,
                )
                PillAction(R.drawable.ic_folder, "Folder", !state.loading && !state.locked && !scanBusy, onFolder)
                PillAction(R.drawable.ic_qr_code, "Scan", !state.locked && !scanBusy, onScan)
            }
        }
        state.progress?.let { ProgressDialog(it, onCancel) }
        state.notice?.let {
            AlertDialog(
                onDismissRequest = onDismissNotice,
                title = { Text("Snap Copy") },
                text = { Text(it) },
                confirmButton = { TextButton(onClick = onDismissNotice) { Text("Close") } },
            )
        }
    }
}

@Composable
private fun PillAction(icon: Int, label: String, enabled: Boolean, action: () -> Unit) {
    TextButton(onClick = action, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp)) {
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
private fun ProgressDialog(progress: BatchProgress, cancel: () -> Unit) {
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        KeepDownloadScreenAwake()
        Surface(shape = RoundedCornerShape(18.dp), color = Charcoal) {
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 8.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text("Downloading files", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            saveSummary(progress.saved, progress.failed, progress.ignored),
                            modifier = Modifier.weight(1f),
                            color = Muted,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Normal,
                        )
                        progress.fraction?.let {
                            Text(
                                "${(it * 100).roundToInt()}%",
                                Modifier.padding(start = 6.dp),
                                color = Fuchsia,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    val bar = Modifier.fillMaxWidth().height(6.dp)
                    if (progress.fraction == null) LinearProgressIndicator(modifier = bar, color = Fuchsia)
                    else LinearProgressIndicator(
                        progress = { progress.fraction },
                        modifier = bar,
                        color = Fuchsia,
                        trackColor = Color.DarkGray,
                        gapSize = 0.dp,
                    ) {}
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Downloading keeps your phone awake while this app is open. The screen dims after 30 seconds of inactivity. Touch to brighten.",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                TextButton(onClick = cancel, enabled = !progress.cancelling, modifier = Modifier.align(Alignment.End)) {
                    Text(if (progress.cancelling) "Cancelling…" else "Cancel")
                }
            }
        }
    }
}
