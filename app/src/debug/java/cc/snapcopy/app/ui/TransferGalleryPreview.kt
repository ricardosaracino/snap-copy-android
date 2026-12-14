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
    val files = remember(context) {
        fun photo(name: String, resource: Int) = TransferFile(
            encFilename = resource.toString(),
            filename = "$name.jpg",
            size = null,
            thumbnailUrl = "android.resource://${context.packageName}/$resource",
        )
        listOf(
            photo("Cathedral facade", R.drawable.preview_cathedral_facade),
            TransferFile("visit-notes", "Visit notes.txt", 248, null),
            photo("Cathedral interior", R.drawable.preview_cathedral_interior),
            TransferFile("photo-locations", "Photo locations.txt", 376, null),
            photo("Bronze relief", R.drawable.preview_cathedral_relief),
            photo("Cathedral rooftop", R.drawable.preview_cathedral_rooftop),
            photo("Stone statue", R.drawable.preview_cathedral_statue),
        )
    }
    val resources = LocalResources.current
    val imageHandler = remember(resources) {
        AsyncImagePreviewHandler { request ->
            val resource = request.data.toString().substringAfterLast('/').toInt()
            BitmapFactory.decodeResource(resources, resource).asImage()
        }
    }

    CompositionLocalProvider(LocalAsyncImagePreviewHandler provides imageHandler) {
        SnapCopyTheme {
            SnapCopyScreen(
                state = GalleryState(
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
