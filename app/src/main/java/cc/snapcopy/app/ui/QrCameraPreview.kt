package cc.snapcopy.app.ui

import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

@Composable
internal fun QrCameraPreview(onCodes: (List<String>) -> Unit, onError: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latestCodes by rememberUpdatedState(onCodes)
    val latestError by rememberUpdatedState(onError)
    val controller = remember(context) {
        try {
            LifecycleCameraController(context)
        } catch (error: RuntimeException) {
            Log.w("SnapCopyCamera", "Could not initialize camera", error)
            null
        }
    }
    if (controller == null) {
        LaunchedEffect(Unit) { latestError() }
        return
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            PreviewView(it).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                this.controller = controller
            }
        },
        onRelease = { it.controller = null },
    )
    DisposableEffect(controller, owner) {
        val executor = ContextCompat.getMainExecutor(context)
        var scanner: BarcodeScanner? = null
        var disposed = false
        var cameraState: LiveData<CameraState>? = null
        val observer = Observer<CameraState> { state ->
            state.error?.let {
                Log.w("SnapCopyCamera", "Camera error code: ${it.code}", it.cause)
                latestError()
            }
        }
        val initialized = controller.initializationFuture
        initialized.addListener(
            {
                if (!disposed) {
                    try {
                        initialized.get()
                        val decoder = BarcodeScanning.getClient(
                            BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build(),
                        ).also { scanner = it }
                        controller.cameraSelector = if (controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                            CameraSelector.DEFAULT_BACK_CAMERA
                        } else CameraSelector.DEFAULT_FRONT_CAMERA
                        controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
                        controller.setImageAnalysisAnalyzer(
                            Dispatchers.Default.asExecutor(),
                            MlKitAnalyzer(listOf(decoder), ImageAnalysis.COORDINATE_SYSTEM_ORIGINAL, executor) { result ->
                                if (!disposed) {
                                    val failure = result.getThrowable(decoder)
                                    if (failure != null) {
                                        Log.w("SnapCopyCamera", "QR decoder failed", failure)
                                        latestError()
                                    } else {
                                        val codes = result.getValue(decoder)
                                        if (!codes.isNullOrEmpty()) latestCodes(codes.map { it.rawValue.orEmpty() })
                                    }
                                }
                            },
                        )
                        controller.bindToLifecycle(owner)
                        cameraState = controller.cameraInfo?.cameraState
                        cameraState?.observe(owner, observer)
                    } catch (error: Exception) {
                        Log.w("SnapCopyCamera", "Could not start camera", error)
                        latestError()
                    }
                }
            },
            executor,
        )
        onDispose {
            disposed = true
            cameraState?.removeObserver(observer)
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            scanner?.close()
        }
    }
}
