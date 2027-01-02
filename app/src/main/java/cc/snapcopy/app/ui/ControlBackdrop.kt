package cc.snapcopy.app.ui

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onLayoutRectChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt

private fun Density.backdropBlur(): BlurEffect {
  val radius = 20.dp.toPx()
  return BlurEffect(radius, radius, TileMode.Clamp)
}

// Follow the measured caption as the header collapses or the font scale changes.
internal fun Modifier.frostedCover(captionHeight: () -> Int): Modifier = drawWithCache {
  val caption = captionHeight()
  if (caption == 0) return@drawWithCache onDrawWithContent { drawContent() }

  val fade = caption * 2 / 3
  val band = IntSize(size.width.roundToInt(), minOf(size.height.roundToInt(), caption + fade))
  val top = size.height - band.height
  val end = band.height - caption.toFloat()
  fun fadeTo(color: Color) = Brush.verticalGradient(
    0f to Color.Transparent,
    1f to color,
    startY = end - fade,
    endY = end,
  )

  val tint = fadeTo(ControlBackground.copy(alpha = .65f))
  if (Build.VERSION.SDK_INT < 31) {
    return@drawWithCache onDrawWithContent {
      drawContent()
      translate(top = top) { drawRect(tint, size = band.toSize()) }
    }
  }

  val photo = obtainGraphicsLayer()
  val frost = obtainGraphicsLayer()
  frost.renderEffect = backdropBlur()
  // Keep the photo's colors visible through the neutral tint.
  frost.colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(2f) })
  val mask = fadeTo(Color.Black)
  onDrawWithContent {
    photo.record { this@onDrawWithContent.drawContent() }
    drawLayer(photo)
    frost.record(size = band) {
      translate(top = -top) { drawLayer(photo) }
      drawRect(mask, blendMode = BlendMode.DstIn)
    }
    translate(top = top) {
      drawLayer(frost)
      drawRect(tint, size = band.toSize())
    }
  }
}

private data class BlurArea(val bounds: IntRect, val shape: Shape)

private val LocalBlurAreas = staticCompositionLocalOf<MutableMap<Any, BlurArea>?> { null }

// Screen coordinates also work for the Options popup, which has its own window.
@Composable
internal fun Modifier.controlBlur(shape: Shape = CircleShape): Modifier {
  val areas = LocalBlurAreas.current ?: return this
  val key = remember { Any() }
  DisposableEffect(areas, key) { onDispose { areas.remove(key) } }
  return onLayoutRectChanged(debounceMillis = 0) {
    areas[key] = BlurArea(it.boundsInScreen, shape)
  }
}

@Composable
internal fun ControlBackdrop(
  modifier: Modifier,
  background: @Composable BoxScope.() -> Unit,
  controls: @Composable BoxScope.() -> Unit,
) {
  Box(modifier) {
    if (Build.VERSION.SDK_INT < 31) {
      background()
      controls()
      return@Box
    }

    val areas = remember { mutableStateMapOf<Any, BlurArea>() }
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    // Scrolling a whole tile leaves the location of its flame within the photo unchanged.
    val relative by remember {
      derivedStateOf(structuralEqualityPolicy()) {
        areas.values.map { it.copy(bounds = it.bounds.translate(-origin)) }
      }
    }
    Box(
      Modifier.matchParentSize()
        .onLayoutRectChanged(debounceMillis = 0) { origin = it.positionInScreen }
        .drawWithCache {
          val regions = relative.filterNot { it.bounds.isEmpty }
          if (regions.isEmpty()) return@drawWithCache onDrawWithContent { drawContent() }

          val source = obtainGraphicsLayer()
          val effect = backdropBlur()
          val patches = regions.map { (bounds, shape) ->
            val outline = shape.createOutline(bounds.size.toSize(), layoutDirection, this)
            val mask = Path().apply { addOutline(outline) }
            val patch = obtainGraphicsLayer()
            patch.renderEffect = effect
            Triple(bounds, mask, patch)
          }
          onDrawWithContent {
            // Record the gallery once. Each blur samples just the area under its control.
            source.record { this@onDrawWithContent.drawContent() }
            drawLayer(source)
            for ((bounds, mask, patch) in patches) {
              val x = bounds.left.toFloat()
              val y = bounds.top.toFloat()
              patch.record(size = bounds.size) { translate(-x, -y) { drawLayer(source) } }
              translate(x, y) { clipPath(mask) { drawLayer(patch) } }
            }
          }
        },
      content = background,
    )
    CompositionLocalProvider(LocalBlurAreas provides areas) { controls() }
  }
}
