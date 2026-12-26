package cc.snapcopy.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import cc.snapcopy.app.data.AndroidStorage
import cc.snapcopy.app.data.SecureTransfers
import cc.snapcopy.app.data.StandardApi
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.data.TransferLink
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.Transfers
import cc.snapcopy.app.ui.useSystemColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class SecureGalleryDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private lateinit var model: GalleryViewModel
    private var closed = false

    @Before
    fun useLocalTransfer() {
        val context = compose.activity.applicationContext
        val storage = AndroidStorage(context)
        val api = StandardApi(storage)
        fun session() = object : SecureTransfers, Transfers by api {
            override val deadline = Instant.now().plusSeconds(3600)
            override suspend fun unlock(secret: ByteArray, requests: TransferRequests) = Unit
            override suspend fun list(id: String, requests: TransferRequests) =
                listOf(TransferFile("file", "private.txt", 1, null))
            override fun close() { closed = true }
        }
        val factory = viewModelFactory {
            initializer { GalleryViewModel(api, storage, { session() }) }
        }
        // Recreate with a local transfer so the real activity handles both dialogs.
        model = compose.runOnIdle {
            val activity = compose.activity
            activity.viewModelStore.clear()
            ViewModelProvider(activity, factory)[GalleryViewModel::class.java]
        }
        compose.activityRule.scenario.recreate()
    }

    private fun unlock() {
        compose.runOnIdle { model.open(TransferLink("share", secure = true)) }
        compose.onNode(hasSetTextAction()).performTextInput("test")
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithContentDescription("private.txt").assertIsDisplayed()
    }

    @Test
    fun appColorsKeepsItsPositionAndDoesNotLockASecureGallery() {
        val context = compose.activity.applicationContext
        val original = context.useSystemColors
        try {
            val palette = compose.onNodeWithContentDescription("App colors")
            val position = palette.fetchSemanticsNode().boundsInRoot.center
            val lock = compose.onNodeWithText("Lock")
            lock.assertDoesNotExist()
            unlock()
            assertEquals(position, palette.fetchSemanticsNode().boundsInRoot.center)
            val file = compose.onNodeWithContentDescription("private.txt")
            file.assertIsDisplayed().performClick().assertIsOff()

            palette.performTouchInput { click() }
            compose.onNodeWithText("App colors").assertIsDisplayed()
            compose.onNodeWithText("Cancel").performClick()
            compose.onRoot().performTouchInput { click(position) }
            compose.onNodeWithText("Unlock files").assertDoesNotExist()
            compose.onNodeWithText("App colors").assertIsDisplayed()
            val option = if (original) "Snap Copy" else "System"
            compose.onNode(hasText(option) and hasAnyAncestor(isDialog())).performClick()
            compose.onNodeWithText("Continue").performClick()
            compose.onNodeWithText("Unlock files").assertDoesNotExist()
            file.assertIsDisplayed().assertIsOff()
            compose.runOnIdle {
                assertFalse(closed)
                assertEquals(!original, context.useSystemColors)
            }

            val scan = compose.onNodeWithText("Scan").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val button = lock.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(button.left >= scan.right)
            assertEquals(scan.center.y, button.center.y, 1f)
            lock.performTouchInput { click() }
            compose.onNodeWithText("Unlock files").assertIsDisplayed()
            lock.assertDoesNotExist()
            compose.runOnIdle { assertTrue(closed) }
        } finally {
            context.useSystemColors = original
        }
    }

    @Test
    fun reopeningLocksTheGalleryAndClearsUnsubmittedKeysButRotationKeepsTheSession() {
        val scenario = compose.activityRule.scenario
        fun reopen() {
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            compose.onNodeWithText("Unlock files").assertIsDisplayed()
            compose.onNodeWithText("Continue").assertIsNotEnabled()
            compose.onNodeWithContentDescription("private.txt").assertDoesNotExist()
        }

        unlock()
        scenario.recreate()
        compose.onNodeWithContentDescription("private.txt").assertIsDisplayed()
        compose.runOnIdle { assertFalse(closed) }

        compose.onNodeWithContentDescription("App colors").performClick()
        compose.onNodeWithText("App colors").assertIsDisplayed()
        reopen()
        compose.runOnIdle { assertTrue(closed) }
        compose.onNode(hasSetTextAction()).performTextInput("partial")
        compose.onNodeWithText("Show").performClick()
        reopen()
        compose.onNodeWithText("Show").assertIsDisplayed()
        unlock()
        compose.onNodeWithText("App colors").assertDoesNotExist()
    }

    @Test
    fun returningFromTheFolderPickerKeepsTheGalleryUnlocked() {
        unlock()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val scenario = compose.activityRule.scenario
        compose.runOnIdle { model.folder() }
        compose.waitUntil(15_000) { scenario.state == Lifecycle.State.CREATED }
        device.pressBack()
        compose.waitUntil(15_000) {
            scenario.state == Lifecycle.State.RESUMED && !model.state.value.preparing
        }
        compose.onNodeWithContentDescription("private.txt").assertIsDisplayed()
        compose.runOnIdle { assertFalse(closed) }
    }
}
