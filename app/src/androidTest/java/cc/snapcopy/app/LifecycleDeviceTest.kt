package cc.snapcopy.app

import android.content.Intent
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.FolderAccess
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.Transfers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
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

        val cold = link("snapcopy-android-routing-check").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(cold) as MainActivity
        lateinit var receiver: GalleryViewModel
        try {
            instrumentation.runOnMainSync {
                receiver = ViewModelProvider(activity)[GalleryViewModel::class.java]
                assertEquals("snapcopy-android-routing-check", receiver.state.value.id)
                activity.startActivity(link("snapcopy%20android%20warm"))
            }
            withTimeout(10.seconds) { receiver.state.first { (id) -> id == "snapcopy android warm" } }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    @Test
    fun recreationKeepsATransferOpenedAfterTheOriginalLink() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = Intent(
            Intent.ACTION_VIEW,
            "https://snapcopy.cc/download/original".toUri(),
            context,
            MainActivity::class.java
        )
        ActivityScenario.launch<MainActivity>(original).use { scenario ->
            scenario.onActivity {
                ViewModelProvider(it)[GalleryViewModel::class.java].open("scanned-transfer")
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
    fun recreationKeepsTheActiveRequestAndSelection() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val file = TransferFile("a", "test.txt", 1, null)
        val api = object : Transfers {
            override suspend fun list(id: String, requests: TransferRequests) = listOf(file)
            override suspend fun save(
                id: String,
                file: TransferFile,
                destination: Destination,
                requests: TransferRequests,
                progress: (Long) -> Unit,
            ) {
                calls.incrementAndGet()
                started.complete(Unit)
                finish.await()
                progress(1)
            }
        }
        val folders = object : FolderAccess {
            override val current = Destination.Folder("test")
            override suspend fun writable(destination: Destination) = true
            override suspend fun remember(uri: String) = Destination.Folder(uri)
            override suspend fun rememberDownloads(atRoot: Boolean) = Unit
        }
        val factory = viewModelFactory { initializer { GalleryViewModel(api, folders) } }
        lateinit var original: GalleryViewModel
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                original = ViewModelProvider(it, factory)[GalleryViewModel::class.java]
                original.open("rotation")
            }
            withTimeout(10.seconds) { original.state.first { (val files) -> files.isNotEmpty() } }
            scenario.onActivity { original.download() }
            withTimeout(10.seconds) { started.await() }
            scenario.recreate()
            scenario.onActivity {
                val restored = ViewModelProvider(it, factory)[GalleryViewModel::class.java]
                assertSame(original, restored)
                assertNotNull(restored.state.value.progress)
                restored.download()
            }
            finish.complete(Unit)
            withTimeout(10.seconds) { original.state.first { (val results) -> results[file.encFilename] == SaveResult.Saved } }
            assertEquals(1, calls.get())
        }
    }

    @Test
    fun packagedIconProvidesTheSystemMonochromeLayer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val icon = context.getDrawable(context.applicationInfo.icon) as AdaptiveIconDrawable
        assertNotNull(icon.foreground)
        if (Build.VERSION.SDK_INT >= 33) assertNotNull(icon.monochrome)
    }
}
