package cc.snapcopy.app.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.tooling.preview.Preview
import cc.snapcopy.app.GalleryState
import cc.snapcopy.app.R
import cc.snapcopy.app.data.TransferFile
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler

@OptIn(ExperimentalCoilApi::class)
@Preview(name = "Transfer gallery", widthDp = 393, heightDp = 800)
@Composable
private fun TransferGalleryPreview() {

  val context = LocalContext.current

  val files =
    remember(context) {

      fun photo(name: String, resource: Int) =
        TransferFile(
          encFilename = resource.toString(),
          filename = "$name.jpg",
          size = null,
          thumbnailUrl = "android.resource://${context.packageName}/$resource",
        )

      listOf(
        photo("Robert Hrovat", R.drawable.preview_robert_hrovat),
        TransferFile("visit-notes", "Visit notes.txt", 248, null),
        photo("okndmrcn", R.drawable.preview_okndmrcn),
        TransferFile("photo-locations", "Photo locations.txt", 376, null),
        photo("Fatma Kaya", R.drawable.preview_fatma_kaya),
        photo("Eitan Rudinsky", R.drawable.preview_eitan_rudinsky),
        photo("rahimegul", R.drawable.preview_rahimegul),
        photo("Aslak Sonderland", R.drawable.preview_aslak_sonderland),
      )
    }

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
        state =
          GalleryState(
            id = "preview",
            files = files,
            selected = files.asSequence().take(3).map(TransferFile::encFilename).toSet(),
          ),
        onBack = {},
        onToggle = {},
        onDownload = {},
        onFolder = {},
        onScan = {},
        onCancel = {},
        onRetryList = {},
        onFailure = {},
      ) {}
    }
  }
}
