package cc.snapcopy.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import cc.snapcopy.app.R

internal val HeaderButtonSize = 48.dp
internal val HeaderButtonInset = 12.dp

@Composable
internal fun BoxScope.HeaderBackButton(
  onClick: () -> Unit,
  enabled: Boolean = true,
  contentDescription: String = "Back",
) {

  HeaderIconButton(
    icon = R.drawable.ic_back,
    contentDescription = contentDescription,
    onClick = onClick,
    modifier = Modifier.align(Alignment.TopStart),
    enabled = enabled,
  )
}

@Composable
internal fun HeaderIconButton(
  @DrawableRes icon: Int,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  menu: @Composable () -> Unit = {},
) {

  Box(
    modifier
      .windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
      )
      .padding(start = HeaderButtonInset, top = 4.dp, end = HeaderButtonInset),
  ) {
    FloatingControlSurface(Modifier.size(HeaderButtonSize)) {
      IconButton(onClick = onClick, enabled = enabled) {
        Icon(painterResource(icon), contentDescription)
      }
    }
    menu()
  }
}
