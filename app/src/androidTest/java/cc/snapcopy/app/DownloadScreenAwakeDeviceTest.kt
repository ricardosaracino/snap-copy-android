package cc.snapcopy.app

import android.view.Window
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import cc.snapcopy.app.ui.KeepDownloadScreenAwake
import cc.snapcopy.app.ui.SnapCopyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadScreenAwakeDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun dialogDimsRestoresOnRealInputAndCleansUpAcrossLifecycleChanges() {
        val visible = mutableStateOf(true)
        var taps = 0
        lateinit var window: Window
        var originalBrightness = 0f
        lateinit var originalCallback: Window.Callback
        compose.setContent {
            SnapCopyTheme {
                if (visible.value) Dialog(onDismissRequest = {}) {
                    val dialogWindow = (LocalView.current.parent as DialogWindowProvider).window
                    SideEffect {
                        window = dialogWindow
                    }
                    // Capture the original window before its launched keep-awake effect starts.
                    DisposableEffect(dialogWindow) {
                        originalBrightness = dialogWindow.attributes.screenBrightness
                        originalCallback = requireNotNull(dialogWindow.callback)
                        onDispose {}
                    }
                    KeepDownloadScreenAwake()
                    Text("Download in progress", Modifier
                        .clickable { taps++ }
                        .padding(32.dp))
                }
            }
        }
        compose.onNodeWithText("Download in progress").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue((window.attributes.flags and FLAG_KEEP_SCREEN_ON) != 0)
            assertEquals(originalBrightness, window.attributes.screenBrightness)
        }
        compose.waitUntil(35_000) {
            compose.runOnUiThread { window.attributes.screenBrightness == 0f }
        }

        // Send through the real window; Compose's synthetic input bypasses Window.Callback.
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            .findObject(By.text("Download in progress")).click()
        compose.runOnIdle {
            assertEquals(1, taps)
            assertEquals(originalBrightness, window.attributes.screenBrightness)
        }

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
        compose.runOnUiThread {
            assertEquals(0, window.attributes.flags and FLAG_KEEP_SCREEN_ON)
            assertEquals(originalBrightness, window.attributes.screenBrightness)
            assertSame(originalCallback, window.callback)
        }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.runOnIdle { assertTrue((window.attributes.flags and FLAG_KEEP_SCREEN_ON) != 0) }

        compose.runOnIdle { visible.value = false }
        compose.waitForIdle()
        compose.runOnUiThread {
            assertEquals(0, window.attributes.flags and FLAG_KEEP_SCREEN_ON)
            assertEquals(originalBrightness, window.attributes.screenBrightness)
            assertSame(originalCallback, window.callback)
        }
    }
}
