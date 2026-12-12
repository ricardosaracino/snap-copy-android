package cc.snapcopy.app.ui

import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.Window
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

@Composable
internal fun KeepDownloadScreenAwake() {
    // Dialogs have their own window and receive input before the activity does.
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(window, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            keepDownloadScreenAwake(window)
        }
    }
}

internal suspend fun keepDownloadScreenAwake(window: Window): Nothing = coroutineScope {
    val originalBrightness = window.attributes.screenBrightness
    val alreadyKeptAwake = (window.attributes.flags and FLAG_KEEP_SCREEN_ON) != 0
    val originalCallback = checkNotNull(window.callback)
    var dimming: Job? = null
    var touching = false

    fun brightness(value: Float) {
        if (window.attributes.screenBrightness != value) {
            window.attributes = window.attributes.apply { screenBrightness = value }
        }
    }

    fun interacted() {
        dimming?.cancel()
        brightness(originalBrightness)
        if (!touching) dimming = launch {
            delay(30.seconds)
            brightness(BRIGHTNESS_OVERRIDE_OFF)
        }
    }

    val callback = object : Window.Callback by originalCallback {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            touching = when (event.actionMasked) {
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_OUTSIDE -> false
                else -> true
            }
            interacted()
            return originalCallback.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            interacted()
            return originalCallback.dispatchKeyEvent(event)
        }

        override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
            interacted()
            return originalCallback.dispatchGenericMotionEvent(event)
        }

        // Kotlin interface delegation does not forward Java default methods.
        override fun onPointerCaptureChanged(hasCapture: Boolean) = originalCallback.onPointerCaptureChanged(hasCapture)
        override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) =
            originalCallback.onProvideKeyboardShortcuts(data, menu, deviceId)
    }
    try {
        window.callback = callback
        window.addFlags(FLAG_KEEP_SCREEN_ON)
        interacted()
        awaitCancellation()
    } finally {
        dimming?.cancel()
        if (window.callback === callback) window.callback = originalCallback
        brightness(originalBrightness)
        if (!alreadyKeptAwake) window.clearFlags(FLAG_KEEP_SCREEN_ON)
    }
}
