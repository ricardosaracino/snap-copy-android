package cc.snapcopy.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import cc.snapcopy.app.R

private val Context.privacy
  get() = getSharedPreferences("privacy", Context.MODE_PRIVATE)

internal var Context.clearGalleryOnOpen: Boolean
  get() = privacy.getBoolean("clearGallery", true)
  set(value) = privacy.edit { putBoolean("clearGallery", value) }

internal enum class GalleryDialog(val title: String) {

  THEME("Theme"),
  FOLDER("Save location"),
  PRIVACY("Privacy"),
}

@Composable
internal fun BoxScope.GalleryOptions(
  enabled: Boolean,
  folderEnabled: Boolean,
  onLock: (() -> Unit)?,
  onSelect: (GalleryDialog) -> Unit,
) {
  var expanded by remember(enabled) { mutableStateOf(false) }

  val header = Modifier.align(Alignment.TopEnd)
  val shape = MaterialTheme.shapes.extraLarge
  // The anchor stays composed after dismissal. Retire the menu's blur with the popup.
  val popup = Modifier.widthIn(min = 176.dp)
  HeaderControls(if (expanded) header.alpha(0f) else header) {
    if (onLock != null) HeaderIconButton(R.drawable.ic_lock, "Lock", onLock, enabled)
    Box {
      HeaderIconButton(
        icon = R.drawable.ic_more_vert,
        contentDescription = "Options",
        onClick = { expanded = true },
        enabled = enabled,
      )
      DropdownMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
        modifier = if (expanded) popup.controlBlur(shape) else popup,
        offset = DpOffset(0.dp, -HeaderButtonSize),
        shape = shape,
        containerColor = ControlBackground,
      ) {
        val padding = PaddingValues(horizontal = 20.dp)
        GalleryDialog.entries.forEach { dialog ->
          DropdownMenuItem(
            text = { Text(dialog.title) },
            onClick = {
              expanded = false
              onSelect(dialog)
            },
            enabled = dialog != GalleryDialog.FOLDER || folderEnabled,
            contentPadding = padding,
          )
        }
      }
    }
  }
}

@Composable
internal fun PrivacyDialog(
  clearGallery: Boolean,
  onSelect: (Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  ChoiceDialog(
    title = GalleryDialog.PRIVACY.title,
    current = clearGallery,
    onContinue = onSelect,
    onCancel = onDismiss,
  ) {
    DialogOption(
      value = true,
      label = "Clear gallery on opening",
      description = "Start on the home screen when you return. Saved files stay on your device.",
      icon = R.drawable.ic_lock,
    )
    DialogOption(
      value = false,
      label = "Resume last gallery",
      description = "Return to your last transfer. Secure transfers still require a key.",
      icon = R.drawable.ic_retry,
    )
  }
}
