package cc.snapcopy.app

import android.graphics.Color
import android.widget.Toast
import cc.snapcopy.app.ui.clearGalleryOnOpen
import cc.snapcopy.app.ui.showToast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GalleryPreferencesTest {
    @Test
    fun clearingIsTheDefaultAndResumingRequiresAnExplicitChoice() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(context.clearGalleryOnOpen)
        context.clearGalleryOnOpen = false
        assertFalse(context.applicationContext.clearGalleryOnOpen)
    }

    @Test
    fun feedbackUsesAShortNativeToast() {
        val context = RuntimeEnvironment.getApplication()
        showToast(context, "Files refreshed", Color.MAGENTA)
        assertEquals("Files refreshed", ShadowToast.getTextOfLatestToast())
        assertEquals(Toast.LENGTH_SHORT, ShadowToast.getLatestToast().duration)
    }
}
