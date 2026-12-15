package cc.snapcopy.app

import android.graphics.drawable.AdaptiveIconDrawable
import cc.snapcopy.app.data.AndroidStorage
import cc.snapcopy.app.data.Destination
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class AndroidFloorTest {
    @Test
    fun androidEightInflatesTheLauncherAndRequiresAFolder() = runBlocking {
        val application = RuntimeEnvironment.getApplication()
        for (icon in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            assertTrue(application.getDrawable(icon) is AdaptiveIconDrawable)
        }
        val storage = AndroidStorage(application)
        assertNull(storage.current)
        assertFalse(storage.writable(Destination.Downloads))
    }
}
