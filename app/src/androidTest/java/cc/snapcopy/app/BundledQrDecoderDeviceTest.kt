package cc.snapcopy.app

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.snapcopy.app.data.transferLink
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class BundledQrDecoderDeviceTest {
    @Test
    fun bundledDecoderReadsSnapCopyAndUnrelatedQrCodes() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build(),
        ).use { scanner ->
            fun read(name: String): String {
                val image = assets.open("qr/$name.png").use {
                    requireNotNull(BitmapFactory.decodeStream(it))
                }
                return try {
                    val result = Tasks.await(
                        scanner.process(InputImage.fromBitmap(image, 0)),
                        15,
                        TimeUnit.SECONDS
                    )
                    requireNotNull(result.single().rawValue)
                } finally {
                    image.recycle()
                }
            }

            assertEquals("local-scanner-check", transferLink(read("valid"))?.id)
            val unrelated = read("invalid")
            assertEquals("https://example.com/unrelated", unrelated)
            assertNull(transferLink(unrelated))
        }
    }
}
