package cc.snapcopy.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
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
  HeaderControls(Modifier.align(Alignment.TopStart)) {
    HeaderIconButton(R.drawable.ic_back, contentDescription, onClick, enabled)
  }
}

@Composable
internal fun HeaderControls(modifier: Modifier, content: @Composable () -> Unit) {
  FloatingControlSurface(
    modifier
      .windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
      )
      .padding(horizontal = HeaderButtonInset)
      .padding(top = 4.dp),
  ) {
    Row { content() }
  }
}

@Composable
internal fun HeaderIconButton(
  @DrawableRes icon: Int,
  contentDescription: String,
  onClick: () -> Unit,
  enabled: Boolean,
) {
  IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(HeaderButtonSize)) {
    Icon(painterResource(icon), contentDescription)
  }
}
