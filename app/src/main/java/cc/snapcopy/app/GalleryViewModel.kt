package cc.snapcopy.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.FolderAccess
import cc.snapcopy.app.data.InvalidTransferException
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.Transfers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface SaveResult {
    data object Saved : SaveResult
    data class Failed(val reason: String) : SaveResult
}

data class BatchProgress(
    val saved: Int = 0, val failed: Int = 0, val ignored: Int = 0,
    val fraction: Float?, val cancelling: Boolean = false,
)

data class GalleryState(
    val id: String? = null,
    val loading: Boolean = false,
    val listError: String? = null,
    val files: List<TransferFile> = emptyList(),
    val selected: Set<String> = emptySet(),
    val results: Map<String, SaveResult> = emptyMap(),
    val preparing: Boolean = false,
    val launchPicker: Boolean = false,
    val progress: BatchProgress? = null,
    val notice: String? = null,
) {
    val locked get() = preparing || (progress != null)
    val hasFailures get() = results.values.any { it is SaveResult.Failed }
    // File keys are unique and a completed file is never selected.
    val ignoredCount get() = files.size - selected.size - results.size
}

class GalleryViewModel(private val api: Transfers, private val folders: FolderAccess) : ViewModel() {
    private val mutable = MutableStateFlow(GalleryState())
    val state = mutable.asStateFlow()
    private var listing: TransferRequests? = null
    private var saving: TransferRequests? = null
    private var deferredId: String? = null
    private var pickerFiles: List<TransferFile> = emptyList()
    val currentDestination get() = folders.current

    fun open(id: String) {
        val current = mutable.value
        val shouldLoad = current.id != id || current.listError != null
        if (current.locked) {
            deferredId = id.takeIf { shouldLoad }
        } else if (shouldLoad) {
            load(id)
        }
    }

    fun reload() {
        val current = mutable.value
        if (!current.locked && (current.listError != null)) current.id?.let(::load)
    }

    private fun load(id: String) {
        listing?.cancel()
        val requests = TransferRequests()
        listing = requests
        mutable.value = GalleryState(id = id, loading = true)
        viewModelScope.launch {
            try {
                val files = api.list(id, requests)
                if (listing === requests) {
                    mutable.value = mutable.value.copy(
                        loading = false,
                        files = files,
                        selected = files.mapTo(mutableSetOf(), TransferFile::encFilename),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (listing === requests) {
                    val reason = if (error is InvalidTransferException) error.message
                        else "Couldn’t load this transfer. Check your connection and try again."
                    mutable.value = mutable.value.copy(loading = false, listError = reason)
                }
            } finally {
                if (listing === requests) listing = null
            }
        }
    }

    fun toggle(key: String) {
        val current = mutable.value
        if (current.locked || (key in current.results) || current.files.none { (encFilename) -> encFilename == key }) return
        val selection = if (key in current.selected) current.selected - key else current.selected + key
        mutable.value = current.copy(selected = selection)
    }

    fun folder() {
        if (mutable.value.locked || mutable.value.loading) return
        mutable.update { it.copy(preparing = true, launchPicker = true, notice = null) }
    }

    fun useDownloads(atRoot: Boolean) {
        if (mutable.value.locked || mutable.value.loading) return
        prepareFolder {
            folders.rememberDownloads(atRoot)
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

    fun pickerLaunched() { mutable.update { it.copy(launchPicker = false) } }

    fun folderPicked(uri: String?) {
        // Android can deliver the picker result to a new process. Keep the choice even
        // when the pending batch is gone, without starting a download in the new process.
        val current = mutable.value
        if (current.progress != null) return
        val targets = pickerFiles
        pickerFiles = emptyList()
        if (uri == null) {
            if (current.preparing) finished()
            return
        }
        prepareFolder {
            val destination = folders.remember(uri)
            if (targets.isEmpty()) finished() else runBatch(targets, destination)
        }
    }

    fun download() {
        val current = mutable.value
        if (current.locked || (current.id == null)) return
        val retry = current.hasFailures
        val targets = current.files.filter { (encFilename) ->
            if (retry) current.results[encFilename] is SaveResult.Failed
            else encFilename in current.selected
        }
        if (targets.isEmpty()) return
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

    private suspend fun runBatch(files: List<TransferFile>, destination: Destination) {
        val id = requireNotNull(mutable.value.id)
        val requests = TransferRequests()
        saving = requests
        val completed = mutableMapOf<String, SaveResult>()
        val total = files.sumOf { (val size) -> size?.toDouble() ?: 0.0 }
        var reliable = total > 0 && files.all { (val size) -> size != null }
        var priorBytes = 0.0
        var lastPercent = 0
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
                val result = try {
                    api.save(id, file, destination, requests) { received ->
                        if (!reliable) return@save
                        val fraction = ((priorBytes + received) / total).coerceIn(0.0, 1.0).toFloat()
                        val percent = (fraction * 100).toInt()
                        if (percent != lastPercent) {
                            mutable.update { it.copy(progress = it.progress?.copy(fraction = fraction)) }
                            lastPercent = percent
                        }
                    }
                    priorBytes += file.size ?: 0L
                    SaveResult.Saved
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    requests.checkActive()
                    reliable = false
                    SaveResult.Failed(error.message ?: "Couldn’t save this file.")
                }
                completed[file.encFilename] = result
                mutable.update {
                    val progress = requireNotNull(it.progress)
                    it.copy(
                        progress = progress.copy(
                            fraction = progress.fraction.takeIf { reliable },
                            saved = progress.saved + if (result == SaveResult.Saved) 1 else 0,
                            failed = progress.failed + if (result is SaveResult.Failed) 1 else 0,
                        ),
                    )
                }
            }
        } catch (_: CancellationException) {
            // The writer has closed the active stream and removed its partial output.
        } finally {
            saving = null
            mutable.update { it.copy(results = it.results + completed, selected = it.selected - completed.keys) }
            finished()
        }
    }

    fun cancel() {
        val requests = saving ?: return
        mutable.update { it.copy(progress = it.progress?.copy(cancelling = true)) }
        requests.cancel()
    }

    fun showFailure(key: String) {
        if (mutable.value.locked) return
        val reason = (mutable.value.results[key] as? SaveResult.Failed)?.reason ?: return
        mutable.update { it.copy(notice = reason) }
    }

    fun dismissNotice() { mutable.update { it.copy(notice = null) } }

    private fun finished(message: String? = null) {
        mutable.update { it.copy(preparing = false, launchPicker = false, progress = null, notice = message) }
        val next = deferredId
        deferredId = null
        next?.let(::open)
    }

    override fun onCleared() {
        listing?.cancel()
        saving?.cancel()
    }
}
