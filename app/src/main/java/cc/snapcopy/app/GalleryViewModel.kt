package cc.snapcopy.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.snapcopy.app.data.CleanupAccess
import cc.snapcopy.app.data.DeleteOrder
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.DuplicatePlan
import cc.snapcopy.app.data.FolderAccess
import cc.snapcopy.app.data.InvalidSecureData
import cc.snapcopy.app.data.InvalidTransferException
import cc.snapcopy.app.data.SecureTransfers
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferKeyMismatch
import cc.snapcopy.app.data.TransferLink
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.TransferUnavailable
import cc.snapcopy.app.data.Transfers
import cc.snapcopy.app.data.encodeTransferKey
import cc.snapcopy.app.data.isExpired
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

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

  data class Working(
    val deleting: Boolean,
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

  val hasFailures
    get() = results.values.any { it is SaveResult.Failed }

  // File keys are unique and a completed file is never selected.
  val ignoredCount
    get() = files.size - selected.size - results.size
}

class GalleryViewModel(
  private val standard: Transfers,
  private val folders: FolderAccess,
  private val secureFactory: (String) -> SecureTransfers,
  private val now: () -> Instant = Instant::now,
) : ViewModel() {

  private val mutable = MutableStateFlow(GalleryState())

  val state = mutable.asStateFlow()

  private var listing: TransferRequests? = null

  private var saving: TransferRequests? = null

  private var cleanupJob: Job? = null

  private var session: SecureTransfers? = null

  private var expiryJob: Job? = null

  private var deferredLink: TransferLink? = null

  private var refreshAfterUnlock = false

  private var pickerFiles: List<TransferFile> = emptyList()

  val currentDestination
    get() = folders.current

  private fun transfers(secure: Boolean): Transfers =
    if (secure) requireNotNull(session) else standard

  fun open(link: TransferLink) {

    val current = mutable.value
    val changed = (current.id != link.id) || (current.secure != link.secure)
    if (current.locked) {
      deferredLink = if (changed || (current.listError != null)) link else null
      return
    }

    if (!changed) {
      if (current.listError != null) {
        reload()
      }
      return
    }

    if (link.secure) {
      showKeyPrompt(link.id)
    } else {
      clearSession()
      load(link)
    }
  }

  private fun clearSession() {

    listing?.cancel()
    listing = null
    expiryJob?.cancel()
    expiryJob = null
    session?.close()
    session = null
  }

  fun dismissKey() {

    if (mutable.value.keyPrompt != null) {
      clearSession()
      mutable.value = GalleryState()
    }
  }

  fun relock() {

    val current = mutable.value
    if (!current.secure || current.locked) {
      return
    }
    showKeyPrompt(current.id ?: return)
  }

  private fun showKeyPrompt(id: String) {

    clearSession()
    mutable.value = GalleryState(id = id, secure = true, keyPrompt = KeyPrompt())
  }

  fun unlock(value: String) {

    val current = mutable.value
    val id = current.id ?: return
    if (current.keyPrompt?.busy != false) {
      return
    }

    val secret = encodeTransferKey(value)
    if (secret == null) {
      val message = "Use at least 4 characters and at most 1,024 UTF-8 bytes."
      mutable.value = current.copy(keyPrompt = KeyPrompt(error = message))
      return
    }

    val requests = TransferRequests()
    listing = requests
    mutable.value = current.copy(keyPrompt = KeyPrompt(busy = true))

    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      var attempt: SecureTransfers? = null
      try {
        attempt = secureFactory(id)
        attempt.unlock(secret, requests)
        if (listing === requests) {
          session = attempt
          load(TransferLink(id, secure = true))
          scheduleExpiry()
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (listing === requests) {
          val message = when (error) {
            is TransferUnavailable -> "This link has expired or is no longer available."
            is TransferKeyMismatch -> "Couldn’t unlock these files. Check the transfer key."
            is InvalidSecureData -> "Couldn’t verify this secure transfer."
            is IOException ->
              "Couldn’t load this transfer. Check your connection and try again."
            else -> "Secure downloads are unavailable on this device."
          }
          mutable.value = current.copy(keyPrompt = KeyPrompt(error = message))
        }
      } finally {
        secret.fill(0)
        if (session !== attempt) {
          attempt?.close()
        }
        if (listing === requests) {
          listing = null
        }
      }
    }
  }

  private fun scheduleExpiry() {

    val active = session ?: return
    expiryJob?.cancel()
    expiryJob = viewModelScope.launch {
      while (session === active && !mutable.value.locked) {
        val time = now()
        if (active.deadline <= time) {
          relock()
          return@launch
        }
        removeExpiredFiles(time)
        val first = mutable.value.files.asSequence().mapNotNull { it.expiresAt }.minOrNull()
        val next = minOf(active.deadline, first ?: active.deadline)
        delay(Duration.between(time, next).toMillis().coerceAtLeast(1L).milliseconds)
      }
    }
  }

  fun onForeground(showSplash: Boolean = true) {

    val current = mutable.value
    if (current.keyPrompt != null) {
      return
    }
    if (!current.locked && session?.deadline?.let { it <= now() } == true) {
      relock()
      return
    }

    if (current.locked) {
      removeExpiredFiles()
      refreshAfterUnlock = current.id != null
    } else if (current.listError == null) {
      reload()

      // Also cover a pull-to-refresh that was running when the app went into the background.
      if (showSplash && mutable.value.refreshing) {
        mutable.value = mutable.value.copy(loading = true)
      }
    }
  }

  fun reload() {

    val current = mutable.value

    val id = current.id ?: return

    if (current.locked || current.keyPrompt != null) {
      return
    }

    val keepGallery = current.listError == null

    if (keepGallery) {
      removeExpiredFiles()
    }

    if (listing == null) {
      load(TransferLink(id, current.secure), keepGallery = keepGallery)
    }
  }

  private fun List<TransferFile>.unexpired(time: Instant): List<TransferFile> =
    if (none { it.isExpired(time) }) this else filterNot { it.isExpired(time) }

  private fun removeExpiredFiles(time: Instant = now()) {

    val current = mutable.value
    val remaining = current.files.unexpired(time)
    if (remaining !== current.files) {
      mutable.update { it.withFiles(remaining) }
    }
  }

  private fun GalleryState.withFiles(updated: List<TransferFile>): GalleryState {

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

  private fun load(link: TransferLink, keepGallery: Boolean = false) {

    val api = transfers(link.secure)

    val requests = TransferRequests()

    listing = requests

    mutable.value =
      if (keepGallery) {
        mutable.value.copy(refreshing = true, refreshError = null)
      } else {
        GalleryState(id = link.id, secure = link.secure, loading = true)
      }

    viewModelScope.launch {

      try {

        val files = api.list(link.id, requests)

        if (listing === requests) {
          val time = now()
          val current = mutable.value

          mutable.value =
            current.withFiles(files.unexpired(time))
              .copy(loading = false, refreshing = false, listRevision = current.listRevision + 1)
          scheduleExpiry()
        }

      } catch (cancelled: CancellationException) {

        throw cancelled

      } catch (error: Exception) {

        if (listing === requests) {
          val reason =
            when (error) {
              is TransferUnavailable -> "This link has expired or is no longer available."
              is InvalidTransferException -> error.message
              is InvalidSecureData -> "Couldn’t verify this secure transfer."
              else -> "Couldn’t load this transfer. Check your connection and try again."
            }

          mutable.value =
            if (keepGallery) {
              removeExpiredFiles()
              mutable.value.copy(loading = false, refreshing = false, refreshError = reason)
            } else {
              mutable.value.copy(loading = false, listError = reason)
            }
        }

      } finally {

        if (listing === requests) {
          listing = null
        }
      }
    }
  }

  fun toggle(key: String) {

    val current = mutable.value

    if (
      current.locked ||
      (key in current.results) ||
      current.files.none { (slug) -> slug == key }
    ) {
      return
    }

    val selection =
      if (key in current.selected) {
        current.selected - key
      } else {
        current.selected + key
      }

    mutable.value = current.copy(selected = selection)
  }

  fun folder() {

    if (mutable.value.locked || mutable.value.loading) {
      return
    }

    mutable.update { it.copy(preparing = true, launchPicker = true, notice = null) }
  }

  fun useDownloads() {

    if (mutable.value.locked || mutable.value.loading) {
      return
    }

    prepareFolder {

      folders.rememberDownloads()

      finished()
    }
  }

  private fun prepareFolder(action: suspend () -> Unit) {

    mutable.update { it.copy(preparing = true, notice = null) }

    viewModelScope.launch {

      try {

        action()

      } catch (cancelled: CancellationException) {

        throw cancelled
      } catch (error: Exception) {

        finished(error.message ?: "Couldn’t use this folder.")
      }
    }
  }

  fun pickerUnavailable() {

    pickerFiles = emptyList()

    finished("Couldn’t open the system folder picker on this device.")
  }

  fun pickerLaunched() {

    mutable.update { it.copy(launchPicker = false) }
  }

  fun folderPicked(uri: String?) {

    // Android can deliver the picker result to a new process. Keep the choice even
    // when the pending batch is gone, without starting a download in the new process.
    val current = mutable.value

    if (current.progress != null || current.cleanup != null) {
      return
    }

    val targets = pickerFiles

    pickerFiles = emptyList()

    if (uri == null) {
      if (current.preparing) {
        finished()
      }

      return
    }

    prepareFolder {

      val destination = folders.remember(uri)

      if (targets.isEmpty()) {
        finished()
      } else {
        runBatch(targets, destination)
      }
    }
  }

  fun deduplicate() {

    val current = mutable.value

    if (current.locked || current.loading || current.refreshing) {
      return
    }

    val destination = folders.cleanupDestination
    if (destination == null) {
      finished("Tap Folder to choose a save location before checking for duplicates.")
      return
    }

    val access = folders.requiredCleanupAccess(destination)
    val next =
      if (access == null) Cleanup.Choose(destination) else Cleanup.Access(destination, access)
    mutable.update { it.copy(cleanup = next, notice = null) }
  }

  fun cleanupAccessReturned(uri: String?) {

    val request = mutable.value.cleanup as? Cleanup.Access ?: return
    // Settings doesn't return a grant result. Check Android's actual permission on return.
    mutable.update { it.copy(cleanup = null, preparing = true) }
    prepareFolder {
      if (request.required == CleanupAccess.FOLDER && uri != null) {
        folders.grantCleanupFolder(request.destination, uri)
      }
      val destination = folders.cleanupDestination
      if (
        folders.current != request.destination || destination == null ||
        folders.requiredCleanupAccess(destination) != null
      ) {
        finished("Folder access wasn’t granted. No files were checked.")
      } else {
        mutable.update { it.copy(preparing = false, cleanup = Cleanup.Choose(destination)) }
      }
    }
  }

  fun cleanupAccessUnavailable() {

    if (mutable.value.cleanup is Cleanup.Access) {
      finished("Couldn’t open Android’s access settings. No files were checked.")
    }
  }

  fun scanDuplicates(order: DeleteOrder) {

    val choice = mutable.value.cleanup as? Cleanup.Choose ?: return

    runCleanup(Cleanup.Working(deleting = false)) {

      val plan = folders.deduplicator.scan(choice.destination, order) { checked, total ->
        updateCleanup { it.copy(checked = checked, total = total) }
      }

      if (plan.count == 0) {
        showResult(Cleanup.Result("No duplicates found", 0, plan.skipped))
      } else {
        mutable.update { it.copy(cleanup = Cleanup.Review(plan)) }
      }
    }
  }

  fun deleteDuplicates() {

    val plan = (mutable.value.cleanup as? Cleanup.Review)?.plan ?: return

    if (folders.cleanupDestination != plan.destination) {
      finished("The save folder changed. Check for duplicates again.")
      return
    }

    runCleanup(Cleanup.Working(deleting = true, total = plan.count)) {

      val deleted = folders.deduplicator.delete(plan) { checked, removed ->
        updateCleanup { it.copy(checked = checked, deleted = removed) }
      }

      val skipped = plan.skipped + plan.count - deleted
      showResult(Cleanup.Result("Cleanup complete", deleted, skipped))
    }
  }

  // Keep deferred links and refreshes waiting until the user closes the result.
  private fun showResult(result: Cleanup.Result) {

    mutable.update { it.copy(cleanup = result) }
  }

  private fun runCleanup(initial: Cleanup.Working, action: suspend () -> Unit) {

    mutable.update { it.copy(cleanup = initial) }

    cleanupJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      try {
        action()
      } catch (cancelled: CancellationException) {
        if (initial.deleting) {
          showResult(Cleanup.Result("Cleanup cancelled", deletedSoFar()))
        } else {
          finished()
        }
        throw cancelled
      } catch (_: Exception) {
        val message = "Couldn’t check the save folder. Check folder access and try again."
        showResult(Cleanup.Result("Cleanup stopped", deletedSoFar(), detail = message))
      }
    }
  }

  private fun deletedSoFar(): Int = (mutable.value.cleanup as? Cleanup.Working)?.deleted ?: 0

  private fun updateCleanup(update: (Cleanup.Working) -> Cleanup.Working) {

    mutable.update { state ->
      val progress = state.cleanup as? Cleanup.Working ?: return@update state
      state.copy(cleanup = update(progress))
    }
  }

  fun cancelCleanup() {

    when (mutable.value.cleanup) {
      is Cleanup.Working -> {
        updateCleanup { it.copy(cancelling = true) }
        cleanupJob?.cancel()
      }

      is Cleanup.Access, is Cleanup.Choose, is Cleanup.Review, is Cleanup.Result -> finished()
      null -> Unit
    }
  }

  fun download(retryFailed: Boolean = mutable.value.hasFailures) {

    if (mutable.value.locked || mutable.value.refreshing) {
      return
    }

    removeExpiredFiles()

    val current = mutable.value

    if (current.id == null) {
      return
    }

    // Keep the action the user tapped even if the last failed file just expired.
    val targets =
      current.files.filter { (slug) ->

        if (retryFailed) {
          current.results[slug] is SaveResult.Failed
        } else {
          slug in current.selected
        }
      }

    if (targets.isEmpty()) {
      return
    }

    prepareFolder {

      val destination = folders.current

      if ((destination == null) || !folders.writable(destination)) {
        pickerFiles = targets
        mutable.update { it.copy(launchPicker = true) }
      } else {
        runBatch(targets, destination)
      }
    }
  }

  private fun GalleryState.isPending(file: TransferFile): Boolean =
    file.slug in selected || results[file.slug] is SaveResult.Failed

  private suspend fun runBatch(targets: List<TransferFile>, destination: Destination) {

    removeExpiredFiles()

    val current = mutable.value

    val files = targets.filter { current.isPending(it) }

    if (files.isEmpty()) {
      finished()
      return
    }

    val id = requireNotNull(current.id)
    val api = transfers(current.secure)

    val requests = TransferRequests()

    saving = requests

    val completed = mutableMapOf<String, SaveResult>()

    var total = files.sumOf { (val size) -> size?.toDouble() ?: 0.0 }

    var reliable = total > 0 && files.all { (val size) -> size != null }
    var priorBytes = 0.0
    var lastPercent = 0

    fun reportProgress(received: Long) {

      if (!reliable || total <= 0) {
        return
      }

      val fraction = ((priorBytes + received) / total).coerceIn(0.0, 1.0).toFloat()
      val percent = (fraction * 100).toInt()

      if (percent != lastPercent) {
        mutable.update { it.copy(progress = it.progress?.copy(fraction = fraction)) }
        lastPercent = percent
      }
    }

    // Keep existing failures until their replacements finish, including during a cancelled retry.
    mutable.update {

      it.copy(
        preparing = false,
        progress = BatchProgress(ignored = it.ignoredCount, fraction = if (reliable) 0f else null),
      )
    }

    try {

      for (file in files) {
        requests.checkActive()

        // A foreground refresh may have pruned this file while an earlier save was running.
        val pending = mutable.value.isPending(file)
        if (!pending || file.isExpired(now())) {
          if (pending) {
            removeExpiredFiles()
          }

          total -= file.size ?: 0L
          reportProgress(0L)
          continue
        }

        val result =
          try {

            api.save(id, file, destination, requests, ::reportProgress)
            priorBytes += file.size ?: 0L
            SaveResult.Saved

          } catch (error: CancellationException) {

            throw error
          } catch (error: Exception) {

            requests.checkActive()
            reliable = false
            SaveResult.Failed(error.message ?: "Couldn’t save this file.")
          }

        completed[file.slug] = result
        mutable.update {

          val progress = requireNotNull(it.progress)
          val updated = when (result) {
            SaveResult.Saved -> progress.copy(saved = progress.saved + 1)
            is SaveResult.Failed -> progress.copy(failed = progress.failed + 1, fraction = null)
          }
          it.copy(progress = updated)
        }
      }

    } catch (_: CancellationException) {
      // The writer has closed the active stream and removed its partial output.
    } finally {

      saving = null
      mutable.update {

        if (completed.isEmpty()) return@update it
        // Expiry removes a key from both selection and failures while a batch is running.
        val visible = completed.filterKeys { key -> key in it.selected || key in it.results }
        it.copy(
          results = it.results + visible,
          selected = it.selected - completed.keys,
        )
      }
      finished()
    }
  }

  fun cancel() {

    val requests = saving ?: return

    mutable.update { it.copy(progress = it.progress?.copy(cancelling = true)) }

    requests.cancel()
  }

  fun showFailure(key: String) {

    if (mutable.value.locked) {
      return
    }

    val reason = (mutable.value.results[key] as? SaveResult.Failed)?.reason ?: return

    mutable.update { it.copy(notice = reason) }
  }

  fun dismissNotice() {

    mutable.update { it.copy(notice = null) }
  }

  private fun finished(message: String? = null) {

    mutable.update {

      it.copy(
        preparing = false,
        launchPicker = false,
        progress = null,
        cleanup = null,
        notice = message,
      )
    }

    val next = deferredLink

    val shouldRefresh = refreshAfterUnlock

    deferredLink = null
    refreshAfterUnlock = false

    if (next != null) {
      open(next)
    } else {
      scheduleExpiry()
      if (shouldRefresh) {
        reload()
      }
    }
  }

  override fun onCleared() {

    clearSession()

    saving?.cancel()
  }
}
