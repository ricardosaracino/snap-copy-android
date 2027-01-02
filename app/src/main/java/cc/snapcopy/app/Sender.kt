package cc.snapcopy.app

import cc.snapcopy.app.data.Delivery
import cc.snapcopy.app.data.FileNames
import cc.snapcopy.app.data.ReverseApi
import cc.snapcopy.app.data.ReverseError
import cc.snapcopy.app.data.SecureKeys
import cc.snapcopy.app.data.SecureManifest
import cc.snapcopy.app.data.TransferEvent
import cc.snapcopy.app.data.TransferEvents
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferKeyMismatch
import cc.snapcopy.app.data.TransferLink
import cc.snapcopy.app.data.TransferUnavailable
import cc.snapcopy.app.data.UploadFile
import cc.snapcopy.app.data.keyDerivation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Duration
import java.time.Instant

internal class Sender(
  private val scope: CoroutineScope,
  private val state: MutableStateFlow<GalleryState>,
  private val api: ReverseApi,
  private val idle: () -> Unit,
) {

  private var link: TransferLink? = null
  private var work: Job? = null
  private var expiry: Job? = null
  private val files = mutableMapOf<String, UploadFile>()
  private val sourceIds = mutableMapOf<String, String>()
  private val uploaded = mutableMapOf<String, String>()
  private val edits = mutableSetOf<Job>()
  private val revision = MutableStateFlow(0L)
  private var reader: String? = null
  private var keys: SecureKeys? = null
  private var manifest: SecureManifest? = null
  private var published = false

  fun matchesGrant(target: TransferLink) = link?.grant?.token == target.grant?.token

  fun close() {
    link = null
    work?.cancel()
    work = null
    expiry?.cancel()
    expiry = null
    files.clear()
    sourceIds.clear()
    reader = null
    uploaded.clear()
    edits.toList().forEach { it.cancel() }
    edits.clear()
    keys?.close()
    keys = null
    manifest = null
    published = false
  }

  fun open(target: TransferLink) {
    link = target
    state.value = GalleryState(id = target.id, secure = target.secure, send = SendState())
    checkLink()
  }

  fun checkLink() {
    val target = link ?: return
    if (state.value.locked || state.value.keyPrompt?.busy == true) return
    val initial = expiry == null
    work?.cancel()
    state.update { it.copy(loading = initial, listError = null, refreshing = !initial) }
    work = scope.launch {
      try {
        val checked = api.check(target)
        ensureActive()
        reader = checked.receiptToken
        val deadline = minOf(state.value.send?.deadline ?: checked.deadline, checked.deadline)
        expiry?.cancel()
        expiry = scope.launch {
          delay(Duration.between(Instant.now(), deadline).toMillis().coerceAtLeast(1L))
          ended()
        }
        state.update {
          it.copy(
            loading = false,
            refreshing = false,
            listRevision = it.listRevision + 1,
            refreshError = null,
            send = it.send?.copy(
              deadline = deadline,
              creatingKey = target.secure && manifest == null,
            ),
            keyPrompt = if (target.secure && keys == null) KeyPrompt() else null,
          )
        }
        revision.value++
      } catch (error: Exception) {
        ensureActive()
        if (error.accessEnded()) {
          ended()
        } else {
          val message = "Couldn’t check the upload link. Check your connection and retry."
          state.update {
            if (initial) it.copy(loading = false, listError = message)
            else it.copy(refreshing = false, refreshError = message)
          }
        }
      }
    }
  }

  private fun ended(message: String = "This upload link is unavailable. Scan a new QR code.") {
    close()
    state.value = GalleryState(notice = message)
    idle()
  }

  fun lock() {
    work?.cancel()
    keys?.close()
    keys = null
    state.update {
      it.copy(
        keyPrompt = KeyPrompt(),
        refreshing = false,
        progress = null,
        send = it.send?.copy(picking = false),
      )
    }
  }

  fun unlock(secret: ByteArray) {
    val existing = manifest
    work = scope.launch(start = CoroutineStart.UNDISPATCHED) {
      var opened: SecureKeys? = null
      try {
        val id = requireNotNull(link).id
        withContext(Dispatchers.Default) {
          keyDerivation.withPermit {
            opened = if (existing == null) {
              SecureKeys.create(id, secret)
            } else {
              SecureKeys.open(id, secret, existing)
            }
          }
        }
        keys = opened
        manifest = requireNotNull(opened).manifest
        state.update { it.copy(keyPrompt = null, send = it.send?.copy(creatingKey = false)) }
      } catch (failure: Throwable) {
        ensureActive()
        if (failure !is Exception && failure !is LinkageError) throw failure
        val message = if (failure is TransferKeyMismatch) {
          "Check the transfer key."
        } else {
          "Couldn’t prepare Secure Copy on this device."
        }
        state.update { it.copy(keyPrompt = KeyPrompt(error = message)) }
      } finally {
        secret.fill(0)
        if (keys !== opened) opened?.close()
      }
    }
  }

  fun startPicker(): Boolean {
    val current = state.value
    val send = current.send ?: return false
    if (current.locked || current.galleryHidden || current.refreshing || send.deadline == null) {
      return false
    }
    state.value = current.copy(send = send.copy(picking = true))
    return true
  }

  fun pickerUnavailable() {
    if (state.value.send?.picking == true) finishPicker("Couldn’t open the file picker.")
  }

  fun picked(sources: Map<String, () -> UploadFile>) {
    val current = state.value
    if (current.send?.picking != true) return

    // Filter previously staged URIs before opening a provider or querying cloud metadata.
    val pending = sources.filterKeys { it !in sourceIds }
    if (pending.isEmpty()) return finishPicker()

    work = scope.launch {
      val additions = withContext(Dispatchers.IO) {
        val names = if (current.secure) null else {
          FileNames(current.files.mapTo(mutableSetOf()) { it.filename })
        }
        pending.mapNotNull { (id, read) ->
          ensureActive()
          try {
            val source = read()
            id to (names?.create(source.file.filename, source::renamed) ?: source)
          } catch (_: Exception) {
            ensureActive()
            null
          }
        }
      }

      val rows = additions.map { (id, source) ->
        sourceIds[id] = source.file.key
        files[source.file.key] = source
        source.file
      }
      val message = if (rows.size < pending.size) {
        "Some files couldn’t be opened. Try choosing them again."
      } else {
        null
      }
      finishPicker(message, rows)
    }
  }

  private fun finishPicker(message: String? = null, rows: List<TransferFile> = emptyList()) {
    state.update { gallery ->
      val ready = gallery.copy(send = gallery.send?.copy(picking = false), notice = message)
      if (rows.isEmpty()) ready else ready.copy(
        files = gallery.files + rows,
        deleted = gallery.deleted - rows.map(TransferFile::key),
        selected = rows.mapTo(gallery.selected.toMutableSet(), TransferFile::key),
      )
    }
    idle()
  }

  fun upload() {
    val target = link ?: return
    val current = state.value
    if (current.locked || current.refreshing || current.galleryHidden) return
    if (current.send?.changingBurn?.isNotEmpty() == true) return
    val targets = current.batchTargets(current.retryFailed)
    if (targets.isEmpty()) return
    val batch = keys

    work = scope.launch(start = CoroutineStart.UNDISPATCHED) {
      val tracker = state.startBatch(targets)
      try {
        reader = api.check(target).receiptToken
        if (target.secure && !published) {
          api.publish(target, requireNotNull(batch).manifest.json)
          published = true
        }
        for (file in targets) {
          ensureActive()
          val source = files.getValue(file.key)
          val result = try {
            val uuid = api.upload(target, source, batch, file.burn, tracker::progress)
            ensureActive()
            uploaded[file.key] = uuid
            files.remove(file.key)
            SaveResult.Sent
          } catch (failure: Exception) {
            ensureActive()
            if (failure.accessEnded()) throw failure
            SaveResult.Failed(failure.uploadError())
          }
          tracker.complete(file, result)
          state.update {
            val progress = requireNotNull(it.progress)
            it.copy(
              selected = it.selected - file.key,
              results = it.results + (file.key to result),
              progress = progress.completed(result),
            )
          }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        if (failure.accessEnded()) {
          ended()
        } else if (failure is ReverseError && failure.status == 409) {
          ended("Another sender set the transfer key. Scan a new QR code.")
        } else {
          state.update { it.copy(notice = failure.uploadError()) }
        }
      } finally {
        if (link === target && state.value.progress != null) {
          state.update { it.copy(progress = null) }
          revision.value++
          idle()
        }
      }
    }
  }

  fun toggleBurn(key: String?) {
    val target = link ?: return
    val current = state.value
    if (key == null && current.send?.changingBurn?.isNotEmpty() == true) return
    val targets = current.files.filter { (key == null || key == it.key) && current.canBurn(it.key) }
    val enabled = targets.any { !it.burn }
    val changes = targets.filter { it.burn != enabled }.mapTo(mutableSetOf()) { it.key }
    if (changes.isEmpty()) return
    val uuids = changes.mapNotNull(uploaded::get)
    if (uuids.isEmpty()) {
      applyBurn(changes, enabled)
      return
    }

    state.update { it.copy(send = it.send?.copy(changingBurn = it.send.changingBurn + changes)) }
    val edit = scope.launch {
      try {
        api.burn(target, uuids, enabled)
        ensureActive()
        applyBurn(changes, enabled)
      } catch (error: Exception) {
        ensureActive()
        if (error.accessEnded()) ended()
        else state.update { it.copy(notice = "Couldn’t update burn. Check the files and retry.") }
      } finally {
        if (link === target) {
          state.update {
            it.copy(send = it.send?.copy(changingBurn = it.send.changingBurn - changes))
          }
          revision.value++
        }
      }
    }
    edits.add(edit)
    edit.invokeOnCompletion { edits.remove(edit) }
  }

  private fun applyBurn(changes: Set<String>, enabled: Boolean) {
    state.update { current ->
      current.copy(files = current.files.map { file ->
        if (file.key in changes && current.results[file.key] != SaveResult.Transferred &&
          current.results[file.key] != SaveResult.Burned
        ) file.copy(burn = enabled) else file
      })
    }
  }

  // Collect only in the foreground. Use the private grant for tickets and snapshots, never writes.
  suspend fun observeReceipts(
    watch: (TransferLink, String) -> Flow<TransferEvent> = TransferEvents.shared::receipts,
  ) {
    state.map {
      // A transferred file can still be deleted while the invitation is open.
      if (it.galleryHidden || it.send == null || it.progress != null) null
      else if (it.results.values.any { r -> r == SaveResult.Sent || r == SaveResult.Transferred }) {
        reader
      } else null
    }.distinctUntilChanged().collectLatest { token ->
      val target = link ?: return@collectLatest
      if (token == null) return@collectLatest
      // SUBSCRIBED fetches the initial snapshot. Later batches may race a download.
      merge(watch(target, token), revision.drop(1).map { TransferEvent.CHANGED })
        .conflate().collect { event ->
          if (event == TransferEvent.ENDED) {
            if (link === target) ended()
            return@collect
          }
          delay(150)
          val before = revision.value
          try {
            val snapshot = api.status(target, token)
            currentCoroutineContext().ensureActive()
            if (link === target && before == revision.value && state.value.progress == null) {
              applyStatus(target, snapshot)
            }
          } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (link === target && error.accessEnded()) ended()
          }
        }
    }
  }

  private fun applyStatus(target: TransferLink, snapshot: Map<String, Delivery>) {
    val burned = mutableSetOf<String>()
    val deleted = mutableSetOf<String>()
    val current = state.value
    val results = current.results.toMutableMap()
    val rows = current.files.mapNotNull { file ->
      val uuid = uploaded[file.key] ?: return@mapNotNull file
      if (results[file.key] == SaveResult.Burned) return@mapNotNull file
      val row = snapshot[uuid]
      if (row == null || (!row.available && !row.burn)) {
        deleted.add(file.key)
        results.remove(file.key)
        uploaded.remove(file.key)
        return@mapNotNull null
      }
      if (row.transferred) {
        results[file.key] = if (row.burn) {
          burned.add(file.key)
          SaveResult.Burned
        } else SaveResult.Transferred
      }
      if (file.burn == row.burn) file else file.copy(burn = row.burn)
    }
    val next = current.copy(files = rows, results = results)
    if (deleted.isEmpty()) {
      state.value = next
    } else {
      sourceIds.values.removeAll(deleted)
      state.publishSnapshot(scope, next, Instant.now())
    }
    if (burned.isEmpty()) return
    scope.launch {
      delay(removalDelayMillis)
      if (link !== target) return@launch
      sourceIds.values.removeAll(burned)
      val removed = burned.mapNotNull(uploaded::remove)
      state.update { gallery ->
        gallery.copy(
          files = gallery.files.filterNot { it.key in burned },
          results = gallery.results - burned,
          burned = gallery.burned + removed,
        )
      }
    }
  }

  fun cancel() {
    if (state.value.progress != null) work?.cancel()
  }
}

private fun Exception.accessEnded() = this is TransferUnavailable || this is ReverseError && ended

private fun Exception.uploadError(): String = when {
  this is ReverseError && reason == "FILENAME_TOO_LONG" -> "Shorten this filename and try again."
  this is ReverseError && status == 413 -> "This file exceeds the available transfer limits."
  this is ReverseError && status == 503 -> "The server is busy. Try again later."
  this is IOException -> "Couldn’t upload this file. Check the file and your connection."
  else -> "Couldn’t send files. Try again."
}
