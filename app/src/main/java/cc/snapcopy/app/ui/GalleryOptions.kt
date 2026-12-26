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

internal var Context.clearGalleryOnOpen: Boolean
  get() = getSharedPreferences("privacy", Context.MODE_PRIVATE).getBoolean("clearGallery", true)
  set(value) = getSharedPreferences("privacy", Context.MODE_PRIVATE).edit {
    putBoolean("clearGallery", value)
  }

@Composable
internal fun GalleryOptions(
  enabled: Boolean,
  folderEnabled: Boolean,
  onTheme: () -> Unit,
  onFolder: () -> Unit,
  onPrivacy: () -> Unit,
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
      fun select(action: () -> Unit) {
        expanded = false
        action()
      }

      val padding = PaddingValues(horizontal = 20.dp)
      DropdownMenuItem(
        text = { Text("Theme") },
        onClick = { select(onTheme) },
        contentPadding = padding,
      )
      DropdownMenuItem(
        text = { Text("Save location") },
        onClick = { select(onFolder) },
        enabled = folderEnabled,
        contentPadding = padding,
      )
      DropdownMenuItem(
        text = { Text("Privacy") },
        onClick = { select(onPrivacy) },
        contentPadding = padding,
      )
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
    title = "Privacy",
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
