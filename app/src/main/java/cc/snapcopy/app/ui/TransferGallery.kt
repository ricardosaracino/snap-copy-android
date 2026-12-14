package cc.snapcopy.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.snapcopy.app.R
import cc.snapcopy.app.SaveResult
import cc.snapcopy.app.data.TransferFile
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest

@Composable
internal fun TransferGallery(
  files: List<TransferFile>,
  selected: Set<String>,
  results: Map<String, SaveResult>,
  locked: Boolean,
  counts: String,
  onBack: () -> Unit,
  onToggle: (String) -> Unit,
  onFailure: (String) -> Unit,
) {

  val aspects = remember { mutableStateMapOf<String, Float>() }

  val onAspect: (String, Float) -> Unit =
    remember(aspects) {

      { key, aspect ->

        // The cover and tile can be sampled at slightly different sizes.
        if (aspect == 0f || key !in aspects) {
          aspects[key] = aspect
        }
      }
    }

  BoxWithConstraints(Modifier.fillMaxSize()) {

    val width = maxWidth

    val density = LocalDensity.current

    val safeTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()

    val safeBottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()

    val compact = safeTop + 64.dp

    val expanded = minOf(width * .76f, maxHeight * .54f).coerceAtLeast(compact)

    val travel = with(density) { (expanded - compact).toPx() }

    var collapse by rememberSaveable { mutableFloatStateOf(0f) }

    val scroll =
      remember(travel) {

        object : NestedScrollConnection {

          fun consume(delta: Float): Offset {

            if (travel <= 0) {
              return Offset.Zero
            }

            val old = collapse

            collapse = (old - (delta / travel)).coerceIn(0f, 1f)

            return Offset(0f, (old - collapse) * travel)
          }

          override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (available.y < 0) {
              consume(available.y)
            } else {
              Offset.Zero
            }

          override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
          ): Offset =
            if (available.y > 0) {
              consume(available.y)
            } else {
              Offset.Zero
            }
        }
      }

    val columns = (width / 160.dp).toInt().coerceAtLeast(1)

    val tiles by remember(files, columns) { derivedStateOf { mosaic(files, aspects, columns) } }

    val cover by remember(files) { derivedStateOf { coverFile(files, aspects) } }

    val seam = with(density) { 1.toDp() }

    Column(Modifier.fillMaxSize().nestedScroll(scroll)) {

      Cover(
        cover,
        counts,
        locked,
        expanded - ((expanded - compact) * collapse),
        safeTop,
        collapse,
        onBack,
        onAspect,
      )

      LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = Modifier.fillMaxSize().testTag("gallery"),
        contentPadding = PaddingValues(bottom = safeBottom + 80.dp),
        horizontalArrangement = Arrangement.spacedBy(seam),
        verticalArrangement = Arrangement.spacedBy(seam),
      ) {

        if (tiles.isEmpty()) {
          item(span = { GridItemSpan(maxLineSpan) }) {

            Text(
              "This transfer is empty. Its files may have expired or been removed.",
              Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 40.dp),
              color = Muted,
              textAlign = TextAlign.Center,
            )
          }
        }

        items(
          tiles,
          key = { (file) -> file.encFilename },
          span = { (val span) -> GridItemSpan(span) },
        ) { (val file, val rowRatio) ->

          val height = (width / rowRatio).coerceIn(78.dp, maxOf(78.dp, width * 1.8f))

          FileTile(
            file,
            file.hasPreview(aspects),
            Modifier.height(height),
            file.encFilename in selected,
            results[file.encFilename],
            locked,
            onAspect,
            onToggle,
            onFailure,
          )
        }
      }
    }
  }
}

@Composable
private fun Preview(file: TransferFile, modifier: Modifier, onAspect: (String, Float) -> Unit) {

  val context = LocalContext.current

  val request =
    remember(file.thumbnailUrl, context) {

      ImageRequest.Builder(context)
        .data(file.thumbnailUrl)
        .diskCachePolicy(CachePolicy.DISABLED)
        .build()
    }

  AsyncImage(
    model = request,
    contentDescription = null,
    modifier = modifier,
    contentScale = ContentScale.Crop,
    onState = { state ->

      when (state) {
        is AsyncImagePainter.State.Success -> {
          val image = state.result.image

          if ((image.width > 0) && (image.height > 0)) {
            onAspect(file.encFilename, image.width.toFloat() / image.height)
          }
        }
        is AsyncImagePainter.State.Error -> onAspect(file.encFilename, 0f)
        else -> Unit
      }
    },
  )
}

@Composable
private fun Cover(
  file: TransferFile?,
  counts: String,
  locked: Boolean,
  height: Dp,
  safeTop: Dp,
  collapse: Float,
  onBack: () -> Unit,
  onAspect: (String, Float) -> Unit,
) {

  Box(Modifier.fillMaxWidth().height(height).background(Color(0xFF09090B))) {

    if (file != null) {
      key(file.encFilename) {

        Preview(file, Modifier.fillMaxSize().testTag("cover-${file.encFilename}"), onAspect)
      }
    } else {
      Image(
        painterResource(R.drawable.social_preview),
        null,
        contentScale = ContentScale.Fit,
        modifier =
          Modifier.fillMaxSize()
            .padding(top = safeTop, bottom = 56.dp)
            .alpha(1f - collapse)
            .testTag("brand-cover"),
      )
    }

    Box(
      Modifier.fillMaxSize()
        .background(
          Brush.verticalGradient(
            0f to Color.Black.copy(alpha = .2f),
            .52f to Color.Transparent,
            1f to Color.Black.copy(alpha = .90f),
          ),
        ),
    )

    IconButton(
      onClick = onBack,
      enabled = !locked,
      modifier =
        Modifier.align(Alignment.TopStart)
          .windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start),
          )
          .padding(start = 6.dp, top = 2.dp),
    ) {

      Icon(painterResource(R.drawable.ic_back), "Back", tint = Color.White)
    }

    Column(
      Modifier.align(Alignment.BottomStart)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        .padding(
          start = 18.dp + (42.dp * collapse),
          end = 12.dp,
          bottom = 14.dp - (5.dp * collapse),
        ),
    ) {

      Text(
        "Snap Copy",
        Modifier.semantics { heading() },
        color = Color.White,
        fontSize = (28f - (9f * collapse)).sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
      )

      Text(counts, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Normal)
    }
  }
}

@Composable
private fun FileTile(
  file: TransferFile,
  hasPreview: Boolean,
  modifier: Modifier,
  selected: Boolean,
  result: SaveResult?,
  locked: Boolean,
  onAspect: (String, Float) -> Unit,
  onToggle: (String) -> Unit,
  onFailure: (String) -> Unit,
) {

  val key = file.encFilename

  val action =
    when (result) {
      null ->
        Modifier.toggleable(value = selected, enabled = !locked, role = Role.Checkbox) {

          onToggle(key)
        }
      is SaveResult.Failed ->
        Modifier.clickable(enabled = !locked, onClickLabel = "Show failure reason") {

          onFailure(key)
        }
      SaveResult.Saved -> Modifier
    }

  val description =
    when (result) {
      SaveResult.Saved -> "Saved"
      is SaveResult.Failed -> "Failed"
      null ->
        if (selected) {
          "Selected"
        } else {
          "Not selected"
        }
    }

  Box(
    modifier
      .fillMaxWidth()
      .background(Charcoal)
      .then(action)
      .semantics(mergeDescendants = true) {

        contentDescription = file.filename

        stateDescription = description
      }
      .testTag("tile-$key"),
  ) {

    if (hasPreview) {
      Preview(file, Modifier.fillMaxSize(), onAspect)
    } else {
      Icon(
        painterResource(R.drawable.ic_file),
        null,
        Modifier.align(Alignment.Center).size(48.dp),
        tint = Muted,
      )
    }

    Box(
      Modifier.fillMaxWidth()
        .height(46.dp)
        .align(Alignment.BottomCenter)
        .background(
          Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .82f))),
        ),
    )

    Text(
      file.filename,
      modifier =
        Modifier.align(Alignment.BottomStart)
          .padding(horizontal = 10.dp, vertical = 7.dp)
          .clearAndSetSemantics {},
      color = Color.White,
      fontSize = 12.sp,
      fontWeight = FontWeight.Normal,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { Marker(result, selected) }
  }
}

@Composable
private fun Marker(result: SaveResult?, selected: Boolean) {

  if (result == null) {
    val decoration =
      if (selected) {
        Modifier.background(Fuchsia, CircleShape)
      } else {
        Modifier.background(Color.Black.copy(alpha = .35f), CircleShape)
          .border(1.5.dp, Color.White, CircleShape)
      }

    Box(Modifier.size(24.dp).then(decoration), contentAlignment = Alignment.Center) {

      if (selected) {
        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = Color.Black)
      }
    }
  } else {
    val failed = result is SaveResult.Failed

    val color =
      if (failed) {
        Amber
      } else {
        Color.White
      }

    Row(
      Modifier.clip(CircleShape)
        .background(Charcoal.copy(alpha = .90f))
        .border(1.dp, color.copy(alpha = .22f), CircleShape)
        .padding(horizontal = 8.dp, vertical = 3.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {

      Icon(
        painterResource(
          if (failed) {
            R.drawable.ic_warning
          } else {
            R.drawable.ic_check
          },
        ),
        null,
        Modifier.size(15.dp),
        tint = color,
      )

      Text(
        if (failed) {
          "Failed"
        } else {
          "Saved"
        },
        color = color,
        fontSize = 12.sp,
      )
    }
  }
}
