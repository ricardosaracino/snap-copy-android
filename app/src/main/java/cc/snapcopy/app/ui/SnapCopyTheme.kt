package cc.snapcopy.app.ui

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import cc.snapcopy.app.R

internal val Fuchsia = Color(0xFFED6AFF)

private val Charcoal = Color(0xFF18181B)

private fun openSans(weight: FontWeight) =
  Font(
    R.font.open_sans,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
  )

internal val OpenSans = FontFamily(
  openSans(FontWeight.Normal),
  openSans(FontWeight.Medium),
  openSans(FontWeight.SemiBold),
  openSans(FontWeight.Bold),
)

private val SnapCopyTypography = Typography(fontFamily = OpenSans)

private val SnapCopyColors = darkColorScheme(
  primary = Fuchsia,
  onPrimary = Color.Black,
  surface = Charcoal,
  surfaceContainerHigh = Charcoal,
  surfaceContainerHighest = Color.White.copy(alpha = .07f).compositeOver(Charcoal),
  onSurface = Color.White,
  onSurfaceVariant = Color(0xFFCCCCD1),
  background = Color.Black,
  onBackground = Color.White,
  tertiary = Color(0xFFFBBF24),
)

private val LightColors = lightColorScheme(
  primary = Fuchsia.copy(alpha = .6f).compositeOver(Color.Black),
  onPrimary = Color.White,
)

private val Context.appearance
  get() = getSharedPreferences("appearance", Context.MODE_PRIVATE)

internal var Context.useSystemColors: Boolean
  get() = appearance.getBoolean("systemColors", false)
  set(value) = appearance.edit { putBoolean("systemColors", value) }

@Composable
fun SnapCopyTheme(systemColors: Boolean = false, content: @Composable () -> Unit) {
  val dark = isSystemInDarkTheme()
  val colors = when {
    !systemColors -> SnapCopyColors
    Build.VERSION.SDK_INT >= 31 -> {
      val context = LocalContext.current
      if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    dark -> SnapCopyColors
    else -> LightColors
  }

  MaterialTheme(typography = SnapCopyTypography, colorScheme = colors, content = content)
}

@Composable
internal fun FloatingControlSurface(
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  Surface(
    modifier = modifier,
    shape = CircleShape,
    color = colors.surfaceContainerHigh.copy(alpha = .87f),
    contentColor = colors.primary,
    shadowElevation = 4.dp,
    content = content,
  )
}

@Composable
internal fun ThemeDialog(
  systemColors: Boolean,
  onSelect: (Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  ChoiceDialog(
    title = GalleryDialog.THEME.title,
    current = systemColors,
    onContinue = onSelect,
    onCancel = onDismiss,
  ) { choice, select ->
    DialogOption(
      label = "Snap Copy",
      active = choice == false,
      description = "Fuchsia on charcoal",
      icon = R.drawable.ic_palette,
    ) { select(false) }
    DialogOption(
      label = "System",
      active = choice == true,
      description = if (Build.VERSION.SDK_INT >= 31) {
        "Use your device’s colors and light or dark mode"
      } else {
        "Follow your device’s light or dark mode"
      },
      icon = R.drawable.ic_palette,
    ) { select(true) }
  }
}
