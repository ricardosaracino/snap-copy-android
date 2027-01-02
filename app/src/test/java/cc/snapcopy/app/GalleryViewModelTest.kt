package cc.snapcopy.app

import cc.snapcopy.app.data.CleanupAccess
import cc.snapcopy.app.data.Deduplicator
import cc.snapcopy.app.data.DeleteOrder
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.FolderAccess
import cc.snapcopy.app.data.InvalidSecureData
import cc.snapcopy.app.data.SaveOutcome
import cc.snapcopy.app.data.SecureTransfers
import cc.snapcopy.app.data.TransferEvent
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferKeyMismatch
import cc.snapcopy.app.data.TransferLink
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.TransferUnavailable
import cc.snapcopy.app.data.Transfers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
    private var unavailable = false
    private var listCalls = 0
    private var listGate: CompletableDeferred<Unit>? = null
    private val observers = CoroutineScope(dispatcher)
    private val updates = MutableSharedFlow<TransferEvent>(extraBufferCapacity = 64)
    private var now = Instant.parse("2026-12-15T00:00:00Z")
    private var listing = files
    private var outcomes = emptyMap<String, SaveOutcome>()
    private var available = true
    private var folderError = false
    private val failures = mutableSetOf<String>()
    private var pauseOn: String? = null
    private var gate = CompletableDeferred<Unit>()
    private lateinit var reportBytes: (Long) -> Unit
    private var directory = "old"

    private val api = object : Transfers {
        override suspend fun list(id: String, requests: TransferRequests): List<TransferFile> {
            listCalls++
            val snapshot = listing
            listGate?.await()
            if (listFails) throw IOException()
            if (unavailable) throw TransferUnavailable()
            return snapshot
        }

        override suspend fun save(
            id: String,
            file: TransferFile,
            destination: Destination,
            requests: TransferRequests,
            progress: (Long) -> Unit,
        ): SaveOutcome {
            attempts.add(file.key)
            progressAtStart[file.key] = model.state.value.progress
            reportBytes = progress
            if (file.key == pauseOn) gate.await()
            requests.checkActive()
            if (file.key in failures) throw IOException("File is no longer available.")
            progress(file.size ?: 10L)
            return outcomes[file.key] ?: SaveOutcome.SAVED
        }
    }
    private val savedFiles = MemoryFiles()
    private val folders = object : FolderAccess {
        override val deduplicator = Deduplicator(savedFiles, dispatcher)
        override val current get() = Destination.Folder(directory)
        override suspend fun writable(destination: Destination): Boolean {
            if (folderError) throw SecurityException("Folder unavailable")
            return available
        }

        override suspend fun rememberDownloads() = Unit
        override suspend fun grantCleanupFolder(destination: Destination, uri: String) =
            error("Unexpected folder grant")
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
        model = GalleryViewModel(api, folders, { error("Unexpected secure transfer") }) { now }
        model.open(TransferLink("one"))
        dispatcher.scheduler.advanceUntilIdle()
    }

    @After
    fun reset() {
        observers.cancel()
        dispatcher.scheduler.runCurrent()
        Dispatchers.resetMain()
    }

    private inner class Secure : SecureTransfers {
        override val deadline: Instant = now.plusSeconds(60)
        var closed = false
        var keyBytes: ByteArray? = null
        var lists = 0
        var secureFiles = listOf(files.first())
        var saves = 0
        override suspend fun unlock(secret: ByteArray, requests: TransferRequests) {
            keyBytes = secret
            if (secret.decodeToString() == "wait") gate.await()
            if (secret.decodeToString() == "wrong") throw TransferKeyMismatch()
        }

        override suspend fun list(id: String, requests: TransferRequests): List<TransferFile> {
            lists++
            return secureFiles
        }

        override suspend fun save(
            id: String,
            file: TransferFile,
            destination: Destination,
            requests: TransferRequests,
            progress: (Long) -> Unit,
        ): SaveOutcome {
            saves++
            if (file.key == pauseOn) gate.await()
            return SaveOutcome.SAVED
        }

        override fun close() {
            closed = true
        }
    }

    private fun unlockedGallery(session: Secure): GalleryViewModel {
        val gallery = GalleryViewModel(api, folders, { session }) { now }
        gallery.open(TransferLink("one", secure = true))
        gallery.unlock("correct")
        dispatcher.scheduler.runCurrent()
        return gallery
    }

    private fun observeGallery() {
        listing = files
        model.reload()
        observers.launch { model.observeTransfers { _, _ -> updates } }
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, updates.subscriptionCount.value)
    }

    private fun sendBurst() {
        repeat(20) { assertTrue(updates.tryEmit(TransferEvent.CHANGED)) }
        dispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun liveBurstsQueueOneFollowUpAndManualRefreshSharesTheRequest() {
        observeGallery()
        val before = listCalls
        val hold = CompletableDeferred<Unit>()
        listGate = hold
        sendBurst()
        assertFalse(model.state.value.refreshing)
        assertEquals(before + 1, listCalls)
        model.reload()
        assertTrue(model.state.value.refreshing)
        sendBurst()
        sendBurst()
        assertEquals(before + 1, listCalls)
        listing = listing.drop(1)
        hold.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(before + 2, listCalls)
        assertEquals(listing, model.state.value.files)
        assertFalse(model.state.value.refreshing)
        assertEquals(1, updates.subscriptionCount.value)
    }

    @Test
    fun liveSignalsDuringASaveReconcileOnceAndPreserveItsOriginalTargets() {
        observeGallery()
        val before = listCalls
        pauseOn = "a"
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        listing = listing.drop(1) + TransferFile("new", "new.png", 4, null)
        sendBurst()
        sendBurst()
        assertEquals(before, listCalls)
        assertEquals(listOf("a"), attempts)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(before + 1, listCalls)
        assertEquals(listOf("a", "b", "c", "d"), attempts)
        assertEquals(setOf("new"), model.state.value.selected)
        assertEquals(setOf("b", "c", "d"), model.state.value.results.keys)
    }

    @Test
    fun liveDeletionDisablesTheRowImmediatelyAndRetiresItWithoutDroppingASameNameReplacement() {
        observeGallery()
        val old = files[1]
        val replacement = old.copy(uuid = "replacement")
        listing = files - old + replacement
        updates.tryEmit(TransferEvent.CHANGED)
        dispatcher.scheduler.advanceTimeBy(201)
        dispatcher.scheduler.runCurrent()
        val changed = model.state.value
        assertEquals(listing, changed.files)
        assertEquals(old, changed.displayedFiles()[1])
        assertEquals(setOf(old.key), changed.deleted.keys)
        assertFalse(old.key in changed.selected)
        assertTrue(replacement.key in changed.selected)
        model.toggle(old.key)
        model.download()
        dispatcher.scheduler.runCurrent()
        assertEquals(listing.map(TransferFile::key), attempts)
        assertEquals(SaveResult.Saved, model.state.value.results[replacement.key])
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(model.state.value.deleted.isEmpty())
        assertEquals(listing, model.state.value.displayedFiles())
    }

    @Test
    fun expiryAndAnUnavailableTransferNeverCountAsRemoteFileDeletions() {
        observeGallery()
        listing = files.map { it.copy(expiresAt = now) }
        model.reload()
        dispatcher.scheduler.runCurrent()
        assertTrue(model.state.value.files.isEmpty())
        assertTrue(model.state.value.deleted.isEmpty())
        listing = files
        model.reload()
        dispatcher.scheduler.runCurrent()
        unavailable = true
        sendBurst()
        assertNotNull(model.state.value.listError)
        assertTrue(model.state.value.displayedFiles().isEmpty())
        assertTrue(model.state.value.selected.isEmpty())
        assertTrue(model.state.value.burned.isEmpty())
        assertEquals(0, updates.subscriptionCount.value)
    }

    @Test
    fun losingAccessDuringALiveRefreshKeepsLocalCleanupOpen() {
        observeGallery()
        val hold = CompletableDeferred<Unit>()
        listGate = hold
        sendBurst()
        model.deduplicate()
        val cleanup = model.state.value.cleanup
        assertTrue(cleanup is Cleanup.Choose)
        unavailable = true
        hold.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertNotNull(model.state.value.listError)
        assertEquals(cleanup, model.state.value.cleanup)
        assertTrue(model.state.value.files.isEmpty())
        model.cancelCleanup()
        assertFalse(model.state.value.locked)
    }

    @Test
    fun restoredFilesAndNewTransfersOutliveEarlierDeletionTimers() {
        listing = files.drop(1)
        model.reload()
        dispatcher.scheduler.runCurrent()
        val first = model.state.value.deleted.getValue("a")
        dispatcher.scheduler.advanceTimeBy(500)
        listing = files
        model.reload()
        dispatcher.scheduler.runCurrent()
        assertTrue(model.state.value.deleted.isEmpty())
        assertEquals(files, model.state.value.displayedFiles())
        listing = files.drop(1)
        model.reload()
        dispatcher.scheduler.runCurrent()
        assertTrue(first !== model.state.value.deleted.getValue("a"))
        dispatcher.scheduler.advanceTimeBy(600)
        assertTrue("a" in model.state.value.deleted)
        listing = files
        model.open(TransferLink("another"))
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(model.state.value.deleted.isEmpty())
        assertEquals(files, model.state.value.displayedFiles())
    }

    @Test
    fun stoppingDropsQueuedLiveWorkWithoutCancellingTheSave() {
        observeGallery()
        val before = listCalls
        pauseOn = "b"
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        sendBurst()
        observers.cancel()
        dispatcher.scheduler.runCurrent()
        assertEquals(0, updates.subscriptionCount.value)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, listCalls)
        assertEquals(files.size, model.state.value.results.size)
        assertFalse(model.state.value.hasFailures)

        model.onForeground()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(before + 1, listCalls)
    }

    @Test
    fun failedLiveRefreshKeepsTheGalleryUsableForManualRefresh() {
        observeGallery()
        val before = model.state.value
        listFails = true
        sendBurst()
        assertEquals(before, model.state.value)
        listFails = false
        listing = listing.drop(1)
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(before.listRevision + 1, model.state.value.listRevision)
        assertEquals(listing, model.state.value.files)
    }

    @Test
    fun switchingTransfersDropsPendingSignalsAndLateListings() {
        observeGallery()
        val before = listCalls
        val hold = CompletableDeferred<Unit>()
        listGate = hold
        sendBurst()
        updates.tryEmit(TransferEvent.CHANGED)
        dispatcher.scheduler.runCurrent()
        listGate = null
        listing = emptyList()
        model.open(TransferLink("two"))
        dispatcher.scheduler.advanceUntilIdle()
        hold.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(before + 2, listCalls)
        assertEquals("two", model.state.value.id)
        assertTrue(model.state.value.files.isEmpty())
        assertEquals(1, updates.subscriptionCount.value)
        model.home()
        dispatcher.scheduler.runCurrent()
        assertEquals(0, updates.subscriptionCount.value)
    }

    @Test
    fun aLockedSecureGalleryDropsTheSubscriptionAndPendingRefresh() {
        val session = Secure().apply { secureFiles = listOf(files.first()) }
        val gallery = unlockedGallery(session)
        observers.launch {
            gallery.observeTransfers { id, secure ->
                assertEquals("one", id)
                assertTrue(secure)
                updates
            }
        }
        dispatcher.scheduler.runCurrent()
        assertEquals(1, updates.subscriptionCount.value)
        updates.tryEmit(TransferEvent.CHANGED)
        dispatcher.scheduler.runCurrent()
        gallery.relock()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, updates.subscriptionCount.value)
        assertEquals(1, session.lists)
        assertTrue(gallery.state.value.galleryHidden)
        assertTrue(session.closed)
    }

    @Test
    fun burnedFilesStayGoneAndAnUncertainSaveCannotBeRetriedAsADownload() {
        outcomes = mapOf("a" to SaveOutcome.BURNED, "b" to SaveOutcome.UNCONFIRMED)
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        val current = model.state.value
        assertEquals(setOf("a"), current.burned)
        assertEquals(setOf("b"), current.unconfirmed)
        assertEquals(files.drop(1), current.files)
        assertEquals(SaveResult.Saved, current.results["b"])
        assertTrue(current.selected.isEmpty())
        assertFalse(current.hasFailures)
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b", "c", "d"), attempts)
    }

    @Test
    fun secureLinkRequiresLocalUnlockAndNeverUsesStandardRequests() {
        val sessions = mutableListOf<Secure>()
        val secure = GalleryViewModel(api, folders, { Secure().also(sessions::add) }) { now }
        secure.open(TransferLink("one", secure = true))
        secure.onForeground()
        secure.reload()
        secure.unlock("ab")
        assertTrue(sessions.isEmpty())
        secure.unlock("wrong")
        assertEquals(
            "Couldn’t unlock these files. Check the transfer key.",
            secure.state.value.keyPrompt?.error,
        )
        assertTrue(sessions.single().closed)
        assertTrue(sessions.single().keyBytes!!.all { it == 0.toByte() })
        secure.unlock("correct")
        dispatcher.scheduler.runCurrent()
        val active = sessions.last()
        assertEquals(1, active.lists)
        assertNull(secure.state.value.keyPrompt)
        assertTrue(active.keyBytes!!.all { it == 0.toByte() })
        secure.download()
        dispatcher.scheduler.runCurrent()
        assertEquals(1, active.saves)
        assertTrue(attempts.isEmpty())
        secure.onForeground()
        dispatcher.scheduler.runCurrent()
        assertEquals(2, active.lists)
        assertEquals(1, listCalls) // Only the original standard model in setup.
        secure.relock()
        assertTrue(active.closed)
        assertTrue(secure.state.value.files.isEmpty())
        assertEquals(KeyPrompt(), secure.state.value.keyPrompt)
        secure.open(TransferLink("one"))
        dispatcher.scheduler.runCurrent()
        assertFalse(secure.state.value.secure)
        assertEquals(2, listCalls)
    }

    @Test
    fun clearOnOpenDropsTheGalleryAndAvoidsAnAutomaticReload() {
        model.toggle("a")
        model.onBackground(clearGallery = true)
        model.onForeground()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(GalleryState(), model.state.value)
        assertEquals(1, listCalls)
        model.open(TransferLink("new"))
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("new", model.state.value.id)
        assertEquals(files, model.state.value.files)
    }

    @Test
    fun clearOnOpenDropsSecureSessionsAndPendingKeyPrompts() {
        val session = Secure()
        val secure = unlockedGallery(session)
        val link = TransferLink("one", secure = true)
        secure.onBackground(clearGallery = true)
        assertTrue(session.closed)
        secure.onForeground()
        assertEquals(GalleryState(), secure.state.value)
        secure.open(link)
        assertEquals(KeyPrompt(), secure.state.value.keyPrompt)
        secure.onBackground(clearGallery = true)
        assertEquals(GalleryState(), secure.state.value)
    }

    @Test
    fun clearOnOpenLetsASecureSaveFinishWithoutReshowingItsGallery() {
        val session = Secure()
        val secure = unlockedGallery(session)
        pauseOn = files.first().key
        secure.download()
        dispatcher.scheduler.runCurrent()
        secure.onBackground(clearGallery = true)
        secure.onForeground()
        assertTrue(secure.state.value.galleryHidden)
        assertNotNull(secure.state.value.progress)
        assertFalse(session.closed)
        gate.complete(Unit)
        dispatcher.scheduler.runCurrent()
        assertTrue(session.closed)
        assertEquals(1, session.saves)
        assertEquals(GalleryState(), secure.state.value)
    }

    @Test
    fun explicitlyReopeningTheSameLinkDuringAHiddenSaveStartsAFreshGallery() {
        pauseOn = files.first().key
        model.download()
        dispatcher.scheduler.runCurrent()
        model.onBackground(clearGallery = true)
        model.onForeground()
        model.open(TransferLink("one"))
        assertTrue(model.state.value.galleryHidden)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, listCalls)
        assertEquals("one", model.state.value.id)
        assertFalse(model.state.value.galleryHidden)
        assertTrue(model.state.value.results.isEmpty())
    }

    @Test
    fun clearingDuringCleanupPreservesTheReviewButDropsTheOldGallery() {
        model.deduplicate()
        model.open(TransferLink("old-queued-link"))
        model.onBackground(clearGallery = true)
        model.onForeground()
        assertTrue(model.state.value.cleanup is Cleanup.Choose)
        assertNull(model.state.value.id)
        model.cancelCleanup()
        assertEquals(GalleryState(), model.state.value)
    }

    @Test
    fun backgroundClosesSecureSessionsAndRejectsALateUnlockForTheSameLink() {
        val sessions = mutableListOf<Secure>()
        val secure = GalleryViewModel(api, folders, { Secure().also(sessions::add) }) { now }
        val link = TransferLink("one", secure = true)
        secure.open(link)
        secure.unlock("wait")
        secure.onBackground(clearGallery = false)
        secure.onForeground()
        secure.open(link)
        gate.complete(Unit)
        dispatcher.scheduler.runCurrent()
        assertTrue(sessions.single().closed)
        assertEquals(0, sessions.single().lists)
        assertEquals(KeyPrompt(), secure.state.value.keyPrompt)

        secure.unlock("correct")
        dispatcher.scheduler.runCurrent()
        assertTrue(secure.state.value.files.isNotEmpty())
        secure.onBackground(clearGallery = false)
        assertTrue(sessions.last().closed)
        secure.onForeground()
        dispatcher.scheduler.runCurrent()
        assertEquals(1, sessions.last().lists)
        assertEquals(GalleryState(id = "one", secure = true, keyPrompt = KeyPrompt()), secure.state.value)

        model.onBackground(clearGallery = false)
        model.onForeground()
        dispatcher.scheduler.runCurrent()
        assertEquals(files, model.state.value.files)
        assertEquals(2, listCalls)
    }

    @Test
    fun backgroundHidesTheSecureGalleryUntilAnActiveDownloadFinishesAndRelocks() {
        val session = Secure()
        val secure = unlockedGallery(session)
        pauseOn = files.first().key
        secure.download()
        dispatcher.scheduler.runCurrent()
        secure.onBackground(clearGallery = false)
        secure.onForeground()
        assertNotNull(secure.state.value.progress)
        assertNotNull(secure.state.value.keyPrompt)
        assertFalse(session.closed)
        gate.complete(Unit)
        dispatcher.scheduler.runCurrent()
        assertEquals(1, session.saves)
        assertTrue(session.closed)
        assertEquals(GalleryState(id = "one", secure = true, keyPrompt = KeyPrompt()), secure.state.value)
    }

    @Test
    fun backgroundClearsTheSessionEvenWhenDuplicateCleanupIsOpen() {
        val session = Secure()
        val secure = unlockedGallery(session)
        secure.deduplicate()
        secure.onBackground(clearGallery = false)
        assertTrue(session.closed)
        assertTrue(secure.state.value.files.isEmpty())
        secure.onForeground()
        secure.cancelCleanup()
        assertEquals(KeyPrompt(), secure.state.value.keyPrompt)
    }

    @Test
    fun failedSessionCreationLeavesTheKeyPromptReadyForRetry() {
        val errors = listOf(
            IllegalArgumentException() to "Secure downloads are unavailable on this device.",
            IOException() to "Couldn’t load this transfer. Check your connection and try again.",
            TransferUnavailable() to "This link has expired or is no longer available.",
            InvalidSecureData() to "Couldn’t verify this secure transfer.",
        )
        val failures = errors.iterator()
        val secure = GalleryViewModel(
            api,
            folders,
            secureFactory = {
                if (failures.hasNext()) throw failures.next().first
                Secure()
            },
            now = { now },
        )
        secure.open(TransferLink("one", secure = true))
        for ((_, expected) in errors) {
            secure.unlock("asdf")
            val prompt = requireNotNull(secure.state.value.keyPrompt)
            assertFalse(prompt.busy)
            assertEquals(expected, prompt.error)
        }
        secure.unlock("correct")
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf(files.first()), secure.state.value.files)
        secure.relock()
    }

    @Test
    fun lateUnlockCannotReplaceTheNextTransferAndExpiredSessionsRelock() {
        val sessions = mutableListOf<Secure>()
        val secure = GalleryViewModel(api, folders, { Secure().also(sessions::add) }) { now }
        secure.open(TransferLink("one", secure = true))
        secure.unlock("wait")
        secure.open(TransferLink("two", secure = true))
        gate.complete(Unit)
        dispatcher.scheduler.runCurrent()
        assertTrue(sessions.first().closed)
        assertEquals(0, sessions.first().lists)
        assertEquals("two", secure.state.value.id)
        secure.unlock("correct")
        dispatcher.scheduler.runCurrent()
        now = now.plusSeconds(61)
        secure.onForeground()
        assertTrue(sessions.last().closed)
        assertEquals(KeyPrompt(), secure.state.value.keyPrompt)
        secure.dismissKey()
        assertNull(secure.state.value.id)
    }

    @Test
    fun downloadsMustHaveAccessBeforeScanningAndStillRequireConfirmation() {
        var granted = false
        val root = Destination.Downloads
        val downloads = object : FolderAccess by folders {
            override val current = root
            override val cleanupDestination = root
            override fun requiredCleanupAccess(destination: Destination) =
                if (granted) null else CleanupAccess.ALL_FILES
        }
        val gallery = GalleryViewModel(api, downloads, { error("Unexpected secure transfer") })
        savedFiles.add("original", 1)
        savedFiles.add("outside", 2)
        gallery.deduplicate()
        assertEquals(Cleanup.Access(root, CleanupAccess.ALL_FILES), gallery.state.value.cleanup)
        gallery.scanDuplicates(DeleteOrder.NEWEST_FIRST)
        gallery.cleanupAccessReturned(null)
        dispatcher.scheduler.advanceUntilIdle()
        val denied = gallery.state.value.cleanup as Cleanup.Result
        assertTrue(denied.detail!!.contains("No files were checked"))
        assertTrue(gallery.state.value.locked)
        assertNull(gallery.state.value.notice)
        assertTrue(savedFiles.reads.isEmpty())
        gallery.cancelCleanup()
        assertFalse(gallery.state.value.locked)

        gallery.deduplicate()
        gallery.onForeground()
        granted = true
        gallery.cleanupAccessReturned(null)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(Cleanup.Choose(root), gallery.state.value.cleanup)
        gallery.scanDuplicates(DeleteOrder.NEWEST_FIRST)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, (gallery.state.value.cleanup as Cleanup.Review).plan.count)
        assertTrue(savedFiles.removed.isEmpty())
        gallery.deleteDuplicates()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("outside"), savedFiles.removed)
    }

    @Test
    fun folderGrantKeepsTheCleanupDialogOpenUntilTheChoiceIsReady() {
        var granted = false
        val downloads = object : FolderAccess by folders {
            override val current = Destination.Downloads
            override val cleanupDestination: Destination
                get() = if (granted) Destination.Folder("downloads") else current

            override fun requiredCleanupAccess(destination: Destination) =
                if (granted) null else CleanupAccess.FOLDER

            override suspend fun grantCleanupFolder(destination: Destination, uri: String) {
                gate.await()
                granted = true
            }
        }
        val gallery = GalleryViewModel(api, downloads, { error("Unexpected secure transfer") })
        gallery.deduplicate()
        gallery.cleanupAccessReturned("downloads")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(Cleanup.Working(Cleanup.Operation.CHECK_ACCESS), gallery.state.value.cleanup)
        assertTrue(gallery.state.value.locked)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(Cleanup.Choose(Destination.Folder("downloads")), gallery.state.value.cleanup)
        assertTrue(savedFiles.reads.isEmpty())
    }

    @Test
    fun cleanupRequiresConfirmationAndHoldsTheFolderLock() {
        savedFiles.add("first", 1)
        savedFiles.add("last", 2)
        model.deduplicate()
        assertTrue(model.state.value.cleanup is Cleanup.Choose)
        model.deleteDuplicates()
        model.scanDuplicates(DeleteOrder.OLDEST_FIRST)
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(model.state.value.cleanup is Cleanup.Review)
        model.folder()
        model.download()
        model.open(TransferLink("deferred"))
        assertEquals("one", model.state.value.id)
        assertTrue(model.state.value.locked)
        assertFalse(model.state.value.launchPicker)
        assertTrue(savedFiles.removed.isEmpty())
        model.deleteDuplicates()
        model.deleteDuplicates()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("first"), savedFiles.removed)
        assertEquals(Cleanup.Result("Cleanup complete", 1), model.state.value.cleanup)
        model.onForeground()
        assertEquals("one", model.state.value.id)
        assertTrue(model.state.value.locked)
        model.cancelCleanup()
        assertEquals("deferred", model.state.value.id)
        assertFalse(model.state.value.locked)
        assertTrue(attempts.isEmpty())
    }

    @Test
    fun rescanningFindsNewCopiesAndResultsCountOnlySuccessfulDeletions() {
        savedFiles.add("original", 1)
        model.deduplicate()
        model.scanDuplicates(DeleteOrder.NEWEST_FIRST)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(Cleanup.Result("No duplicates found", 0), model.state.value.cleanup)
        model.cancelCleanup()

        savedFiles.add("manual", 2)
        savedFiles.add("changed", 3)
        model.deduplicate()
        model.scanDuplicates(DeleteOrder.NEWEST_FIRST)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, (model.state.value.cleanup as Cleanup.Review).plan.count)
        savedFiles.reject = "changed"
        model.deleteDuplicates()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("manual"), savedFiles.removed)
        assertEquals(Cleanup.Result("Cleanup complete", 1, skipped = 1), model.state.value.cleanup)
        model.cancelCleanup()
        assertFalse(model.state.value.locked)
    }

    @Test
    fun cancellingDeletionStillReportsTheCount() {
        savedFiles.add("a", 1)
        savedFiles.add("b", 2)
        model.deduplicate()
        model.scanDuplicates(DeleteOrder.NEWEST_FIRST)
        dispatcher.scheduler.advanceUntilIdle()
        model.deleteDuplicates()
        model.cancelCleanup()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(Cleanup.Result("Cleanup cancelled", 0), model.state.value.cleanup)
        assertTrue(savedFiles.removed.isEmpty())
    }

    @Test
    fun cancellingAndChangingTheDestinationDiscardPendingDeletions() {
        savedFiles.add("a", 1)
        savedFiles.add("b", 2)
        model.deduplicate()
        model.scanDuplicates(DeleteOrder.NEWEST_FIRST)
        model.cancelCleanup()
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(model.state.value.locked)

        model.deduplicate()
        model.scanDuplicates(DeleteOrder.NEWEST_FIRST)
        dispatcher.scheduler.advanceUntilIdle()
        model.cancelCleanup()
        model.deleteDuplicates()
        assertTrue(savedFiles.removed.isEmpty())

        model.deduplicate()
        model.scanDuplicates(DeleteOrder.NEWEST_FIRST)
        dispatcher.scheduler.advanceUntilIdle()
        directory = "new"
        model.deleteDuplicates()
        dispatcher.scheduler.advanceUntilIdle()
        val stopped = model.state.value.cleanup as Cleanup.Result
        assertTrue(stopped.detail!!.contains("save folder changed"))
        assertNull(model.state.value.notice)
        assertTrue(savedFiles.removed.isEmpty())
        model.cancelCleanup()
        assertFalse(model.state.value.locked)
    }

    @Test
    fun reopenRemovesExpiredFilesBeforeARefreshCompletes() {
        val expiry = now.plusSeconds(60)
        listing = listOf(
            files[0].copy(expiresAt = now),
            files[1].copy(expiresAt = expiry),
            files[2],
        )
        model.open(TransferLink("expiring"))
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("b", "c"), model.state.value.files.map(TransferFile::key))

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
    fun equalRefreshReusesTheGalleryButStillAdvancesTheRevision() {
        model.toggle("b")
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        model.toggle("b")
        val before = model.state.value
        assertEquals(setOf("b"), before.selected)
        assertEquals(3, before.results.size)

        listing = files.map { it.copy() }
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()

        val after = model.state.value
        assertSame(before.files, after.files)
        assertSame(before.selected, after.selected)
        assertSame(before.results, after.results)
        assertEquals(before.listRevision + 1, after.listRevision)
        assertFalse(after.refreshing)
    }

    @Test
    fun metadataRefreshReusesSelectionAndResultsForTheSameFileKeys() {
        model.toggle("b")
        failures += "d"
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        model.toggle("b")
        val before = model.state.value

        listing = files.map { it.copy(size = 12, filename = "renamed-${it.filename}") }
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()

        val after = model.state.value
        assertEquals(listing, after.files)
        assertSame(before.selected, after.selected)
        assertSame(before.results, after.results)
        assertTrue(after.retryFailed)
    }

    @Test
    fun cancelledSaveCannotReportProgressToAnotherBatch() {
        pauseOn = "a"
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        val oldProgress = reportBytes
        model.cancel()
        oldProgress(5L)
        assertEquals(0f, model.state.value.progress?.fraction)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        gate = CompletableDeferred()
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        oldProgress(10L)
        assertEquals(0f, model.state.value.progress?.fraction)
        reportBytes(4L)
        assertEquals(.1f, model.state.value.progress?.fraction)
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(4, model.state.value.results.size)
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
    fun equalSizeReplacementsResetResultsWhileUnchangedUuidsKeepTheirState() {
        val expiry = now.plusSeconds(600)
        listing = files.map { it.copy(expiresAt = expiry) }
        model.open(TransferLink("replaced"))
        dispatcher.scheduler.advanceUntilIdle()
        model.toggle("d")
        failures += "b"
        model.download()
        dispatcher.scheduler.advanceUntilIdle()

        listing = listOf(
            listing[0].copy(uuid = "new-a"),
            listing[1].copy(uuid = "new-b"),
            listing[2].copy(expiresAt = expiry.plusSeconds(30), thumbnailUrl = "new-preview"),
            listing[3].copy(size = 99),
        )
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(setOf("new-a", "new-b"), model.state.value.selected)
        assertEquals(mapOf("c" to SaveResult.Saved), model.state.value.results)
        assertEquals(1, model.state.value.ignoredCount)

        failures.clear()
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b", "c", "new-a", "new-b"), attempts)
    }

    @Test
    fun lateSaveAndRetryNeverApplyToASameNameReplacement() {
        val original = files.first().copy(uuid = "024c6ef9-8710-4c11-a841-47535fc84500")
        val next = original.copy(uuid = "024c6ef9-8710-4c11-a841-47535fc84501")
        listing = listOf(original)
        model.reload()
        dispatcher.scheduler.advanceUntilIdle()
        failures += original.key
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(model.state.value.results[original.key] is SaveResult.Failed)

        failures.clear()
        pauseOn = original.key
        model.download()
        dispatcher.scheduler.runCurrent()
        listing = listOf(next)
        model.onForeground()
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf(original.key, original.key), attempts)
        assertEquals(setOf(next.key), model.state.value.selected)
        assertTrue(model.state.value.results.isEmpty())
        model.download(retryFailed = true)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, attempts.size)
        model.download()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(mapOf(next.key to SaveResult.Saved), model.state.value.results)
        assertEquals(next.key, attempts.last())
    }

    @Test
    fun replacementAfterCancellationUsesNewFileSelectionRules() {
        model.toggle("b")
        pauseOn = "a"
        model.download()
        dispatcher.scheduler.runCurrent()
        model.cancel()
        listing = listOf(files[0].copy(uuid = "next-a"), files[1].copy(uuid = "next-b"))
        model.onForeground()
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a"), attempts)
        assertTrue(model.state.value.results.isEmpty())
        assertEquals(setOf("next-a", "next-b"), model.state.value.selected)
    }

    @Test
    fun expiringLastFailureDoesNotTurnRetryIntoANewDownload() {
        val expiry = now.plusSeconds(60)
        listing = listOf(files[0].copy(expiresAt = expiry))
        model.open(TransferLink("retry"))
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
        model.open(TransferLink("queue"))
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
    fun newSelectionsTakePriorityOverUploadRetriesOnly() {
        val selection = GalleryState(
            files = files,
            selected = setOf("b"),
            results = mapOf("a" to SaveResult.Failed("Try again")),
        )
        val sending = selection.copy(send = SendState())
        assertTrue(selection.retryFailed)
        assertFalse(sending.retryFailed)
        assertEquals(listOf(files[1]), sending.batchTargets(sending.retryFailed))
        assertTrue(sending.copy(selected = emptySet()).retryFailed)
    }

    @Test
    fun unknownSizeKeepsProgressIndeterminateAcrossFiles() {
        listing = listOf(files[0].copy(size = null), files[1], files[2])
        model.open(TransferLink("unknown-size"))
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
        val restored = GalleryViewModel(
            api,
            object : FolderAccess by folders {
                override suspend fun remember(uri: String): Destination.Folder {
                    gate.await()
                    return folders.remember(uri)
                }
            },
            { error("Unexpected secure transfer") },
        )
        restored.open(TransferLink("one"))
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
        model.open(TransferLink("second"))
        dispatcher.scheduler.advanceUntilIdle()
        assertNotNull(model.state.value.listError)
        listFails = false
        model.open(TransferLink("second"))
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(files, model.state.value.files)
        model.toggle("a")
        model.open(TransferLink("second"))
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse("a" in model.state.value.selected)
    }

    @Test
    fun aWarmLinkWaitsForCleanup() {
        pauseOn = "a"
        model.download()
        dispatcher.scheduler.runCurrent()
        model.open(TransferLink("two"))
        model.open(TransferLink("three"))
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
        model.open(TransferLink("broken"))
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
