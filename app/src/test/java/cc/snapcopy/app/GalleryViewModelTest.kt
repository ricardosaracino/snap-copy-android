package cc.snapcopy.app

import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.FolderAccess
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.Transfers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class GalleryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val files = listOf("a", "b", "c", "d").map { TransferFile(it, "$it.png", 10, null) }
    private val attempts = mutableListOf<String>()
    private val progressAtStart = mutableMapOf<String, BatchProgress?>()
    private var listFails = false
    private var listCalls = 0
    private var now = Instant.parse("2026-12-15T00:00:00Z")
    private var listing = files
    private var available = true
    private var folderError = false
    private val failures = mutableSetOf<String>()
    private var pauseOn: String? = null
    private val gate = CompletableDeferred<Unit>()
    private var directory = "old"

    private val api = object : Transfers {
        override suspend fun list(id: String, requests: TransferRequests): List<TransferFile> {
            listCalls++
            if (listFails) throw IOException()
            return listing
        }

        override suspend fun save(
            id: String,
            file: TransferFile,
            destination: Destination,
            requests: TransferRequests,
            progress: (Long) -> Unit,
        ) {
            attempts.add(file.encFilename)
            progressAtStart[file.encFilename] = model.state.value.progress
            if (file.encFilename == pauseOn) gate.await()
            requests.checkActive()
            if (file.encFilename in failures) throw IOException("File is no longer available.")
            progress(file.size ?: 10L)
        }
    }
    private val folders = object : FolderAccess {
        override val current get() = Destination.Folder(directory)
        override suspend fun writable(destination: Destination): Boolean {
            if (folderError) throw SecurityException("Folder unavailable")
            return available
        }

        override suspend fun rememberDownloads(atRoot: Boolean) = Unit
        override suspend fun remember(uri: String): Destination.Folder {
            directory = uri
            available = true
            return Destination.Folder(uri)
        }
    }
    private lateinit var model: GalleryViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        model = GalleryViewModel(api, folders) { now }
        model.open("one")
        dispatcher.scheduler.advanceUntilIdle()
    }

    @After
    fun reset() {
        Dispatchers.resetMain()
    }

    @Test
    fun reopenRemovesExpiredFilesBeforeARefreshCompletes() {
        val expiry = now.plusSeconds(60)
        listing = listOf(
            files[0].copy(expiresAt = now),
            files[1].copy(expiresAt = expiry),
            files[2],
        )
        model.open("expiring")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("b", "c"), model.state.value.files.map(TransferFile::encFilename))

        model.toggle("c")
        now = expiry
        listFails = true
        model.onForeground()
        assertTrue(model.state.value.refreshing)
        assertTrue(model.state.value.loading)
        assertEquals(listOf(files[2]), model.state.value.files)
        assertTrue(model.state.value.selected.isEmpty())

        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(model.state.value.refreshing)
        assertFalse(model.state.value.loading)
        assertNotNull(model.state.value.refreshError)
        assertNull(model.state.value.listError)
        assertEquals(listOf(files[2]), model.state.value.files)
    }

    @Test
    fun returningDuringPullRefreshCoversOldFilesUntilTheListArrives() {
        model.toggle("c")
        listing = listOf(files[2])
        model.reload()
        assertFalse(model.state.value.loading)

        model.onForeground()
        assertTrue(model.state.value.loading)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, listCalls)
        assertFalse(model.state.value.loading)
        assertEquals(listing, model.state.value.files)
        assertTrue(model.state.value.selected.isEmpty())
    }

    @Test
    fun refreshKeepsSurvivingSelectionsAndResults() {
        failures += setOf("b", "d")
        model.toggle("c")
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, listCalls)

        val extra = TransferFile("e", "e.png", 10, null)
        listing = listOf(files[2], files[1], extra, files[0])
        model.reload()
        model.reload()
        assertEquals(files, model.state.value.files)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, listCalls)
        assertEquals(listing, model.state.value.files)
        assertEquals(setOf("e"), model.state.value.selected)
        assertEquals(setOf("a", "b"), model.state.value.results.keys)
        assertEquals(SaveResult.Saved, model.state.value.results["a"])
        assertTrue(model.state.value.results["b"] is SaveResult.Failed)
        assertEquals(1, model.state.value.ignoredCount)

        listing = emptyList()
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(model.state.value.files.isEmpty())
        assertTrue(model.state.value.results.isEmpty())
        assertTrue(model.state.value.selected.isEmpty())
    }

    @Test
    fun onlySuccessfulRefreshesRetryPreviewsEvenWhenTheListIsUnchanged() {
        val revision = model.state.value.listRevision
        listFails = true
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(revision, model.state.value.listRevision)

        listFails = false
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(files, model.state.value.files)
        assertEquals(revision + 1, model.state.value.listRevision)
    }

    @Test
    fun replacementsResetResultsButUnchangedFilesKeepTheirState() {
        val expiry = now.plusSeconds(600)
        listing = files.map { it.copy(expiresAt = expiry) }
        model.open("replaced")
        dispatcher.scheduler.advanceUntilIdle()
        model.toggle("d")
        failures += "b"
        model.download()
        dispatcher.scheduler.advanceUntilIdle()

        listing = listOf(
            listing[0].copy(expiresAt = expiry.plusSeconds(30)),
            listing[1].copy(size = 99),
            listing[2].copy(thumbnailUrl = "new-preview"),
            listing[3],
        )
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(setOf("a", "b"), model.state.value.selected)
        assertEquals(mapOf("c" to SaveResult.Saved), model.state.value.results)
        assertEquals(1, model.state.value.ignoredCount)

        failures.clear()
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b", "c", "a", "b"), attempts)
    }

    @Test
    fun expiringLastFailureDoesNotTurnRetryIntoANewDownload() {
        val expiry = now.plusSeconds(60)
        listing = listOf(files[0].copy(expiresAt = expiry))
        model.open("retry")
        dispatcher.scheduler.advanceUntilIdle()
        failures += "a"
        model.download()
        dispatcher.scheduler.advanceUntilIdle()

        listing = listing + files[1]
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(model.state.value.hasFailures)
        assertEquals(setOf("b"), model.state.value.selected)

        now = expiry
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(model.state.value.hasFailures)
        assertEquals(setOf("b"), model.state.value.selected)
        assertEquals(listOf("a"), attempts)

        model.download(retryFailed = true)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a"), attempts)
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b"), attempts)
    }

    @Test
    fun queuedFilesCanExpireOnReturnOrWhileAnEarlierSaveIsRunning() {
        val firstExpiry = now.plusSeconds(10)
        listing = listOf(
            files[0],
            files[1].copy(expiresAt = firstExpiry),
            files[2].copy(expiresAt = firstExpiry.plusSeconds(10)),
            files[3],
        )
        model.open("queue")
        dispatcher.scheduler.advanceUntilIdle()
        pauseOn = "a"
        model.download()
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("a"), attempts)

        now = firstExpiry
        model.onForeground()
        assertEquals(setOf("a", "c", "d"), model.state.value.selected)
        now = now.plusSeconds(10)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("a", "d"), attempts)
        assertEquals(.5f, requireNotNull(progressAtStart["d"]?.fraction), .001f)
        assertEquals(setOf("a", "d"), model.state.value.results.keys)
        assertFalse(model.state.value.hasFailures)
        assertTrue(model.state.value.selected.isEmpty())
    }

    @Test
    fun foregroundRefreshWaitsForActiveDownload() {
        pauseOn = "a"
        model.download()
        dispatcher.scheduler.runCurrent()

        model.reload()
        dispatcher.scheduler.runCurrent()
        assertEquals(1, listCalls)

        model.onForeground()
        dispatcher.scheduler.runCurrent()
        assertEquals(1, listCalls)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, listCalls)
        assertEquals(4, model.state.value.results.values.count { it == SaveResult.Saved })
    }

    @Test
    fun failedOnlyRetryPreservesOutputs() {
        failures += "b"
        model.download()
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b", "c", "d"), attempts)
        assertEquals(3, model.state.value.results.values.count { it == SaveResult.Saved })
        model.showFailure("b")
        assertEquals("File is no longer available.", model.state.value.notice)
        failures.clear()
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b", "c", "d", "b"), attempts)
        assertTrue(model.state.value.results.values.all { it == SaveResult.Saved })
    }

    @Test
    fun cancelKeepsCompletedAndPendingSelection() {
        model.toggle("d")
        pauseOn = "b"
        model.download()
        dispatcher.scheduler.runCurrent()
        assertEquals(1, model.state.value.progress?.saved)
        assertEquals(1f / 3, requireNotNull(model.state.value.progress?.fraction), 0.001f)
        assertEquals(1, model.state.value.progress?.ignored)
        assertEquals(setOf("a", "b", "c"), model.state.value.selected)
        assertTrue(model.state.value.results.isEmpty())
        model.toggle("c")
        model.folder()
        assertFalse(model.state.value.launchPicker)
        model.cancel()
        assertTrue(model.state.value.locked)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(mapOf("a" to SaveResult.Saved), model.state.value.results)
        assertEquals(setOf("b", "c"), model.state.value.selected)
        assertEquals(1, model.state.value.ignoredCount)
        assertEquals(listOf("a", "b"), attempts)
        assertFalse(model.state.value.locked)
    }

    @Test
    fun unknownSizeKeepsProgressIndeterminateAcrossFiles() {
        listing = listOf(files[0].copy(size = null), files[1], files[2])
        model.open("unknown-size")
        dispatcher.scheduler.advanceUntilIdle()
        pauseOn = "c"
        model.download()
        dispatcher.scheduler.runCurrent()
        val progress = requireNotNull(model.state.value.progress)
        assertEquals(2, progress.saved)
        assertNull(progress.fraction)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(3, model.state.value.results.size)
    }

    @Test
    fun staleFolderAndDismissalPreserveTheSelection() {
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
        assertEquals(listOf("a", "b", "c"), attempts)
    }

    @Test
    fun pickerResultAfterProcessDeathSavesTheFolderWithoutResumingDownloads() {
        val restored = GalleryViewModel(api, object : FolderAccess by folders {
            override suspend fun remember(uri: String): Destination.Folder {
                gate.await()
                return folders.remember(uri)
            }
        })
        restored.open("one")
        restored.folderPicked("Trips")
        dispatcher.scheduler.runCurrent()
        assertEquals(files, restored.state.value.files)
        assertTrue(restored.state.value.locked)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(Destination.Folder("Trips"), restored.currentDestination)
        assertTrue(attempts.isEmpty())
        assertFalse(restored.state.value.locked)
    }

    @Test
    fun folderCheckFailureUnlocksSelectionAndAllowsRetry() {
        model.toggle("b")
        folderError = true
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(model.state.value.locked)
        assertEquals("Folder unavailable", model.state.value.notice)
        assertEquals(setOf("a", "c", "d"), model.state.value.selected)
        assertTrue(attempts.isEmpty())
        folderError = false
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a", "c", "d"), attempts)
        assertNull(model.state.value.notice)
    }

    @Test
    fun unavailablePickerDoesNotStartAnOldBatchWhenChangingFoldersLater() {
        available = false
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        model.pickerLaunched()
        model.pickerUnavailable()
        assertFalse(model.state.value.locked)
        assertNotNull(model.state.value.notice)
        model.folder()
        model.pickerLaunched()
        model.folderPicked("new")
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(attempts.isEmpty())
        assertEquals(4, model.state.value.selected.size)
        assertFalse(model.state.value.locked)
    }

    @Test
    fun cancelledRetryRetainsFailuresThatWereNotSaved() {
        failures += listOf("a", "c", "d")
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        failures.clear()
        pauseOn = "c"
        model.download()
        dispatcher.scheduler.runCurrent()
        model.cancel()
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        val state = model.state.value
        assertEquals(SaveResult.Saved, state.results["a"])
        assertEquals(SaveResult.Saved, state.results["b"])
        assertTrue(state.results["c"] is SaveResult.Failed)
        assertTrue(state.results["d"] is SaveResult.Failed)
        assertTrue(state.selected.isEmpty())
        assertEquals(0, state.ignoredCount)
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b", "c", "d", "a", "c", "c", "d"), attempts)
    }

    @Test
    fun rescanningRetriesOnlyAfterAnError() {
        listFails = true
        model.open("second")
        dispatcher.scheduler.advanceUntilIdle()
        assertNotNull(model.state.value.listError)
        listFails = false
        model.open("second")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(files, model.state.value.files)
        model.toggle("a")
        model.open("second")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse("a" in model.state.value.selected)
    }

    @Test
    fun aWarmLinkWaitsForCleanup() {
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

    @Test
    fun emptyAndListErrorAreDifferent() {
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
