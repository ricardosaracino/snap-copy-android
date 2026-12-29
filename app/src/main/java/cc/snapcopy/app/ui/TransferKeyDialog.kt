package cc.snapcopy.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndSelectAll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import cc.snapcopy.app.KeyPrompt
import cc.snapcopy.app.data.generatePassphrase
import cc.snapcopy.app.data.matchingTransferKeys
import cc.snapcopy.app.data.transferKeyLengthError
import cc.snapcopy.app.data.validTransferKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun TransferKeyDialog(
  prompt: KeyPrompt,
  onUnlock: (String) -> Unit,
  onCancel: () -> Unit,
  creating: Boolean = false,
) {
  // Deliberately exclude the typed key and visibility setting from saved instance state.
  val field = remember { TextFieldState() }
  val confirmation = remember { TextFieldState() }
  val focus = remember { FocusRequester() }
  var showKey by remember { mutableStateOf(false) }
  var showConfirmation by remember { mutableStateOf(false) }
  val matches = !creating || matchingTransferKeys(field.text, confirmation.text)
  val valid = matches && validTransferKey(field.text)
  val enabled = valid && !prompt.busy
  val error = when {
    !matches && confirmation.text.isNotEmpty() -> "The keys don’t match."
    creating && matches && field.text.isNotEmpty() && !valid -> transferKeyLengthError
    else -> prompt.error
  }

  fun submit() {
    if (enabled) {
      onUnlock(field.text.toString())
      field.clearText()
      confirmation.clearText()
      showKey = false
      showConfirmation = false
    }
  }

  val page = DialogPage(
    title = if (creating) "Secure Copy" else "Unlock files",
    action = when {
      !prompt.busy -> "Continue"
      creating -> "Preparing…"
      else -> "Unlocking…"
    },
    onAction = ::submit,
    onCancel = onCancel,
    enabled = enabled,
    properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
  ) {
    if (creating) {
      Text("Your key encrypts your files before upload. Your key stays on this device.")
      Text(
        "Both fields must match and contain at least 4 characters. " +
          "We recommend 16 or more characters for stronger protection.",
      )
      GeneratePassphrase(enabled = !prompt.busy) { phrase ->
        field.setTextAndSelectAll(phrase)
        confirmation.clearText()
        showKey = true
        showConfirmation = false
        focus.requestFocus()
      }
    } else {
      Text(
        "Enter the key used to encrypt these files to unlock them. " +
          "Your key stays on this device.",
      )
    }
    val fields = if (creating) listOf(field, confirmation) else listOf(field)
    fields.forEach { input ->
      val first = input === field
      val next = creating && first
      val visible = if (first) showKey else showConfirmation
      OutlinedSecureTextField(
        state = input,
        modifier = (if (first) Modifier.focusRequester(focus) else Modifier).fillMaxWidth(),
        enabled = !prompt.busy,
        label = { Text(if (first) "Key" else "Confirm key") },
        isError = error != null && (!first || matches),
        textObfuscationMode =
          if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(
          autoCorrectEnabled = false,
          keyboardType = KeyboardType.Password,
          imeAction = if (next) ImeAction.Next else ImeAction.Done,
        ),
        onKeyboardAction = { default -> if (next) default() else submit() },
        trailingIcon = {
          val action = if (visible) "Hide" else "Show"
          TextButton(
            onClick = {
              if (first) showKey = !visible else showConfirmation = !visible
            },
            enabled = !prompt.busy,
            modifier = Modifier.semantics {
              contentDescription = if (first) "$action key" else "$action confirmation"
            },
          ) {
            Text(action)
          }
        },
      )
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (prompt.busy) {
      DialogProgress()
    }
  }
  SnapCopyDialog(page)
}

@Composable
private fun GeneratePassphrase(enabled: Boolean, onGenerate: (String) -> Unit) {
  val assets = LocalContext.current.assets
  val words by produceState(emptyList<String>(), assets) {
    value = withContext(Dispatchers.IO) {
      assets.open("bip39_english.txt").bufferedReader().use { it.readLines() }
    }
  }
  Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
    TextButton(
      onClick = { onGenerate(generatePassphrase(words)) },
      enabled = enabled && words.isNotEmpty(),
    ) {
      Text("Generate passphrase")
    }
  }
}
