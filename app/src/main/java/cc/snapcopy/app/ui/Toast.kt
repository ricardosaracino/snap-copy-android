package cc.snapcopy.app.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.text.buildSpannedString
import androidx.core.text.color

@Composable
internal fun rememberToast(): (String) -> Unit {

  val context = LocalContext.current.applicationContext
  val primary = MaterialTheme.colorScheme.primary.toArgb()

  return remember(context, primary) {
    { message: String -> showToast(context, message, primary) }
  }
}

internal fun showToast(context: Context, message: String, primary: Int) {

  // Android owns the toast window and may override text styling.
  val text = buildSpannedString { color(primary) { append(message) } }
  Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
}
