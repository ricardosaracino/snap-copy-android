package cc.snapcopy.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.snapcopy.app.data.CleanupAccess
import cc.snapcopy.app.data.DeleteOrder
import cc.snapcopy.app.data.DeliveryChanged
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.FolderAccess
import cc.snapcopy.app.data.InvalidSecureData
import cc.snapcopy.app.data.InvalidTransferException
import cc.snapcopy.app.data.ReverseApi
import cc.snapcopy.app.data.SaveOutcome
import cc.snapcopy.app.data.SecureTransfers
import cc.snapcopy.app.data.TransferEvent
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferKeyMismatch
import cc.snapcopy.app.data.TransferLink
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.TransferUnavailable
import cc.snapcopy.app.data.Transfers
import cc.snapcopy.app.data.encodeTransferKey
import cc.snapcopy.app.data.isExpired
import cc.snapcopy.app.data.transferKeyLengthError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

class GalleryViewModel(
  private val standard: Transfers,
  private val folders: FolderAccess,
  private val secureFactory: (String) -> SecureTransfers,
  private val now: () -> Instant = Instant::now,
) : ViewModel() {

  private val mutable = MutableStateFlow(GalleryState())

  val state = mutable.asStateFlow()

  internal val sender = Sender(viewModelScope, mutable, ReverseApi(), ::openDeferredLink)

  private var listing: TransferRequests? = null
  private var saving: TransferRequests? = null
  private var cleanupJob: Job? = null
  private var session: SecureTransfers? = null
  private var pendingRefresh: Load? = null
  private var expiryJob: Job? = null

  private var deferredLink: TransferLink? = null
  private var pickerFiles: List<TransferFile> = emptyList()

  val currentDestination
    get() = folders.current

  private fun transfers(secure: Boolean): Transfers =
    if (secure) requireNotNull(session) else standard

  fun home() {
    if (mutable.value.locked) return
    sender.close()
    clearSession()
    mutable.value = GalleryState()
  }

  fun incompleteLink() {
    if (!mutable.value.locked) {
      mutable.update { it.copy(notice = "Incomplete upload link. Scan the QR code again.") }
    }
  }

  private fun openDeferredLink() {
    val next = deferredLink ?: return
    deferredLink = null
    open(next)
  }

  fun open(link: TransferLink) {
    val current = mutable.value
    val changed = current.clearAfterSave || current.id != link.id ||
      current.secure != link.secure || !sender.matchesGrant(link)
    if (current.locked) {
      deferredLink = if (changed || current.listError != null) link else null
      return
    }

    if (!changed) {
      if (current.listError != null || current.send != null) {
        reload()
      }
      return
    }

    sender.close()
    if (link.secure && link.grant == null) {
      showKeyPrompt(link.id)
      return
    }

    clearSession()
    if (link.grant == null) load(link) else sender.open(link)
  }

  private fun clearSession() {
    pendingRefresh = null
    listing?.cancel()
    listing = null
    expiryJob?.cancel()
    expiryJob = null
    session?.close()
    session = null
  }

  fun dismissKey() {
    if (mutable.value.keyPrompt != null) home()
  }

  fun relock() {
    val current = mutable.value
    if (!current.secure || current.locked) {
      return
    }
    if (current.send != null) return sender.lock()
    showKeyPrompt(current.id ?: return)
  }

  private val GalleryState.liveTransfer: TransferLink?
    get() {
      if (id == null || galleryHidden || send != null || listRevision == 0) return null

      return TransferLink(id, secure)
    }

  @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
  internal suspend fun observeTransfers(watch: (String, Boolean) -> Flow<TransferEvent>) {
    try {
      state.map { it.liveTransfer }
        .distinctUntilChanged()
        .flatMapLatest { link ->
          if (link == null) emptyFlow()
          else watch(link.id, link.secure).debounce(200).map { link }
        }
        .buffer(0)
        .collect { link ->
          if (link == mutable.value.liveTransfer) refresh(Load.LIVE)
        }
    } finally {
      if (pendingRefresh == Load.LIVE) pendingRefresh = null
    }
  }

  fun onBackground(clearGallery: Boolean) {
    val current = mutable.value
    if (clearGallery) {
      deferredLink = null
      pendingRefresh = null
      sender.close()
      if (current.send != null) {
        mutable.value = GalleryState()
        return
      }
      if (current.progress != null || current.preparing) {
        // The batch still needs its targets and session. Hide them until it finishes.
        mutable.value = current.copy(clearAfterSave = true)
      } else {
        clearSession()
        mutable.value = GalleryState(cleanup = current.cleanup)
      }
      return
    }

    if (current.send != null) {
      if (current.secure && current.send.deadline != null) sender.lock()
      return
    }
    if (!current.secure) return
    val id = current.id ?: return

    if (current.progress != null || current.preparing) {
      // Hide the gallery immediately. A pending save still needs the session until finished().
      mutable.value = current.copy(keyPrompt = KeyPrompt())
    } else {
      // Local duplicate cleanup can continue without the transfer key.
      showKeyPrompt(id, current.cleanup)
    }
  }

  private fun showKeyPrompt(id: String, cleanup: Cleanup? = null) {
    clearSession()
    mutable.value = GalleryState(id = id, secure = true, keyPrompt = KeyPrompt(), cleanup = cleanup)
  }

  fun unlock(value: String) {
    val current = mutable.value
    val id = current.id ?: return
    if (current.locked || current.keyPrompt?.busy != false) {
      return
    }

    val secret = encodeTransferKey(value)
    if (secret == null) {
      mutable.value = current.copy(keyPrompt = KeyPrompt(error = transferKeyLengthError))
      return
    }

    mutable.value = current.copy(keyPrompt = KeyPrompt(busy = true))
    if (current.send != null) return sender.unlock(secret)

    val requests = TransferRequests()
    listing = requests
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
          val reason = error.transferError(unlocking = true)
          mutable.value = current.copy(keyPrompt = KeyPrompt(error = reason))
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

  private fun Exception.transferError(unlocking: Boolean = false): String = when (this) {
    is TransferUnavailable -> "This link has expired or is no longer available."
    is TransferKeyMismatch -> "Couldn’t unlock these files. Check the transfer key."
    is InvalidSecureData -> "Couldn’t verify this secure transfer."
    is InvalidTransferException -> requireNotNull(message)
    else -> if (unlocking && this !is IOException) {
      "Secure downloads are unavailable on this device."
    } else {
      "Couldn’t load this transfer. Check your connection and try again."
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
    if (current.send != null) {
      if (!current.loading && current.listError == null) sender.checkLink()
      return
    }
    if (current.galleryHidden) {
      return
    }
    if (!current.locked && session?.deadline?.let { it <= now() } == true) {
      relock()
      return
    }

    if (current.locked) {
      removeExpiredFiles()
      if (current.id != null) pendingRefresh = Load.REFRESH
    } else if (current.listError == null) {
      reload()

      // Also cover a pull-to-refresh that was running when the app went into the background.
      if (showSplash && mutable.value.refreshing) {
        mutable.value = mutable.value.copy(loading = true)
      }
    }
  }

  private enum class Load {

    INITIAL,
    REFRESH,
    LIVE,
  }

  fun reload() {
    val current = mutable.value
    if (current.send != null) return sender.checkLink()
    if (!current.locked) refresh(Load.REFRESH)
  }

  private fun refresh(kind: Load) {
    val current = mutable.value
    val id = current.id ?: return
    if (current.galleryHidden || current.send != null) return

    if (current.locked || (listing != null && kind == Load.LIVE)) {
      // A visible refresh takes precedence over any number of live invalidations.
      if (pendingRefresh != Load.REFRESH) pendingRefresh = kind
      return
    }

    removeExpiredFiles()
    if (listing == null) {
      val next = if (current.listError != null) Load.INITIAL else kind
      load(TransferLink(id, current.secure), next)
    } else if (!current.loading && !current.refreshing) {
      // A pull during a silent request can use its result and show normal refresh feedback.
      mutable.update { it.copy(refreshing = true, refreshError = null) }
    }
  }

  private fun drainRefresh() {
    val next = pendingRefresh ?: return
    if (listing != null || mutable.value.locked) return
    pendingRefresh = null
    refresh(next)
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

  private fun load(link: TransferLink, kind: Load = Load.INITIAL) {
    val api = transfers(link.secure)
    val requests = TransferRequests()
    listing = requests

    mutable.value = when (kind) {
      Load.INITIAL -> GalleryState(id = link.id, secure = link.secure, loading = true)
      Load.REFRESH -> mutable.value.copy(refreshing = true, refreshError = null)
      Load.LIVE -> mutable.value
    }

    viewModelScope.launch {
      try {
        val files = api.list(link.id, requests)

        if (listing === requests) {
          val time = now()
          val current = mutable.value

          val visible = files.unexpired(time).let { active ->
            if (current.burned.isEmpty()) active else active.filterNot { it.key in current.burned }
          }
          val next = current.withFiles(visible).copy(
            loading = false,
            refreshing = false,
            refreshError = null,
            listRevision = current.listRevision + 1,
          )
          mutable.publishSnapshot(viewModelScope, next, time, files)
          scheduleExpiry()
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        if (listing === requests) {
          val reason = error.transferError()
          if (error is TransferUnavailable) {
            // A missing transfer invalidates all targets, without proving individual burns.
            pendingRefresh = null
            mutable.update {
              it.withFiles(emptyList()).copy(
                loading = false,
                refreshing = false,
                listError = reason,
                refreshError = null,
                listRevision = 0,
                deleted = emptyMap(),
              )
            }
            return@launch
          }
          if (kind == Load.LIVE && !mutable.value.refreshing) return@launch

          mutable.value =
            if (kind != Load.INITIAL) {
              removeExpiredFiles()
              mutable.value.copy(loading = false, refreshing = false, refreshError = reason)
            } else {
              mutable.value.copy(loading = false, listError = reason)
            }
        }
      } finally {
        if (listing === requests) {
          listing = null
          drainRefresh()
        }
      }
    }
  }

  fun toggle(key: String) {
    val current = mutable.value

    if (current.locked || key in current.results || current.files.none { it.key == key }) return

    val selected = current.selected
    val selection = if (key in selected) selected - key else selected + key
    mutable.value = current.copy(selected = selection)
  }

  fun folder() {
    if (mutable.value.locked || mutable.value.loading) return
    mutable.update { it.copy(preparing = true, launchPicker = true, notice = null) }
  }

  fun useDownloads() {
    if (mutable.value.locked || mutable.value.loading) return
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
      finished("Choose Options → Save location before checking for duplicates.")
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
    runCleanup(Cleanup.Working(Cleanup.Operation.CHECK_ACCESS)) {
      if (request.required == CleanupAccess.FOLDER && uri != null) {
        folders.grantCleanupFolder(request.destination, uri)
      }
      val destination = folders.cleanupDestination
      if (
        folders.current != request.destination || destination == null ||
        folders.requiredCleanupAccess(destination) != null
      ) {
        cleanupStopped("Folder access wasn’t granted. No files were checked.")
      } else {
        mutable.update { it.copy(cleanup = Cleanup.Choose(destination)) }
      }
    }
  }

  fun cleanupAccessUnavailable() {
    if (mutable.value.cleanup is Cleanup.Access) {
      cleanupStopped("Couldn’t open Android’s access settings. No files were checked.")
    }
  }

  fun scanDuplicates(order: DeleteOrder) {
    val choice = mutable.value.cleanup as? Cleanup.Choose ?: return

    runCleanup(Cleanup.Working(Cleanup.Operation.SCAN)) {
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
      cleanupStopped("The save folder changed. Check for duplicates again.")
      return
    }

    runCleanup(Cleanup.Working(Cleanup.Operation.DELETE, total = plan.count)) {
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

  private fun cleanupStopped(message: String) {
    showResult(Cleanup.Result("Cleanup stopped", deletedSoFar(), detail = message))
  }

  private fun runCleanup(initial: Cleanup.Working, action: suspend () -> Unit) {
    mutable.update { it.copy(cleanup = initial) }

    cleanupJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      try {
        action()
      } catch (cancelled: CancellationException) {
        if (initial.operation == Cleanup.Operation.DELETE) {
          showResult(Cleanup.Result("Cleanup cancelled", deletedSoFar()))
        } else {
          finished()
        }
        throw cancelled
      } catch (error: Exception) {
        val message = when (initial.operation) {
          Cleanup.Operation.CHECK_ACCESS -> error.message ?: "Couldn’t use this folder."
          else -> "Couldn’t check the save folder. Check folder access and try again."
        }
        cleanupStopped(message)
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

  fun download(retryFailed: Boolean = mutable.value.retryFailed) {
    val state = mutable.value
    if (state.send != null || state.locked || state.refreshing || state.id == null) return

    removeExpiredFiles()

    // Keep the action the user tapped even if the last failed file just expired.
    val targets = mutable.value.batchTargets(retryFailed)
    if (targets.isEmpty()) return

    // An event refresh is deliberately silent. Freeze the reviewed targets for this batch.
    if (listing != null) {
      listing?.cancel()
      listing = null
      pendingRefresh = Load.REFRESH
    }

    prepareFolder {
      val destination = folders.current

      if (destination == null || !folders.writable(destination)) {
        pickerFiles = targets
        mutable.update { it.copy(launchPicker = true) }
      } else {
        runBatch(targets, destination)
      }
    }
  }

  private suspend fun runBatch(targets: List<TransferFile>, destination: Destination) {
    removeExpiredFiles()

    val current = mutable.value
    val files = targets.filter(current::isPending)

    if (files.isEmpty()) {
      finished()
      return
    }

    val id = requireNotNull(current.id)
    val api = transfers(current.secure)

    val requests = TransferRequests { file ->
      mutable.update {
        it.copy(progress = it.progress?.copy(confirmingKey = file.key, burning = file.burn))
      }
    }
    saving = requests

    val completed = mutableMapOf<String, SaveResult>()
    val tracker = mutable.startBatch(files)

    try {
      for (file in files) {
        requests.checkActive()

        // A foreground refresh may have pruned this file while an earlier save was running.
        val pending = mutable.value.isPending(file)
        if (!pending || file.isExpired(now())) {
          if (pending) {
            removeExpiredFiles()
          }

          tracker.skip(file)
          continue
        }

        val result = try {
          when (api.save(id, file, destination, requests, tracker::progress)) {
            SaveOutcome.BURNED -> mutable.update { state ->
              state.withFiles(state.files.filterNot { it.key == file.key }).copy(
                burned = state.burned + file.key,
                progress = state.progress?.copy(burned = state.progress.burned + 1),
              )
            }

            SaveOutcome.UNCONFIRMED -> {
              mutable.update { it.copy(unconfirmed = it.unconfirmed + file.key) }
              pendingRefresh = Load.REFRESH
            }

            SaveOutcome.SAVED -> Unit
          }
          SaveResult.Saved
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (error: Exception) {
          requests.checkActive()
          if (error is DeliveryChanged || error is TransferUnavailable) {
            pendingRefresh = Load.REFRESH
          }
          SaveResult.Failed(error.message ?: "Couldn’t save this file.")
        }

        tracker.complete(file, result)
        completed[file.key] = result
        mutable.update {
          val progress = requireNotNull(it.progress)
          it.copy(progress = progress.completed(result).copy(confirmingKey = null, burning = false))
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
    if (mutable.value.send != null) return sender.cancel()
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
    if (mutable.value.clearAfterSave) clearSession()
    mutable.update {
      if (it.clearAfterSave) return@update GalleryState(notice = message)
      it.copy(
        preparing = false,
        launchPicker = false,
        progress = null,
        cleanup = null,
        notice = message,
      )
    }

    if (mutable.value.keyPrompt != null && session != null) {
      relock()
    }

    if (deferredLink != null) {
      openDeferredLink()
    } else {
      scheduleExpiry()
      drainRefresh()
    }
  }

  override fun onCleared() {
    sender.close()
    clearSession()

    saving?.cancel()
  }
}
