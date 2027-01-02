package cc.snapcopy.app.ui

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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.nonInteractiveScrollbar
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import cc.snapcopy.app.GalleryState
import cc.snapcopy.app.R
import cc.snapcopy.app.SaveResult
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException

private val collapsedInset = HeaderButtonInset + HeaderButtonSize + 8.dp
private val collapsedPadding = 9.dp
private val tileInset = 8.dp
private val markerSize = 24.dp
private val burnButtonSize = markerSize + tileInset * 2

@Composable
private fun coverTitleStyle(collapse: Float) = LocalTextStyle.current.copy(
  fontSize = (28f - (9f * collapse)).sp,
  fontWeight = FontWeight.SemiBold,
  lineBreak = LineBreak.Heading,
)

@Composable
internal fun TransferGallery(
  state: GalleryState,
  counts: String,
  onToggle: (String) -> Unit,
  onFailure: (String) -> Unit,
  onRefresh: () -> Unit,
  scanBusy: Boolean,
  onBurn: (String?) -> Unit = {},
) {
  // Capture only the fields the grid uses so progress updates can skip its content.
  val files = remember(state.files, state.deleted) { state.displayedFiles() }
  val selected = state.selected
  val locked = state.locked
  val refreshing = state.refreshing
  val uploading = state.send != null
  val title = if (uploading) "Upload" else "Download"
  val endInset = if (state.secure) collapsedInset + HeaderButtonSize else collapsedInset
  val listRevision = state.listRevision
  val refreshState = rememberPullToRefreshState()
  val gridState = rememberLazyGridState()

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

    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val safeTop = safe.calculateTopPadding()
    val safeBottom = safe.calculateBottomPadding()

    val compact = safeTop + if (!uploading && !state.secure) {
      64.dp
    } else {
      // Allow the mode to wrap between Back and the actions on the right.
      val measurer = rememberTextMeasurer()
      val titleStyle = coverTitleStyle(1f)
      val direction = LocalLayoutDirection.current
      val sides = safe.calculateLeftPadding(direction) + safe.calculateRightPadding(direction)
      val bodyStyle = MaterialTheme.typography.bodyMedium
      with(density) {
        val space = (width - sides - collapsedInset - endInset).roundToPx()
        val bounds = Constraints(maxWidth = space.coerceAtLeast(1))
        val heading = measurer.measure(title, titleStyle, constraints = bounds)
        val summary = measurer.measure(counts, bodyStyle, maxLines = 1)
        (heading.size.height + summary.size.height).toDp() + collapsedPadding * 2
      }
    }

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
        title = title,
        counts = counts.takeIf { uploading || cover != null || state.burned.isNotEmpty() },
        endInset = endInset,
        collapseFraction = { collapse },
        onAspect = onAspect,
      )

      if (state.unconfirmed.isNotEmpty()) {
        Text(
          "${state.unconfirmed.size} saved. Transfer confirmation unavailable.",
          Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
        )
      }

      val scrollbar = gridState.scrollIndicatorState?.let { indicator ->
        Modifier.nonInteractiveScrollbar(
          state = indicator,
          orientation = Orientation.Vertical,
          thumbColor = MaterialTheme.colorScheme.primary,
          thickness = 3.dp,
          crossAxisTrackInset = 3.dp,
          mainAxisTrackInset = safeBottom + 4.dp,
        )
      } ?: Modifier

      LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        modifier = Modifier
          .fillMaxSize()
          .nestedScroll(scroll)
          .then(scrollbar)
          .testTag("gallery"),
        contentPadding = PaddingValues(bottom = safeBottom + 80.dp),
        horizontalArrangement = Arrangement.spacedBy(seam),
        verticalArrangement = Arrangement.spacedBy(seam),
      ) {
        if (tiles.isEmpty()) {
          item(key = 0, contentType = "empty", span = { GridItemSpan(maxLineSpan) }) {
            Text(
              if (uploading) {
                "Choose files to review them before uploading."
              } else if (state.burned.isNotEmpty()) {
                "No files left in this share. Your saved copies are still on this device."
              } else {
                "This transfer is empty. Its files may have expired or been removed."
              },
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
          key = { (file) -> file.key },
          contentType = { "file" },
          span = { (val span) -> GridItemSpan(span) },
        ) { (val file, val rowRatio) ->
          val height = (width / rowRatio).coerceIn(78.dp, maxOf(78.dp, width * 1.8f))

          FileTile(
            file,
            file.hasPreview(aspects),
            Modifier.height(height),
            file.key in selected,
            state.status(file.key),
            locked,
            onAspect,
            onToggle,
            onFailure,
            sharedPreview = if (file == cover) coverPreview else null,
            showBurnMarker = !uploading && file.burn && file.key !in state.deleted,
            onBurn = if (!scanBusy && state.canBurn(file.key)) onBurn else null,
          )
        }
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
          if (securePreview != null || file.thumbnailUrl?.startsWith("content:") == true) {
            memoryCachePolicy(CachePolicy.DISABLED)
          }
        }
        .memoryCacheKeyExtra("fileUuid", file.uuid)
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
  minOf(width * .75f, availableHeight * .35f).coerceAtLeast(minHeight)

@Composable
internal fun TransferCover(
  height: Dp,
  safeTop: Dp,
  modifier: Modifier = Modifier,
  file: TransferFile? = null,
  title: String? = null,
  counts: String? = null,
  endInset: Dp = collapsedInset,
  collapsedHeight: Dp = height,
  collapseFraction: () -> Float = { 0f },
  sharedPreview: State<ByteArray?>? = null,
  onAspect: (TransferFile, Float) -> Unit = { _, _ -> },
) {
  // Read scroll state here so dragging the header doesn't recompose the grid.
  val collapse = collapseFraction()
  var captionHeight by remember { mutableIntStateOf(0) }
  Box(
    modifier
      .fillMaxWidth()
      .height(height - (height - collapsedHeight) * collapse)
      .background(Color(0xFF09090B)),
  ) {
    if (file != null) {
      // Dispose the old request when the cover changes or the session locks.
      key(file) {
        Preview(
          file,
          Modifier
            .fillMaxSize()
            .frostedCover { captionHeight }
            .testTag("cover-${file.key}"),
          onAspect,
          sharedPreview,
        )
      }
    } else {
      Image(
        painterResource(R.drawable.social_preview),
        contentDescription = if (title == null) "Snap Copy" else null,
        contentScale = ContentScale.Fit,
        modifier =
          Modifier
            .fillMaxSize()
            .padding(top = safeTop, bottom = if (title == null) 0.dp else 56.dp)
            .alpha(1f - collapse)
            .testTag("brand-cover"),
      )
    }

    val shade = remember(file == null) {
      Brush.verticalGradient(
        0f to Color.Black.copy(alpha = .2f),
        .52f to Color.Transparent,
        1f to if (file == null) Color.Black.copy(alpha = .90f) else Color.Transparent,
      )
    }
    Box(Modifier.fillMaxSize().background(shade))

    if (title != null) {
      Column(
        Modifier
          .align(Alignment.BottomCenter)
          .onSizeChanged { captionHeight = it.height }
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
          .padding(
            start = lerp(18.dp, collapsedInset, collapse),
            end = lerp(18.dp, endInset, collapse),
            bottom = lerp(14.dp, collapsedPadding, collapse),
          ),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
          title,
          Modifier.fillMaxWidth().semantics { heading() },
          color = Color.White,
          style = coverTitleStyle(collapse),
          textAlign = TextAlign.Center,
        )

        if (counts != null) {
          Text(
            counts,
            Modifier.fillMaxWidth(),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

private enum class FileStatus(val label: String, val color: Color) {

  Failed("Failed", AlertBadgeColor),
  Deleted("Deleted", AlertBadgeColor),
  Burned("Burned", AlertBadgeColor),
  Pending("Pending", BurnOrange),
  Burning("Burning", BurnOrange),
  Uploaded("Uploaded", SuccessBadgeColor),
  Saved("Saved", SuccessBadgeColor),
  Transferred("Transferred", SuccessBadgeColor),
}

private fun GalleryState.status(key: String): FileStatus? {
  if (key in deleted) return FileStatus.Deleted
  if (progress?.confirmingKey == key) {
    return if (progress.burning) FileStatus.Burning else FileStatus.Pending
  }
  if (key in unconfirmed || send?.changingBurn?.contains(key) == true) return FileStatus.Pending
  return when (results[key]) {
    SaveResult.Saved -> FileStatus.Saved
    SaveResult.Sent -> FileStatus.Uploaded
    SaveResult.Transferred -> FileStatus.Transferred
    SaveResult.Burned -> FileStatus.Burned
    is SaveResult.Failed -> FileStatus.Failed
    null -> null
  }
}

@Composable
private fun FileTile(
  file: TransferFile,
  hasPreview: Boolean,
  modifier: Modifier,
  selected: Boolean,
  status: FileStatus?,
  locked: Boolean,
  onAspect: (TransferFile, Float) -> Unit,
  onToggle: (String) -> Unit,
  onFailure: (String) -> Unit,
  sharedPreview: State<ByteArray?>?,
  showBurnMarker: Boolean,
  onBurn: ((String) -> Unit)?,
) {
  val key = file.key

  val action =
    when (status) {
      null ->
        Modifier.toggleable(value = selected, enabled = !locked, role = Role.Checkbox) {
          onToggle(key)
        }

      FileStatus.Failed ->
        Modifier.clickable(enabled = !locked, onClickLabel = "Show failure reason") {
          onFailure(key)
        }

      else -> Modifier
    }

  val description = status?.label ?: if (selected) "Selected" else "Not selected"
  val marked = showBurnMarker || (onBurn != null && file.burn)

  ControlBackdrop(
    modifier = modifier
      .fillMaxWidth()
      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
      .then(action)
      .semantics(mergeDescendants = true) {
        contentDescription = file.filename

        stateDescription = if (marked) "$description. Burn after saving" else description
      }
      .testTag("tile-$key"),
    background = {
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
    },
  ) {
    val burn = Modifier.align(Alignment.TopEnd).testTag("burn-$key")
    if (onBurn != null) {
      IconToggleButton(
        checked = file.burn,
        onCheckedChange = { onBurn(key) },
        modifier = burn.size(burnButtonSize),
      ) {
        BurnIcon(
          active = file.burn,
          description = "Burn after download ${file.filename}",
        )
      }
    } else if (marked) {
      // The tile already announces burn after saving to screen readers.
      BurnIcon(modifier = burn.padding(tileInset))
    }
    Marker(
      status,
      selected,
      Modifier.align(Alignment.TopStart)
        .padding(
          start = tileInset,
          top = tileInset,
          end = if (onBurn != null || marked) burnButtonSize else tileInset,
        )
        .testTag("marker-$key"),
    )
  }
}

@Composable
private fun StatusBadge(status: FileStatus, modifier: Modifier) {
  Text(
    status.label,
    modifier
      .background(BadgeBackground, CircleShape)
      .padding(horizontal = tileInset, vertical = 4.dp),
    color = status.color,
    style = MaterialTheme.typography.bodySmall,
    fontWeight = FontWeight.SemiBold,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
  )
}

@Composable
private fun BurnIcon(
  modifier: Modifier = Modifier,
  active: Boolean = true,
  description: String? = null,
) {
  Icon(
    painterResource(R.drawable.ic_burn),
    description,
    modifier
      .size(markerSize)
      .controlBlur()
      .background(ControlBackground, CircleShape)
      .padding(2.dp),
    tint = if (active) BurnOrange else Color.White,
  )
}

@Composable
private fun Marker(
  status: FileStatus?,
  selected: Boolean,
  modifier: Modifier,
) {
  if (status == null) {
    val decoration =
      if (selected) {
        Modifier.background(MaterialTheme.colorScheme.primary, CircleShape)
      } else {
        Modifier
          .controlBlur()
          .background(Color.Black.copy(alpha = .5f), CircleShape)
          .border(1.5.dp, Color.White, CircleShape)
      }

    Box(
      modifier
        .size(markerSize)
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
    StatusBadge(status, modifier)
  }
}
