package cc.snapcopy.app

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.snapcopy.app.data.Deduplicator
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.FolderAccess
import cc.snapcopy.app.data.SaveOutcome
import cc.snapcopy.app.data.TransferEvent
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferLink
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.Transfers
import cc.snapcopy.app.ui.Fuchsia
import cc.snapcopy.app.ui.clearGalleryOnOpen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class LifecycleDeviceTest {
    @Test
    fun coldAndWarmLinksReachTheSameReceiver() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        fun link(segment: String) = Intent(
            Intent.ACTION_VIEW,
            "https://snapcopy.cc/download/$segment".toUri(),
            context,
            MainActivity::class.java,
        )

        val coldId = "00000000-0000-4000-8000-000000000001"
        val warmId = "00000000-0000-4000-8000-000000000002"
        val cold = link(coldId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(cold) as MainActivity
        lateinit var receiver: GalleryViewModel
        try {
            instrumentation.runOnMainSync {
                receiver = ViewModelProvider(activity)[GalleryViewModel::class.java]
                assertEquals(coldId, receiver.state.value.id)
                activity.startActivity(link(warmId))
            }
            withTimeout(10.seconds) { receiver.state.first { (id) -> id == warmId } }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    @Test
    fun openingFromHistoryDoesNotReplayTheOriginalLinkWhenClearingIsEnabled() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = context.clearGalleryOnOpen
        val history = Intent(
            Intent.ACTION_VIEW,
            "https://snapcopy.cc/secure/download/00000000-0000-4000-8000-000000000001".toUri(),
            context,
            MainActivity::class.java,
        ).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        try {
            context.clearGalleryOnOpen = true
            ActivityScenario.launch<MainActivity>(history).use { scenario ->
                scenario.onActivity {
                    val state = ViewModelProvider(it)[GalleryViewModel::class.java].state.value
                    assertEquals(GalleryState(), state)
                }
            }
        } finally {
            context.clearGalleryOnOpen = original
        }
    }

    @Test
    fun secureLinkStaysLockedAfterRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = "00000000-0000-4000-8000-000000000001"
        val link = Intent(
            Intent.ACTION_VIEW,
            "https://snapcopy.cc/secure/download/$id".toUri(),
            context,
            MainActivity::class.java,
        )
        ActivityScenario.launch<MainActivity>(link).use { scenario ->
            scenario.recreate()
            scenario.onActivity {
                val state = ViewModelProvider(it)[GalleryViewModel::class.java].state.value
                assertEquals(id, state.id)
                assertEquals(true, state.secure)
                assertEquals(KeyPrompt(), state.keyPrompt)
                assertEquals(emptyList<TransferFile>(), state.files)
            }
        }
    }

    @Test
    fun recreationKeepsATransferOpenedAfterTheOriginalLink() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = Intent(
            Intent.ACTION_VIEW,
            "https://snapcopy.cc/download/00000000-0000-4000-8000-000000000001".toUri(),
            context,
            MainActivity::class.java
        )
        ActivityScenario.launch<MainActivity>(original).use { scenario ->
            scenario.onActivity {
                ViewModelProvider(it)[GalleryViewModel::class.java].open(TransferLink("scanned-transfer"))
            }
            scenario.recreate()
            scenario.onActivity {
                assertEquals(
                    "scanned-transfer",
                    ViewModelProvider(it)[GalleryViewModel::class.java].state.value.id
                )
            }
        }
    }

    @Test
    fun recreationRestartsOneSubscriptionAndKeepsTheActiveSave() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val file = TransferFile("a", "test.txt", 1, null)
        val active = MutableStateFlow(0)
        val connections = AtomicInteger()
        fun watch(id: String, secure: Boolean) = flow<TransferEvent> {
            assertEquals("rotation", id)
            assertTrue(!secure)
            active.value++
            connections.incrementAndGet()
            try {
                assertEquals(1, active.value)
                awaitCancellation()
            } finally {
                active.value--
            }
        }

        suspend fun waitForSubscriptions(count: Int) {
            withTimeout(10.seconds) { active.first { it == count } }
        }
        val api = object : Transfers {
            override suspend fun list(id: String, requests: TransferRequests) = listOf(file)
            override suspend fun save(
                id: String,
                file: TransferFile,
                destination: Destination,
                requests: TransferRequests,
                progress: (Long) -> Unit,
            ): SaveOutcome {
                calls.incrementAndGet()
                started.complete(Unit)
                finish.await()
                progress(1)
                return SaveOutcome.SAVED
            }
        }
        val folders = object : FolderAccess {
            override val current = Destination.Folder("test")
            override val deduplicator: Deduplicator get() = error("Unexpected cleanup")
            override suspend fun writable(destination: Destination) = true
            override suspend fun remember(uri: String) = Destination.Folder(uri)
            override suspend fun rememberDownloads() = Unit
            override suspend fun grantCleanupFolder(destination: Destination, uri: String) =
                error("Unexpected folder grant")
        }
        val factory = viewModelFactory {
            initializer { GalleryViewModel(api, folders, { error("Unexpected secure transfer") }) }
        }
        lateinit var original: GalleryViewModel
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                original = ViewModelProvider(it, factory)[GalleryViewModel::class.java]
                it.observeGalleryEvents(original, ::watch)
                original.open(TransferLink("rotation"))
            }
            withTimeout(10.seconds) { original.state.first { (val files) -> files.isNotEmpty() } }
            waitForSubscriptions(1)
            scenario.onActivity { original.download() }
            withTimeout(10.seconds) { started.await() }
            scenario.moveToState(Lifecycle.State.CREATED)
            waitForSubscriptions(0)
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitForSubscriptions(1)
            scenario.recreate()
            waitForSubscriptions(0)
            scenario.onActivity {
                val restored = ViewModelProvider(it, factory)[GalleryViewModel::class.java]
                assertSame(original, restored)
                it.observeGalleryEvents(restored, ::watch)
                assertNotNull(restored.state.value.progress)
                restored.download()
            }
            waitForSubscriptions(1)
            assertEquals(3, connections.get())
            finish.complete(Unit)
            withTimeout(10.seconds) { original.state.first { (val results) -> results[file.key] == SaveResult.Saved } }
            assertEquals(1, calls.get())
        }
        waitForSubscriptions(0)
    }

    @Test
    fun packagedIconMatchesTheAppAccentAndSupportsThemedIcons() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val icon = context.getDrawable(context.applicationInfo.icon) as AdaptiveIconDrawable
        val foreground = requireNotNull(icon.foreground).toBitmap(width = 108, height = 108)

        // Sample the front card and the bolt cutout in the launcher's 108-unit viewport.
        assertEquals(Fuchsia.toArgb(), foreground.getPixel(44, 54))
        assertEquals(Color.TRANSPARENT, foreground.getPixel(54, 54))
        if (Build.VERSION.SDK_INT >= 33) assertNotNull(icon.monochrome)
    }
}
