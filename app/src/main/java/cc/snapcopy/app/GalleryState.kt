package cc.snapcopy.app

import cc.snapcopy.app.data.CleanupAccess
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.DuplicatePlan
import cc.snapcopy.app.data.TransferFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import java.time.Instant

sealed interface SaveResult {

  data object Saved : SaveResult

  data object Sent : SaveResult

  data class Failed(val reason: String) : SaveResult
}

data class BatchProgress(
  val saved: Int = 0,
  val failed: Int = 0,
  val ignored: Int = 0,
  val fraction: Float?,
  val cancelling: Boolean = false,
) {

  internal fun completed(result: SaveResult): BatchProgress = when (result) {
    SaveResult.Saved, SaveResult.Sent -> copy(saved = saved + 1)
    is SaveResult.Failed -> copy(failed = failed + 1, fraction = null)
  }
}

internal suspend fun MutableStateFlow<GalleryState>.startBatch(
  files: List<TransferFile>,
): BatchProgressTracker {
  val owner = currentCoroutineContext().job
  val tracker = BatchProgressTracker(files) { fraction ->
    update { state ->
      val progress = state.progress ?: return@update state
      if (!owner.isActive || progress.cancelling) return@update state
      state.copy(progress = progress.copy(fraction = fraction))
    }
  }

  update { it.copy(preparing = false, progress = tracker.start(it.ignoredCount)) }
  return tracker
}

/** Tracks byte counts for one sequential batch. Each file reports its own running total. */
internal class BatchProgressTracker(
  files: List<TransferFile>,
  private val report: (Float) -> Unit,
) {

  private var total = if (files.all { it.size != null }) {
    files.sumOf { requireNotNull(it.size).toDouble() }
  } else {
    0.0
  }
  private var completedBytes = 0.0
  private var lastPercent = 0

  fun start(ignored: Int) = BatchProgress(ignored = ignored, fraction = if (total > 0) 0f else null)

  fun progress(bytes: Long) {
    if (total <= 0) return

    val fraction = ((completedBytes + bytes) / total).coerceIn(0.0, 1.0).toFloat()
    val percent = (fraction * 100).toInt()
    if (percent > lastPercent) {
      lastPercent = percent
      report(fraction)
    }
  }

  fun skip(file: TransferFile) {
    total -= file.size ?: 0L
    progress(0)
  }

  fun complete(file: TransferFile, result: SaveResult) {
    // A failed file may have transferred only some of its bytes. Keep progress indeterminate.
    if (result is SaveResult.Failed) total = 0.0
    completedBytes += file.size ?: 0L
  }
}

sealed interface Cleanup {

  data class Access(val destination: Destination, val required: CleanupAccess) : Cleanup

  data class Choose(val destination: Destination) : Cleanup

  data class Review(val plan: DuplicatePlan) : Cleanup

  data class Result(
    val title: String,
    val deleted: Int,
    val skipped: Int = 0,
    val detail: String? = null,
  ) : Cleanup

  enum class Operation {

    CHECK_ACCESS,
    SCAN,
    DELETE,
  }

  data class Working(
    val operation: Operation,
    val checked: Int = 0,
    val total: Int = 0,
    val deleted: Int = 0,
    val cancelling: Boolean = false,
  ) : Cleanup
}

data class KeyPrompt(val busy: Boolean = false, val error: String? = null)

data class SendState(
  val deadline: Instant? = null,
  val picking: Boolean = false,
  val creatingKey: Boolean = false,
)

data class GalleryState(
  val id: String? = null,
  val secure: Boolean = false,
  val keyPrompt: KeyPrompt? = null,
  val loading: Boolean = false,
  val listError: String? = null,
  val files: List<TransferFile> = emptyList(),
  val selected: Set<String> = emptySet(),
  val results: Map<String, SaveResult> = emptyMap(),
  val preparing: Boolean = false,
  val clearAfterSave: Boolean = false,
  val launchPicker: Boolean = false,
  val progress: BatchProgress? = null,
  val cleanup: Cleanup? = null,
  val notice: String? = null,
  val refreshing: Boolean = false,
  val refreshError: String? = null,
  val listRevision: Int = 0,
  val send: SendState? = null,
) {

  val locked
    get() = preparing || (progress != null) || (cleanup != null) || send?.picking == true

  val galleryHidden
    get() = keyPrompt != null || clearAfterSave

  val hasFailures
    get() = results.values.any { it is SaveResult.Failed }

  // Sending allows adding new selections before retrying failed files.
  internal val retryFailed
    get() = (send == null || selected.isEmpty()) && hasFailures

  // File keys are unique and a completed file is never selected.
  val ignoredCount
    get() = files.size - selected.size - results.size

  internal fun batchTargets(retryFailed: Boolean): List<TransferFile> =
    files.filter { file ->
      if (retryFailed) results[file.key] is SaveResult.Failed else file.key in selected
    }

  internal fun isPending(file: TransferFile): Boolean =
    file.key in selected || results[file.key] is SaveResult.Failed

  internal fun withFiles(updated: List<TransferFile>): GalleryState {
    // A successful refresh still advances listRevision so failed previews can retry.
    if (files == updated) return this

    if (files.isEmpty()) {
      return copy(files = updated, selected = updated.mapTo(mutableSetOf(), TransferFile::key))
    }

    // A metadata-only refresh leaves both sets of file keys intact.
    if (files.size == updated.size && files.indices.all { files[it].key == updated[it].key }) {
      return copy(files = updated)
    }

    val previous = files.mapTo(mutableSetOf(), TransferFile::key)
    val selection = mutableSetOf<String>()
    val retained = mutableMapOf<String, SaveResult>()

    for (file in updated) {
      val key = file.key
      if (key !in previous || key in selected) {
        selection += key
      } else {
        results[key]?.let { retained[key] = it }
      }
    }

    return copy(files = updated, selected = selection, results = retained)
  }
}
