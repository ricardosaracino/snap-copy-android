package cc.snapcopy.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import cc.snapcopy.app.data.TransferFile
import cc.snapcopy.app.ui.ControlBackdrop
import cc.snapcopy.app.ui.ControlBackground
import cc.snapcopy.app.ui.FloatingControlSurface
import cc.snapcopy.app.ui.GalleryOptions
import cc.snapcopy.app.ui.SnapCopyScreen
import cc.snapcopy.app.ui.SnapCopyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QrScanDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun assertCenteredActions(vararg labels: String): Float {
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val pill = compose.onNodeWithTag("gallery-actions")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(screen.center.x, pill.center.x, 1f)
        val buttons = labels.map {
            compose.onNode(hasText(it) and hasClickAction()).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        assertEquals(pill.center.x, (buttons.first().left + buttons.last().right) / 2f, 1f)
        val spacing = buttons[1].center.x - buttons[0].center.x
        for ((left, right) in buttons.zipWithNext()) {
            assertTrue(left.right <= right.left)
            assertEquals(left.width, right.width, 1f)
            assertEquals(left.center.y, right.center.y, 1f)
            assertEquals(spacing, right.center.x - left.center.x, 1f)
        }
        return pill.width
    }

    @Test
    fun optionsAndMenuShareTheSameTranslucentBackground() {
        val backdrop = mutableStateOf(Color.Black)
        compose.setContent {
            SnapCopyTheme {
                ControlBackdrop(
                    modifier = Modifier.fillMaxSize(),
                    background = { Box(Modifier.fillMaxSize().background(backdrop.value)) },
                ) {
                    GalleryOptions(true, true, onLock = null, onSelect = {})
                }
            }
        }

        fun checkBackground(node: SemanticsNodeInteraction, xFraction: Float) {
            val pixels = node.assertIsDisplayed().captureToImage().toPixelMap()
            val sample = pixels[(pixels.width * xFraction).toInt(), pixels.height / 2]
            val expected = ControlBackground.compositeOver(backdrop.value)
            assertEquals(expected.red, sample.red, .04f)
            assertEquals(expected.green, sample.green, .04f)
            assertEquals(expected.blue, sample.blue, .04f)
        }

        assertTrue(ControlBackground.alpha > 0f && ControlBackground.alpha < 1f)
        val options = compose.onNodeWithContentDescription("Options")
        for (color in listOf(Color.Black, Color.White)) {
            compose.runOnIdle { backdrop.value = color }
            // Sample away from the icon, menu labels and rounded corners.
            checkBackground(options, .2f)
            options.performClick()
            checkBackground(compose.onNode(isPopup()), .95f)
            compose.onNodeWithText("Privacy").performClick()
            compose.onNode(isPopup()).assertDoesNotExist()
            options.assertIsDisplayed()
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 31)
    fun menuAndFloatingControlsBlurTheBackdropWithinTheirBounds() {
        compose.setContent {
            SnapCopyTheme {
                ControlBackdrop(
                    modifier = Modifier.fillMaxSize(),
                    background = {
                        Box(Modifier.fillMaxSize().background(Color.Black).drawBehind {
                            for (x in 0 until size.width.toInt() step 6) {
                                drawRect(Color.White, Offset(x.toFloat(), 0f), Size(3f, size.height))
                            }
                        })
                    },
                ) {
                    GalleryOptions(true, true, onLock = null, onSelect = {})
                    FloatingControlSurface(Modifier.align(Alignment.BottomCenter).testTag("bar")) {
                        Spacer(Modifier.size(144.dp, 48.dp))
                    }
                }
            }
        }

        fun assertBlurred(node: SemanticsNodeInteraction, fraction: Float) {
            val pixels = node.assertIsDisplayed().captureToImage().toPixelMap()
            val x = (pixels.width * fraction).toInt()
            val reds = (x - 3 until x + 3).map { pixels[it, pixels.height / 2].red }
            assertTrue("Stripes visible: $reds", reds.max() - reds.min() < .06f)
        }

        val options = compose.onNodeWithContentDescription("Options")
        assertBlurred(options, .2f)
        assertBlurred(compose.onNodeWithTag("bar"), .5f)
        val anchor = options.fetchSemanticsNode().boundsInRoot
        fun assertSharpBelowButton() {
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            val x = anchor.center.x.toInt()
            val y = (anchor.bottom + anchor.height).toInt()
            val reds = (x - 3 until x + 3).map { pixels[it, y].red }
            assertTrue("Blur outside the open menu: $reds", reds.max() - reds.min() > .9f)
        }
        assertSharpBelowButton()
        options.performClick()
        assertBlurred(compose.onNode(isPopup()), .95f)
        compose.onNodeWithText("Privacy").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        assertSharpBelowButton()
    }

    @Test
    fun scanAndDeduplicateAreAvailableBeforeAndDuringTransfers() {
        val gallery = mutableStateOf(GalleryState())
        val busy = mutableStateOf(false)
        var scans = 0
        var cleanups = 0
        compose.setContent {
            SnapCopyTheme {
                SnapCopyScreen(
                    state = gallery.value,
                    onBack = {}, onToggle = {}, onDownload = {}, onOption = {},
                    onDeduplicate = { cleanups++ },
                    onScan = { scans++ },
                    onCancel = {}, onRetryList = {}, onFailure = {},
                    scanBusy = busy.value,
                ) {}
            }
        }
        val cover = compose.onNodeWithTag("brand-cover", useUnmergedTree = true)
        cover.assertIsDisplayed()
        val instructions = compose.onNodeWithText("Scan a Snap Copy QR code to open a transfer.")
        instructions.assertIsDisplayed()
        assertTrue(instructions.fetchSemanticsNode().boundsInRoot.top > cover.fetchSemanticsNode().boundsInRoot.bottom)
        compose.onNodeWithContentDescription("Snap Copy").assertIsDisplayed()
        compose.onNodeWithText("Snap Copy").assertDoesNotExist()
        val compactWidth = assertCenteredActions("Dedup", "Scan")
        val cleanup = compose.onNodeWithText("Dedup")
        val buttonWidth = cleanup.fetchSemanticsNode().boundsInRoot.width
        cleanup.assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, cleanups) }

        compose.onNodeWithText("Scan").assertIsDisplayed().performClick()
        compose.runOnIdle {
            gallery.value = GalleryState(id = "error", listError = "Couldn’t load this transfer.")
        }
        compose.onNodeWithText("Scan").assertIsDisplayed().performClick()
        compose.runOnIdle { gallery.value = GalleryState(id = "empty") }
        compose.onNodeWithText("Scan").assertIsDisplayed().performClick()
        compose.onNode(hasText("Download") and hasClickAction()).assertDoesNotExist()
        compose.runOnIdle {
            gallery.value = GalleryState(
                id = "files",
                files = listOf(TransferFile("a", "a.txt", 1, null)),
                selected = setOf("a")
            )
        }
        compose.onNodeWithText("Folder").assertDoesNotExist()
        val standardWidth = assertCenteredActions("Dedup", "Scan", "Download")
        assertEquals(buttonWidth, standardWidth - compactWidth, 1f)
        compose.runOnIdle { gallery.value = gallery.value.copy(secure = true) }
        val lock = compose.onNodeWithContentDescription("Lock").assertIsDisplayed()
        val secureWidth = assertCenteredActions("Dedup", "Scan", "Download")
        assertEquals(standardWidth, secureWidth, 1f)
        compose.onNodeWithText("Burn").assertDoesNotExist()
        compose.runOnIdle {
            gallery.value = gallery.value.copy(results = mapOf("a" to SaveResult.Failed("Offline")))
        }
        assertEquals(secureWidth, assertCenteredActions("Dedup", "Scan", "Retry failed"), 1f)
        val back = compose.onNodeWithContentDescription("Back").assertIsEnabled()
        val options = compose.onNodeWithContentDescription("Options").assertIsEnabled()
        compose.onNodeWithText("Scan").performClick()
        compose.runOnIdle { busy.value = true }
        compose.onNodeWithText("Scan").assertIsNotEnabled()
        back.assertIsNotEnabled()
        lock.assertIsNotEnabled()
        options.assertIsNotEnabled()
        cleanup.assertIsNotEnabled()
        compose.runOnIdle { busy.value = false }
        back.assertIsEnabled()
        lock.assertIsEnabled()
        options.assertIsEnabled()
        compose.runOnIdle {
            gallery.value = gallery.value.copy(preparing = true)
        }
        compose.onNodeWithText("Scan").assertIsNotEnabled()
        cleanup.assertIsNotEnabled()
        assertEquals(4, scans)
        compose.runOnIdle { gallery.value = GalleryState() }
        assertEquals(compactWidth, assertCenteredActions("Dedup", "Scan"), 1f)
    }

}
