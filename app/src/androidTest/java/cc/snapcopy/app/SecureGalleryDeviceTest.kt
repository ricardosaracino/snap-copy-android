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
import cc.snapcopy.app.ui.clearGalleryOnOpen
import cc.snapcopy.app.ui.useSystemColors
import org.junit.After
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
    private var fileUuid = "2db4392c-8179-4b11-81ef-b0acca157641"

    private var originalPrivacy = true

    @After
    fun resetPrivacy() {
        compose.activity.applicationContext.clearGalleryOnOpen = originalPrivacy
    }

    @Before
    fun useLocalTransfer() {
        val context = compose.activity.applicationContext
        originalPrivacy = context.clearGalleryOnOpen
        context.clearGalleryOnOpen = true
        val storage = AndroidStorage(context)
        val api = StandardApi(storage)
        fun session() = object : SecureTransfers, Transfers by api {
            override val deadline = Instant.now().plusSeconds(3600)
            override suspend fun unlock(secret: ByteArray, requests: TransferRequests) = Unit
            override suspend fun list(id: String, requests: TransferRequests) =
                listOf(TransferFile(fileUuid, "private.txt", 1, null))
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
    fun openingThemeFromOptionsDoesNotLockASecureGallery() {
        val context = compose.activity.applicationContext
        val original = context.useSystemColors
        try {
            val options = compose.onNodeWithContentDescription("Options")
            val position = options.fetchSemanticsNode().boundsInRoot.center
            val lock = compose.onNodeWithContentDescription("Lock")
            lock.assertDoesNotExist()
            unlock()
            assertEquals(position, options.fetchSemanticsNode().boundsInRoot.center)
            val file = compose.onNodeWithContentDescription("private.txt")
            file.assertIsDisplayed().performClick().assertIsOff()

            options.performTouchInput { click() }
            compose.onNodeWithText("Theme").assertIsDisplayed().performClick()
            compose.onNodeWithText("Cancel").performClick()
            compose.onRoot().performTouchInput { click(position) }
            compose.onNodeWithText("Unlock files").assertDoesNotExist()
            compose.onNodeWithText("Theme").assertIsDisplayed().performClick()
            val option = if (original) "Snap Copy" else "System"
            compose.onNode(hasText(option) and hasAnyAncestor(isDialog())).performClick()
            compose.onNodeWithText("Continue").performClick()
            compose.onNodeWithText("Unlock files").assertDoesNotExist()
            file.assertIsDisplayed().assertIsOff()
            compose.runOnIdle {
                assertFalse(closed)
                assertEquals(!original, context.useSystemColors)
            }

            val menu = options.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val button = lock.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(menu.size, button.size)
            assertEquals(menu.left, button.right, 1f)
            assertEquals(menu.center.y, button.center.y, 1f)
            lock.performTouchInput { click() }
            compose.onNodeWithText("Unlock files").assertIsDisplayed()
            lock.assertDoesNotExist()
            compose.runOnIdle { assertTrue(closed) }
        } finally {
            context.useSystemColors = original
        }
    }

    @Test
    fun secureSelectionSurvivesRotationAndResetsOnlyForANewUuid() {
        unlock()
        compose.onNodeWithContentDescription("private.txt").performClick().assertIsOff()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("private.txt").assertIsOff()
        compose.runOnIdle {
            assertFalse(closed)
            fileUuid = "2db4392c-8179-4b11-81ef-b0acca157642"
            model.reload()
        }
        compose.runOnIdle { assertEquals(setOf(fileUuid), model.state.value.selected) }
        compose.onNodeWithContentDescription("Lock").performClick()
        compose.onNodeWithContentDescription("private.txt").assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(closed)
            assertTrue(model.state.value.files.isEmpty())
        }
    }

    @Test
    fun privateReopenStartsAtHomeAndANewSecureLinkRequiresAKey() {
        unlock()
        val scenario = compose.activityRule.scenario
        scenario.recreate()
        compose.onNodeWithContentDescription("private.txt").assertIsDisplayed()
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithContentDescription("private.txt").assertDoesNotExist()
        compose.onNodeWithText("Unlock files").assertDoesNotExist()
        compose.onNodeWithText("Scan a Snap Copy QR code to open a transfer.").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(closed)
            assertEquals(GalleryState(), model.state.value)
            model.open(TransferLink("share", secure = true))
        }
        compose.onNodeWithText("Unlock files").assertIsDisplayed()
        compose.onNodeWithText("Continue").assertIsNotEnabled()
    }

    @Test
    fun reopeningLocksTheGalleryAndClearsUnsubmittedKeysButRotationKeepsTheSession() {
        compose.activity.applicationContext.clearGalleryOnOpen = false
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

        compose.onNodeWithContentDescription("Options").performClick()
        compose.onNodeWithText("Theme").assertIsDisplayed().performClick()
        reopen()
        compose.runOnIdle { assertTrue(closed) }
        compose.onNode(hasSetTextAction()).performTextInput("partial")
        compose.onNodeWithText("Show").performClick()
        reopen()
        compose.onNodeWithText("Show").assertIsDisplayed()
        unlock()
        compose.onNodeWithText("Theme").assertDoesNotExist()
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
