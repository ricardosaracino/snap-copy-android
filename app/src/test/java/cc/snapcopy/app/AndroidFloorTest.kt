package cc.snapcopy.app

import android.graphics.drawable.AdaptiveIconDrawable
import cc.snapcopy.app.data.AndroidStorage
import cc.snapcopy.app.data.Destination
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class AndroidFloorTest {
    @Test fun androidEightInflatesTheLauncherAndRequiresAFolder() = runBlocking {
        val application = RuntimeEnvironment.getApplication()
        val icon = application.resources.getDrawable(R.mipmap.ic_launcher, application.theme)
        assertTrue(icon is AdaptiveIconDrawable)
        val storage = AndroidStorage(application)
        assertNull(storage.current)
        assertFalse(storage.writable(Destination.Downloads))
    }
}
