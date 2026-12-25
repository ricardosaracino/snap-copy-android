package cc.snapcopy.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.snapcopy.app.R
import cc.snapcopy.app.SaveResult
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException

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
  refreshing: Boolean,
  listRevision: Int,
  showRefreshConfirmation: Boolean,
  onRefresh: () -> Unit,
) {

  val refreshState = rememberPullToRefreshState()

  val aspects = remember { mutableStateMapOf<TransferFile, Float>() }

  // Retry failures on a successful refresh, including when the file list is unchanged.
  val failed = remember(listRevision) { aspects.filterValues { it == 0f }.keys }
  LaunchedEffect(listRevision) { failed.forEach(aspects::remove) }

  // A secure file can expire between refreshes. Drop its preview callback with its aspect.
  LaunchedEffect(files) {
    if (aspects.isNotEmpty()) {
      aspects.keys.retainAll(files.toHashSet())
    }
  }

  val onAspect: (TransferFile, Float) -> Unit =
    remember(aspects) {

      { file, aspect ->

        // The cover and tile can be sampled at slightly different sizes.
        if (aspect == 0f || file !in aspects) {
          aspects[file] = aspect
        }
      }
    }

  BoxWithConstraints(
    Modifier
      .fillMaxSize()
      .pullToRefresh(
        isRefreshing = refreshing,
        state = refreshState,
        enabled = !locked,
        onRefresh = onRefresh,
      ),
  ) {

    val width = maxWidth

    val density = LocalDensity.current

    val safeTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()

    val safeBottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()

    val compact = safeTop + 64.dp

    val expanded = expandedCoverHeight(width, maxHeight, compact)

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
    val coverPreview = rememberSecurePreview(cover, onAspect)

    val seam = with(density) { 1.toDp() }

    // Let pullToRefresh handle downward header drags without expanding the cover or moving files.
    val headerScroll = rememberScrollableState { delta ->
      if (delta < 0f) scroll.consume(delta).y else 0f
    }

    Column(Modifier.fillMaxSize()) {

      TransferCover(
        height = expanded,
        collapsedHeight = compact,
        safeTop = safeTop,
        modifier = Modifier
          .testTag("gallery-header")
          .scrollable(
            state = headerScroll,
            orientation = Orientation.Vertical,
            enabled = !locked,
          ),
        file = cover,
        sharedPreview = coverPreview,
        counts = counts,
        locked = locked,
        collapseFraction = { collapse },
        onBack = onBack,
        onAspect = onAspect,
      )

      LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = Modifier
          .fillMaxSize()
          .nestedScroll(scroll)
          .testTag("gallery"),
        contentPadding = PaddingValues(bottom = safeBottom + 80.dp),
        horizontalArrangement = Arrangement.spacedBy(seam),
        verticalArrangement = Arrangement.spacedBy(seam),
      ) {

        if (tiles.isEmpty()) {
          item(key = 0, contentType = "empty", span = { GridItemSpan(maxLineSpan) }) {

            Text(
              "This transfer is empty. Its files may have expired or been removed.",
              Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp, vertical = 40.dp),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
          }
        }

        items(
          tiles,
          key = { (file) -> file.slug },
          contentType = { "file" },
          span = { (val span) -> GridItemSpan(span) },
        ) { (val file, val rowRatio) ->

          val height = (width / rowRatio).coerceIn(78.dp, maxOf(78.dp, width * 1.8f))

          FileTile(
            file,
            file.hasPreview(aspects),
            Modifier.height(height),
            file.slug in selected,
            results[file.slug],
            locked,
            onAspect,
            onToggle,
            onFailure,
            sharedPreview = if (file == cover) coverPreview else null,
          )
        }
      }
    }

    AnimatedVisibility(
      visible = showRefreshConfirmation,
      modifier = Modifier.align(Alignment.TopCenter),
      enter = fadeIn(),
      exit = fadeOut(),
    ) {
      // Keep the toast at the pull location even if the grid moves while the request runs.
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(expanded),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          "Files refreshed",
          modifier = Modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .background(
              MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .94f),
              CircleShape,
            )
            .padding(horizontal = 24.dp, vertical = 6.dp),
          color = MaterialTheme.colorScheme.onSurface,
          fontSize = 14.sp,
          fontWeight = FontWeight.Medium,
        )
      }
    }

    PullToRefreshDefaults.Indicator(
      state = refreshState,
      isRefreshing = refreshing,
      modifier = Modifier
        .align(Alignment.TopCenter)
        .padding(top = safeTop),
    )
  }
}

// The cover and its tile share one request. Other previews live only as long as their tile.
@Composable
private fun rememberSecurePreview(
  file: TransferFile?,
  onAspect: (TransferFile, Float) -> Unit,
): State<ByteArray?>? {

  val load = file?.securePreview ?: return null
  val requests = remember(file) { TransferRequests() }
  val bytes = remember(file) { mutableStateOf<ByteArray?>(null) }

  DisposableEffect(requests) {
    onDispose { requests.cancel() }
  }

  LaunchedEffect(requests) {
    try {
      bytes.value = load(requests)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      onAspect(file, 0f)
    }
  }
  return bytes
}

@Composable
private fun Preview(
  file: TransferFile,
  modifier: Modifier,
  onAspect: (TransferFile, Float) -> Unit,
  sharedPreview: State<ByteArray?>?,
) {

  val context = LocalContext.current
  val securePreview = sharedPreview ?: rememberSecurePreview(file, onAspect)
  val data: Any = if (securePreview == null) {
    file.thumbnailUrl ?: return
  } else {
    securePreview.value ?: return
  }

  val request =
    remember(file, context, data) {

      ImageRequest.Builder(context)
        .data(data)
        .apply {
          if (securePreview != null) {
            memoryCachePolicy(CachePolicy.DISABLED)
          }
        }
        .memoryCacheKeyExtra("size", file.size?.toString())
        .memoryCacheKeyExtra("expiresAt", file.expiresAt?.toString())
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
            onAspect(file, image.width.toFloat() / image.height)
          }
        }

        is AsyncImagePainter.State.Error -> onAspect(file, 0f)
        else -> Unit
      }
    },
  )
}

internal fun expandedCoverHeight(width: Dp, availableHeight: Dp, minHeight: Dp): Dp =
  minOf(width * .76f, availableHeight * .54f).coerceAtLeast(minHeight)

@Composable
internal fun TransferCover(
  height: Dp,
  safeTop: Dp,
  modifier: Modifier = Modifier,
  file: TransferFile? = null,
  counts: String? = null,
  locked: Boolean = false,
  collapsedHeight: Dp = height,
  collapseFraction: () -> Float = { 0f },
  sharedPreview: State<ByteArray?>? = null,
  onBack: (() -> Unit)? = null,
  onAspect: (TransferFile, Float) -> Unit = { _, _ -> },
) {

  // Read scroll state here so dragging the header doesn't recompose the grid.
  val collapse = collapseFraction()
  Box(
    modifier
      .fillMaxWidth()
      .height(height - (height - collapsedHeight) * collapse)
      .background(Color(0xFF09090B)),
  ) {

    if (file != null) {
      // A replacement can keep its slug and URL. Restart the preview for the new file.
      key(file) {

        Preview(
          file,
          Modifier
            .fillMaxSize()
            .testTag("cover-${file.slug}"),
          onAspect,
          sharedPreview,
        )
      }
    } else {
      Image(
        painterResource(R.drawable.social_preview),
        contentDescription = if (counts == null) "Snap Copy" else null,
        contentScale = ContentScale.Fit,
        modifier =
          Modifier
            .fillMaxSize()
            .padding(top = safeTop, bottom = if (counts == null) 0.dp else 56.dp)
            .alpha(1f - collapse)
            .testTag("brand-cover"),
      )
    }

    val shade = remember {
      Brush.verticalGradient(
        0f to Color.Black.copy(alpha = .2f),
        .52f to Color.Transparent,
        1f to Color.Black.copy(alpha = .90f),
      )
    }
    Box(Modifier.fillMaxSize().background(shade))

    if (onBack != null) {
      IconButton(
        onClick = onBack,
        enabled = !locked,
        modifier =
          Modifier
            .align(Alignment.TopStart)
            .windowInsetsPadding(
              WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start),
            )
            .padding(start = 6.dp, top = 2.dp),
      ) {

        Icon(painterResource(R.drawable.ic_back), "Back", tint = Color.White)
      }
    }

    if (counts != null) {
      Column(
        Modifier
          .align(Alignment.BottomStart)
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

        if (file != null) {
          Text(counts, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Normal)
        }
      }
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
  onAspect: (TransferFile, Float) -> Unit,
  onToggle: (String) -> Unit,
  onFailure: (String) -> Unit,
  sharedPreview: State<ByteArray?>?,
) {

  val key = file.slug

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

  val description = when (result) {
    SaveResult.Saved -> "Saved"
    is SaveResult.Failed -> "Failed"
    null -> if (selected) "Selected" else "Not selected"
  }

  Box(
    modifier
      .fillMaxWidth()
      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
      .then(action)
      .semantics(mergeDescendants = true) {

        contentDescription = file.filename

        stateDescription = description
      }
      .testTag("tile-$key"),
  ) {

    if (hasPreview) {
      key(file) {
        Preview(file, Modifier.fillMaxSize(), onAspect, sharedPreview)
      }
    } else {
      Icon(
        painterResource(R.drawable.ic_file),
        null,
        Modifier
          .align(Alignment.Center)
          .size(48.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    val shade = remember {
      Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .82f)))
    }
    Box(
      Modifier
        .fillMaxWidth()
        .height(46.dp)
        .align(Alignment.BottomCenter)
        .background(shade),
    )

    Text(
      file.filename,
      modifier =
        Modifier
          .align(Alignment.BottomStart)
          .padding(horizontal = 10.dp, vertical = 7.dp)
          .clearAndSetSemantics {},
      color = Color.White,
      fontSize = 12.sp,
      fontWeight = FontWeight.Normal,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    Marker(result, selected, description, Modifier.align(Alignment.TopEnd).padding(8.dp))
  }
}

@Composable
private fun Marker(
  result: SaveResult?,
  selected: Boolean,
  description: String,
  modifier: Modifier,
) {

  if (result == null) {
    val decoration =
      if (selected) {
        Modifier.background(MaterialTheme.colorScheme.primary, CircleShape)
      } else {
        Modifier
          .background(Color.Black.copy(alpha = .35f), CircleShape)
          .border(1.5.dp, Color.White, CircleShape)
      }

    Box(
      modifier
        .size(24.dp)
        .then(decoration),
      contentAlignment = Alignment.Center,
    ) {

      if (selected) {
        Icon(
          painterResource(R.drawable.ic_check),
          null,
          Modifier.size(16.dp),
          tint = MaterialTheme.colorScheme.onPrimary,
        )
      }
    }
  } else {
    val failed = result is SaveResult.Failed

    val colors = MaterialTheme.colorScheme
    val color = if (failed) colors.tertiary else colors.onSurface

    Row(
      modifier
        .clip(CircleShape)
        .background(colors.surfaceContainerHigh.copy(alpha = .90f))
        .border(1.dp, color.copy(alpha = .22f), CircleShape)
        .padding(horizontal = 8.dp, vertical = 3.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {

      Icon(
        painterResource(if (failed) R.drawable.ic_warning else R.drawable.ic_check),
        null,
        Modifier.size(15.dp),
        tint = color,
      )

      Text(description, color = color, fontSize = 12.sp)
    }
  }
}
