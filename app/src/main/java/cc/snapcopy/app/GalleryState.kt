package cc.snapcopy.app

import cc.snapcopy.app.data.CleanupAccess
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.DuplicatePlan
import cc.snapcopy.app.data.TransferFile

sealed interface SaveResult {

  data object Saved : SaveResult

  data class Failed(val reason: String) : SaveResult
}

data class BatchProgress(
  val saved: Int = 0,
  val failed: Int = 0,
  val ignored: Int = 0,
  val fraction: Float?,
  val cancelling: Boolean = false,
)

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
) {

  val locked
    get() = preparing || (progress != null) || (cleanup != null)

  val galleryHidden
    get() = keyPrompt != null || clearAfterSave

  val hasFailures
    get() = results.values.any { it is SaveResult.Failed }

  // File keys are unique and a completed file is never selected.
  val ignoredCount
    get() = files.size - selected.size - results.size

  internal fun downloadTargets(retryFailed: Boolean): List<TransferFile> =
    files.filter { (slug) ->
      if (retryFailed) results[slug] is SaveResult.Failed else slug in selected
    }

  internal fun isPending(file: TransferFile): Boolean =
    file.slug in selected || results[file.slug] is SaveResult.Failed

  internal fun withFiles(updated: List<TransferFile>): GalleryState {

    // A successful refresh still advances listRevision so failed previews can retry.
    if (files == updated) return this

    if (files.isEmpty()) {
      return copy(files = updated, selected = updated.mapTo(mutableSetOf(), TransferFile::slug))
    }

    val previous = files.associateBy(TransferFile::slug)
    val selection = mutableSetOf<String>()
    val retained = mutableMapOf<String, SaveResult>()

    for (file in updated) {
      val key = file.slug
      val old = previous[key]

      // Uploading a replacement reuses the slug and preview URL.
      val unchanged = old != null && old.size == file.size && old.expiresAt == file.expiresAt

      if (!unchanged || key in selected) {
        selection += key
      } else {
        results[key]?.let { retained[key] = it }
      }
    }

    return copy(files = updated, selected = selection, results = retained)
  }
}
