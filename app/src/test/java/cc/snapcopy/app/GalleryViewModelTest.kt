package cc.snapcopy.app

import cc.snapcopy.app.data.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class GalleryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val files = listOf("a", "b", "c", "d").map { TransferFile(it, "$it.png", 10, null) }
    private val attempts = mutableListOf<String>()
    private var listFails = false
    private var listing = files
    private var available = true
    private val failures = mutableSetOf<String>()
    private var pauseOn: String? = null
    private val gate = CompletableDeferred<Unit>()
    private var directory = "old"

    private val api = object : Transfers {
        override suspend fun list(id: String, requests: TransferRequests): List<TransferFile> {
            if (listFails) throw IOException()
            return listing
        }
        override suspend fun save(
            id: String,
            file: TransferFile,
            destination: Destination,
            requests: TransferRequests,
            progress: (Long, Long?) -> Unit,
        ) {
            attempts.add(file.encFilename)
            if (file.encFilename == pauseOn) gate.await()
            requests.checkActive()
            if (file.encFilename in failures) throw IOException("File is no longer available.")
            progress(10, 10)
        }
    }
    private val folders = object : FolderAccess {
        override val current get() = Destination.Folder(directory)
        override suspend fun writable(destination: Destination) = available
        override suspend fun rememberDownloads(atRoot: Boolean) = Unit
        override suspend fun remember(uri: String): Destination.Folder {
            directory = uri
            available = true
            return Destination.Folder(uri)
        }
    }
    private lateinit var model: GalleryViewModel
    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        model = GalleryViewModel(api, folders)
        model.open("one")
        dispatcher.scheduler.advanceUntilIdle()
    }
    @After fun reset() { Dispatchers.resetMain() }

    @Test fun failedOnlyRetryPreservesOutputs() {
        failures += "b"
        model.download()
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a","b","c","d"), attempts)
        assertEquals(3, model.state.value.results.values.count { it == SaveResult.Saved })
        model.showFailure("b")
        assertEquals("File is no longer available.", model.state.value.notice)
        failures.clear()
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a","b","c","d","b"), attempts)
        assertTrue(model.state.value.results.values.all { it == SaveResult.Saved })
    }

    @Test fun cancelKeepsCompletedAndPendingSelection() {
        model.toggle("d")
        pauseOn = "b"
        model.download()
        dispatcher.scheduler.runCurrent()
        assertEquals(1, model.state.value.progress?.saved)
        assertEquals(1, model.state.value.progress?.ignored)
        assertEquals(setOf("a","b","c"), model.state.value.selected)
        assertTrue(model.state.value.results.isEmpty())
        model.toggle("c")
        model.folder()
        assertFalse(model.state.value.launchPicker)
        model.cancel()
        assertTrue(model.state.value.locked)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(mapOf("a" to SaveResult.Saved), model.state.value.results)
        assertEquals(setOf("b","c"), model.state.value.selected)
        assertEquals(1, model.state.value.ignoredCount)
        assertEquals(listOf("a","b"), attempts)
        assertFalse(model.state.value.locked)
    }

    @Test fun staleFolderAndDismissalPreserveTheSelection() {
        available = false
        model.toggle("d")
        model.download()
        dispatcher.scheduler.runCurrent()
        assertTrue(model.state.value.launchPicker)
        model.pickerLaunched()
        model.folderPicked(null)
        assertEquals("old", directory)
        assertTrue(attempts.isEmpty())
        model.download()
        dispatcher.scheduler.runCurrent()
        model.pickerLaunched()
        model.folderPicked("new")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("new", directory)
        assertEquals(listOf("a","b","c"), attempts)
    }

    @Test fun aWarmLinkWaitsForCleanup() {
        pauseOn = "a"
        model.download()
        dispatcher.scheduler.runCurrent()
        model.open("two")
        model.open("three")
        assertEquals("one", model.state.value.id)
        model.cancel()
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("three", model.state.value.id)
        assertTrue(model.state.value.results.isEmpty())
        assertEquals(4, model.state.value.selected.size)
    }

    @Test fun emptyAndListErrorAreDifferent() {
        listFails = true
        model.open("broken")
        dispatcher.scheduler.advanceUntilIdle()
        assertNotNull(model.state.value.listError)
        listFails = false
        listing = emptyList()
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()
        assertNull(model.state.value.listError)
        assertTrue(model.state.value.files.isEmpty())
    }
}
