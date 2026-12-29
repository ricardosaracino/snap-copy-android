package cc.snapcopy.app.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.tooling.preview.Preview
import cc.snapcopy.app.Cleanup
import cc.snapcopy.app.GalleryState
import cc.snapcopy.app.KeyPrompt
import cc.snapcopy.app.R
import cc.snapcopy.app.SaveResult
import cc.snapcopy.app.SendState
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.TransferFile
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

// 1134 × 2016 px for the README and phone listing.
private const val phone = "spec:width=432dp,height=768dp,dpi=420"

private val deadline = LocalDate.now().atTime(16, 32, 51).atZone(ZoneId.systemDefault()).toInstant()

@Preview(name = "Review uploads", device = phone)
@Composable
private fun ReviewUploadsPreview() {
  PreviewScreen(uploadReview(secure = false))
}

@Preview(name = "Review secure uploads", device = phone)
@Composable
private fun ReviewSecureUploadsPreview() {
  PreviewScreen(uploadReview(secure = true))
}

@Preview(name = "Set transfer key", device = phone)
@Composable
private fun SetTransferKeyPreview() {
  PreviewScreen(
    GalleryState(
      id = "preview",
      secure = true,
      keyPrompt = KeyPrompt(),
      send = SendState(deadline, creatingKey = true),
    ),
  )
}

@Preview(name = "Home", device = phone)
@Composable
private fun HomePreview() {
  PreviewScreen(GalleryState())
}

@Preview(name = "Select files", device = phone)
@Composable
private fun SelectFilesPreview() {
  PreviewScreen(photoTransfer())
}

@Preview(name = "Download complete", device = phone)
@Composable
private fun DownloadCompletePreview() {
  PreviewScreen(downloadResult(failed = false))
}

@Preview(name = "Retry failed", device = phone)
@Composable
private fun RetryFailedPreview() {
  PreviewScreen(downloadResult(failed = true))
}

@Composable
private fun downloadResult(failed: Boolean): GalleryState {
  val transfer = photoTransfer()
  val results = transfer.selected.associateWith { key ->
    if (failed && key == transfer.files.first().key) {
      SaveResult.Failed("The file is unavailable.")
    } else {
      SaveResult.Saved
    }
  }
  return transfer.copy(selected = emptySet(), results = results)
}

@Preview(name = "Transfer key", device = phone)
@Composable
private fun TransferKeyPreview() {
  PreviewScreen(GalleryState(id = "preview", secure = true, keyPrompt = KeyPrompt()))
}

@Preview(name = "Transfer gallery", device = phone)
@Composable
private fun TransferGalleryPreview() {
  val photos = samplePhotos()
  val files = listOf(
    TransferFile("visit-notes", "Visit notes.txt", 248, null),
    photos[0],
    photos[1],
    TransferFile("photo-locations", "Photo locations.txt", 376, null),
    photos[2],
  ) + photos.drop(3)

  PreviewScreen(
    GalleryState(
      id = "preview",
      secure = true,
      files = files,
      selected = files.take(3).mapTo(mutableSetOf(), TransferFile::key),
    ),
  )
}

@Preview(name = "Deduplicate", device = phone)
@Composable
private fun DeduplicatePreview() {
  PreviewScreen(GalleryState(cleanup = Cleanup.Choose(Destination.Downloads)))
}

@Preview(name = "Theme", device = phone)
@Composable
private fun ThemePreview() {
  PreviewScreen(GalleryState()) {
    ThemeDialog(systemColors = false, onSelect = {}, onDismiss = {})
  }
}

@Preview(name = "Save location", device = phone)
@Composable
private fun SaveLocationPreview() {
  PreviewScreen(GalleryState()) {
    SaveLocationDialog(Destination.Downloads, onDismiss = {}, onDownloads = {}, onBrowse = {})
  }
}

@Preview(name = "Privacy", device = phone)
@Composable
private fun PrivacyPreview() {
  PreviewScreen(GalleryState()) {
    PrivacyDialog(clearGallery = true, onSelect = {}, onDismiss = {})
  }
}

@Composable
private fun photoTransfer(): GalleryState {
  val photos = samplePhotos()
  return GalleryState(
    id = "preview",
    files = photos,
    selected = photos.filterIndexed { index, _ -> index % 2 == 0 }
      .mapTo(mutableSetOf(), TransferFile::key),
  )
}

@Composable
private fun uploadReview(secure: Boolean): GalleryState {
  val photos = samplePhotos()
  val files = (if (secure) photos.reversed() else photos.drop(3) + photos.take(3)).map {
    it.copy(uuid = null, localKey = "upload-${it.key}")
  }
  return GalleryState(
    id = "preview",
    secure = secure,
    send = SendState(deadline),
    files = files,
    selected = files.take(4).mapTo(mutableSetOf(), TransferFile::key),
  )
}

@Composable
private fun samplePhotos(): List<TransferFile> {
  val context = LocalContext.current
  return remember(context) {
    fun photo(name: String, resource: Int) =
      TransferFile(
        uuid = resource.toString(),
        filename = "$name.jpg",
        size = null,
        thumbnailUrl = "android.resource://${context.packageName}/$resource",
      )

    listOf(
      photo("Waterfront", R.drawable.preview_rahimegul),
      photo("Hillside", R.drawable.preview_okndmrcn),
      photo("Mountain trail", R.drawable.preview_robert_hrovat),
      photo("Lake view", R.drawable.preview_eitan_rudinsky),
      photo("Harbour", R.drawable.preview_fatma_kaya),
      photo("Morning mist", R.drawable.preview_aslak_sonderland),
    )
  }
}

@OptIn(ExperimentalCoilApi::class)
@Composable
private fun PreviewScreen(state: GalleryState, dialog: @Composable () -> Unit = {}) {
  val resources = LocalResources.current

  val imageHandler =
    remember(resources) {
      // The cover and its tile share the same decoded sample.
      val images = ConcurrentHashMap<Int, coil3.Image>()
      AsyncImagePreviewHandler { request ->
        val resource = request.data.toString().substringAfterLast('/').toInt()

        images.computeIfAbsent(resource) {
          val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
          BitmapFactory.decodeResource(resources, resource, options)
          val longestSide = maxOf(options.outWidth, options.outHeight)
          var sample = 1
          while (longestSide / sample > 1600) sample *= 2

          options.inJustDecodeBounds = false
          options.inSampleSize = sample
          BitmapFactory.decodeResource(resources, resource, options).asImage()
        }
      }
    }

  CompositionLocalProvider(LocalAsyncImagePreviewHandler provides imageHandler) {
    SnapCopyTheme {
      SnapCopyScreen(
        state = state,
        onBack = {},
        onToggle = {},
        onDownload = {},
        onOption = {},
        onScan = {},
        onCancel = {},
        onRetryList = {},
        onFailure = {},
        onDismissNotice = {},
      )

      state.keyPrompt?.let {
        val creating = state.send?.creatingKey == true
        TransferKeyDialog(it, onUnlock = {}, onCancel = {}, creating = creating)
      }
      state.cleanup?.let {
        DeduplicateDialog(it, onScan = {}, onDelete = {}, onCancel = {}, onAccess = {})
      }
      dialog()
    }
  }
}
