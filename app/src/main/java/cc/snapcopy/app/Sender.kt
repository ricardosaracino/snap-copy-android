package cc.snapcopy.app

import cc.snapcopy.app.data.FileNames
import cc.snapcopy.app.data.ReverseApi
import cc.snapcopy.app.data.ReverseError
import cc.snapcopy.app.data.SecureKeys
import cc.snapcopy.app.data.SecureManifest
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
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
  private val sourceIds = mutableSetOf<String>()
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
        val deadline = minOf(state.value.send?.deadline ?: checked, checked)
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
            send = SendState(deadline, creatingKey = target.secure && manifest == null),
            keyPrompt = if (target.secure && keys == null) KeyPrompt() else null,
          )
        }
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
        sourceIds.add(id)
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
        selected = rows.mapTo(gallery.selected.toMutableSet(), TransferFile::key),
      )
    }
    idle()
  }

  fun upload() {
    val target = link ?: return
    val current = state.value
    if (current.locked || current.refreshing || current.galleryHidden) return
    val targets = current.batchTargets(current.retryFailed)
    if (targets.isEmpty()) return
    val batch = keys

    work = scope.launch(start = CoroutineStart.UNDISPATCHED) {
      val tracker = state.startBatch(targets)
      try {
        api.check(target)
        if (target.secure && !published) {
          api.publish(target, requireNotNull(batch).manifest.json)
          published = true
        }
        for (file in targets) {
          ensureActive()
          val source = files.getValue(file.key)
          val result = try {
            api.upload(target, source, batch, tracker::progress)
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
          idle()
        }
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
