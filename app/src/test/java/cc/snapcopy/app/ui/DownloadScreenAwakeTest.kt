package cc.snapcopy.app.ui

import android.app.Dialog
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class DownloadScreenAwakeTest {
    private lateinit var window: Window
    private var touches = 0
    private var keys = 0
    private var motions = 0

    @Before
    fun setup() {
        val dialog = object : Dialog(RuntimeEnvironment.getApplication()) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                touches++; return true
            }

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                keys++; return false
            }

            override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
                motions++; return true
            }
        }
        window = requireNotNull(dialog.window)
    }

    private fun touch(action: Int) {
        val event = MotionEvent.obtain(0, 0, action, 10f, 10f, 0)
        try {
            assertTrue(window.callback.dispatchTouchEvent(event))
        } finally {
            event.recycle()
        }
    }

    @Test
    fun dimsAfterIdleAndStaysBrightThroughoutTouchBeforeRestartingTimer() = runTest {
        window.attributes = window.attributes.apply { screenBrightness = .42f }
        val originalCallback = window.callback
        val download = launch { keepDownloadScreenAwake(window) }
        runCurrent()
        assertTrue((window.attributes.flags and FLAG_KEEP_SCREEN_ON) != 0)
        advanceTimeBy(29_999.milliseconds)
        runCurrent()
        assertEquals(.42f, window.attributes.screenBrightness)
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertEquals(0f, window.attributes.screenBrightness)

        touch(MotionEvent.ACTION_DOWN)
        assertEquals(.42f, window.attributes.screenBrightness)
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(.42f, window.attributes.screenBrightness)
        touch(MotionEvent.ACTION_UP)
        assertEquals(2, touches)
        runCurrent()
        advanceTimeBy(29_999.milliseconds)
        runCurrent()
        assertEquals(.42f, window.attributes.screenBrightness)
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertEquals(0f, window.attributes.screenBrightness)

        download.cancelAndJoin()
        assertEquals(.42f, window.attributes.screenBrightness)
        assertEquals(0, window.attributes.flags and FLAG_KEEP_SCREEN_ON)
        assertSame(originalCallback, window.callback)
    }

    @Test
    fun keyAndMouseInputRestoreAutomaticBrightnessAndForwardEvents() = runTest {
        assertEquals(-1f, window.attributes.screenBrightness)
        val download = launch { keepDownloadScreenAwake(window) }
        runCurrent()
        advanceTimeBy(30.seconds)
        runCurrent()
        assertEquals(0f, window.attributes.screenBrightness)

        assertFalse(
            window.callback.dispatchKeyEvent(
                KeyEvent(
                    KeyEvent.ACTION_DOWN,
                    KeyEvent.KEYCODE_DPAD_DOWN
                )
            )
        )
        assertEquals(1, keys)
        assertEquals(-1f, window.attributes.screenBrightness)
        runCurrent()
        advanceTimeBy(30.seconds)
        runCurrent()
        assertEquals(0f, window.attributes.screenBrightness)

        val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_HOVER_MOVE, 10f, 10f, 0)
        try {
            assertTrue(window.callback.dispatchGenericMotionEvent(event))
        } finally {
            event.recycle()
        }
        assertEquals(1, motions)
        assertEquals(-1f, window.attributes.screenBrightness)
        runCurrent()
        download.cancelAndJoin()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(-1f, window.attributes.screenBrightness)
        assertEquals(0, window.attributes.flags and FLAG_KEEP_SCREEN_ON)
    }

    @Test
    fun cleanupPreservesAnExistingKeepAwakeFlagAndCancelsPendingDimming() = runTest {
        window.addFlags(FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = .25f }
        val originalCallback = window.callback
        val download = launch { keepDownloadScreenAwake(window) }
        runCurrent()
        advanceTimeBy(10.seconds)
        download.cancelAndJoin()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(.25f, window.attributes.screenBrightness)
        assertTrue((window.attributes.flags and FLAG_KEEP_SCREEN_ON) != 0)
        assertSame(originalCallback, window.callback)
    }
}
