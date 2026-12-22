package cc.snapcopy.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import cc.snapcopy.app.KeyPrompt

@Composable
internal fun TransferKeyDialog(
  prompt: KeyPrompt,
  onUnlock: (String) -> Unit,
  onCancel: () -> Unit,
) {

  // Deliberately exclude the typed key and visibility setting from saved instance state.
  val field = remember { TextFieldState() }
  var visible by remember { mutableStateOf(false) }
  val enabled = field.text.isNotEmpty() && !prompt.busy

  fun submit() {

    if (enabled) {
      onUnlock(field.text.toString())
      field.clearText()
      visible = false
    }
  }

  AlertDialog(
    properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    onDismissRequest = onCancel,
    text = {
      Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          "Enter the key used to encrypt these files to unlock them. " +
            "Your key stays on this device.",
        )
        OutlinedSecureTextField(
          state = field,
          modifier = Modifier.fillMaxWidth(),
          enabled = !prompt.busy,
          label = { Text("Transfer key") },
          isError = prompt.error != null,
          textObfuscationMode =
            if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
          keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
          ),
          onKeyboardAction = { submit() },
          trailingIcon = {
            TextButton(onClick = { visible = !visible }, enabled = !prompt.busy) {
              Text(if (visible) "Hide" else "Show")
            }
          },
        )
        prompt.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (prompt.busy) {
          LinearProgressIndicator(Modifier.fillMaxWidth())
        }
      }
    },
    confirmButton = {
      TextButton(onClick = ::submit, enabled = enabled) {
        Text(if (prompt.busy) "Unlocking…" else "Continue")
      }
    },
    dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
  )
}
