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

private const val phone = "spec:width=432dp,height=768dp,dpi=420"

private val deadline = LocalDate.now().atTime(16, 32, 51).atZone(ZoneId.systemDefault()).toInstant()

@Preview(name = "Review uploads", device = phone)
@Composable
private fun ReviewUploadsPreview() {
  PreviewScreen(photoTransfer().copy(send = SendState(deadline)))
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
  val transfer = photoTransfer()
  PreviewScreen(
    transfer.copy(
      selected = emptySet(),
      results = transfer.selected.associateWith { SaveResult.Saved },
    ),
  )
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
    photos[1],
    photos[2],
    TransferFile("photo-locations", "Photo locations.txt", 376, null),
    photos[0],
  ) + photos.drop(3)

  PreviewScreen(
    GalleryState(
      id = "preview",
      secure = true,
      files = files,
      selected = files.take(3).mapTo(mutableSetOf(), TransferFile::slug),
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
      .mapTo(mutableSetOf(), TransferFile::slug),
  )
}

@Composable
private fun samplePhotos(): List<TransferFile> {
  val context = LocalContext.current
  return remember(context) {
    fun photo(name: String, resource: Int) =
      TransferFile(
        slug = resource.toString(),
        filename = "$name.jpg",
        size = null,
        thumbnailUrl = "android.resource://${context.packageName}/$resource",
      )

    listOf(
      photo("okndmrcn", R.drawable.preview_okndmrcn),
      photo("rahimegul", R.drawable.preview_rahimegul),
      photo("Robert Hrovat", R.drawable.preview_robert_hrovat),
      photo("Fatma Kaya", R.drawable.preview_fatma_kaya),
      photo("Eitan Rudinsky", R.drawable.preview_eitan_rudinsky),
      photo("Aslak Sonderland", R.drawable.preview_aslak_sonderland),
    )
  }
}

@OptIn(ExperimentalCoilApi::class)
@Composable
private fun PreviewScreen(state: GalleryState, dialog: @Composable () -> Unit = {}) {
  val resources = LocalResources.current

  val imageHandler =
    remember(resources) {
      AsyncImagePreviewHandler { request ->
        val resource = request.data.toString().substringAfterLast('/').toInt()

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }

        BitmapFactory.decodeResource(resources, resource, options)

        val longestSide = maxOf(options.outWidth, options.outHeight)

        var sampleSize = 1

        while (longestSide / sampleSize > 1600) {
          sampleSize *= 2
        }

        options.inJustDecodeBounds = false
        options.inSampleSize = sampleSize

        BitmapFactory.decodeResource(resources, resource, options).asImage()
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
