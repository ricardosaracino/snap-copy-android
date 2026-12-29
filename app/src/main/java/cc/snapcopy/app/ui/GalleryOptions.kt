package cc.snapcopy.app.ui

import android.content.Context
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
import androidx.compose.ui.Modifier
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
internal fun GalleryOptions(
  enabled: Boolean,
  folderEnabled: Boolean,
  onSelect: (GalleryDialog) -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by remember(enabled) { mutableStateOf(false) }

  HeaderIconButton(
    icon = R.drawable.ic_more_vert,
    contentDescription = "Options",
    onClick = { expanded = true },
    modifier = modifier,
    enabled = enabled,
  ) {
    DropdownMenu(
      expanded = expanded,
      onDismissRequest = { expanded = false },
      modifier = Modifier.widthIn(min = 176.dp),
      offset = DpOffset(0.dp, -HeaderButtonSize),
      shape = MaterialTheme.shapes.extraLarge,
      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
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
  ) { choice, select ->
    DialogOption(
      label = "Clear gallery on opening",
      active = choice == true,
      description = "Start on the home screen when you return. Saved files stay on your device.",
      icon = R.drawable.ic_lock,
    ) { select(true) }
    DialogOption(
      label = "Resume last gallery",
      active = choice == false,
      description = "Return to your last transfer. Secure transfers still require a key.",
      icon = R.drawable.ic_retry,
    ) { select(false) }
  }
}
