package cc.snapcopy.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

// A new page changes the contents and actions without replacing the dialog window.
internal class DialogPage(
  val title: String,
  val action: String,
  val onAction: () -> Unit,
  val onCancel: (() -> Unit)? = null,
  val enabled: Boolean = true,
  val properties: DialogProperties = DialogProperties(),
  val content: @Composable () -> Unit,
)

@Composable
internal fun SnapCopyDialog(page: DialogPage) = with(page) {
  AlertDialog(
    onDismissRequest = onCancel ?: onAction,
    properties = properties,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    title = {
      Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    },
    text = {
      key(title) {
        ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
          Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            content()
          }
        }
      }
    },
    dismissButton = onCancel?.let {
      { TextButton(onClick = it) { Text("Cancel") } }
    },
    confirmButton = {
      // A press that started on the previous page must never confirm a new action.
      key(title, action) {
        TextButton(onClick = onAction, enabled = enabled) { Text(action) }
      }
    },
  )
}

@Composable
internal fun <T : Any> ChoiceDialog(
  title: String,
  current: T,
  onContinue: (T) -> Unit,
  onCancel: () -> Unit,
  content: @Composable DialogChoices<T>.() -> Unit,
) {
  SnapCopyDialog(choicePage(title, current, onContinue, onCancel, content))
}

@Composable
internal fun <T : Any> choicePage(
  title: String,
  current: T? = null,
  onContinue: (T) -> Unit,
  onCancel: () -> Unit,
  content: @Composable DialogChoices<T>.() -> Unit,
): DialogPage {
  var choice by rememberSaveable(current) { mutableStateOf(current) }

  return DialogPage(
    title = title,
    action = "Continue",
    onAction = { choice?.let(onContinue) },
    onCancel = onCancel,
    enabled = choice != current,
  ) {
    DialogChoices(choice) { choice = it }.content()
  }
}

// The same value drives both the selected state and the pending choice.
internal class DialogChoices<T : Any>(val current: T?, val select: (T) -> Unit)

@Composable
internal fun <T : Any> DialogChoices<T>.DialogOption(
  value: T,
  label: String,
  description: String,
  @DrawableRes icon: Int,
) {
  val active = current == value
  val colors = MaterialTheme.colorScheme
  Surface(
    onClick = { select(value) },
    modifier = Modifier.fillMaxWidth().semantics {
      role = Role.Button
      selected = active
    },
    shape = MaterialTheme.shapes.medium,
    color = if (active) colors.primary.copy(alpha = .12f) else colors.surfaceContainerHighest,
    contentColor = colors.onSurface,
    border = if (active) BorderStroke(1.dp, colors.primary) else null,
  ) {
    Row(
      Modifier.heightIn(min = 48.dp).padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        painterResource(icon),
        contentDescription = null,
        tint = if (active) colors.primary else colors.onSurfaceVariant,
      )
      Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text(
          description,
          style = MaterialTheme.typography.bodySmall,
          color = colors.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
internal fun ProgressDialog(
  title: String,
  cancelling: Boolean,
  onCancel: () -> Unit,
  content: @Composable () -> Unit,
) {
  SnapCopyDialog(progressPage(title, cancelling, onCancel, content))
}

internal fun progressPage(
  title: String,
  cancelling: Boolean,
  onCancel: () -> Unit,
  content: @Composable () -> Unit,
): DialogPage =
  DialogPage(
    title = title,
    action = if (cancelling) "Cancelling…" else "Cancel",
    onAction = onCancel,
    enabled = !cancelling,
    properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    content = content,
  )

@Composable
internal fun DialogProgress(fraction: Float? = null) {
  val bar = Modifier.fillMaxWidth().height(6.dp)
  if (fraction == null) {
    LinearProgressIndicator(modifier = bar)
  } else {
    LinearProgressIndicator(progress = { fraction }, modifier = bar)
  }
}
