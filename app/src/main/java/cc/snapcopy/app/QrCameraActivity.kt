package cc.snapcopy.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import cc.snapcopy.app.data.transferLink
import cc.snapcopy.app.ui.FloatingControlSurface
import cc.snapcopy.app.ui.HeaderBackButton
import cc.snapcopy.app.ui.QrCameraPreview
import cc.snapcopy.app.ui.SnapCopyTheme
import cc.snapcopy.app.ui.rememberToast
import cc.snapcopy.app.ui.useSystemColors
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

internal const val SCANNED_LINK = "cc.snapcopy.app.SCANNED_LINK"

class QrCameraActivity : ComponentActivity() {

  private var cameraAllowed by mutableStateOf(false)

  private var permissionRequested by mutableStateOf(false)

  private var showRationale by mutableStateOf(false)

  private val permission =
    registerForActivityResult(RequestPermission()) {

      updateCameraPermission()
    }

  override fun onCreate(savedInstanceState: Bundle?) {

    super.onCreate(savedInstanceState)

    enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))

    updateCameraPermission()

    permissionRequested = savedInstanceState?.getBoolean("permissionRequested") == true

    setContent {

      SnapCopyTheme(useSystemColors) {

        val showToast = rememberToast()
        var invalidCode by remember { mutableStateOf(false) }
        var cameraError by remember { mutableStateOf(false) }

        LaunchedEffect(invalidCode) {

          if (invalidCode) {
            showToast("That isn’t a Snap Copy QR code")
            // The camera can report the same code on every frame.
            delay(2_500.milliseconds)
            invalidCode = false
          }
        }

        LaunchedEffect(Unit) {

          if (!cameraAllowed && !permissionRequested && !showRationale) {
            requestCamera()
          }
        }

        Box(Modifier
          .fillMaxSize()
          .background(Color.Black)) {

          if (cameraAllowed && !cameraError) {
            QrCameraPreview(
              onCodes = codes@{ codes ->

                if (isFinishing) {
                  return@codes
                }

                val link = codes.firstOrNull { transferLink(it) != null }

                if (link == null) {
                  invalidCode = true
                } else {
                  setResult(RESULT_OK, Intent().putExtra(SCANNED_LINK, link))
                  finish()
                }
              },
              onError = { cameraError = true },
            )
          }

          HeaderBackButton(onClick = ::finish, contentDescription = "Close scanner")

          Box(Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp)) {
            if (!cameraAllowed || cameraError) {
              val settings = permissionRequested && !showRationale
              Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = MaterialTheme.shapes.large,
              ) {
                Column(
                  Modifier.padding(24.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                  Text(
                    if (!cameraAllowed) {
                      "Allow camera access to scan Snap Copy QR codes."
                    } else {
                      "Couldn’t start the camera. Close any other app using it and try again."
                    },
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                  )
                  when {
                    cameraAllowed -> TextButton(onClick = { cameraError = false }) {
                      Text("Try again")
                    }
                    settings -> TextButton(onClick = { openCameraSettings(showToast) }) {
                      Text("Open settings")
                    }
                    else -> TextButton(onClick = ::requestCamera) { Text("Allow camera") }
                  }
                }
              }
            } else {
              FloatingControlSurface(Modifier.align(Alignment.BottomCenter)) {

                Text(
                  "Point at a Snap Copy QR code",
                  Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                  color = MaterialTheme.colorScheme.primary,
                  textAlign = TextAlign.Center,
                )
              }
            }
          }
        }
      }
    }
  }

  override fun onResume() {

    super.onResume()

    updateCameraPermission()
  }

  private fun updateCameraPermission() {

    cameraAllowed =
      checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    showRationale = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
  }

  override fun onSaveInstanceState(outState: Bundle) {

    outState.putBoolean("permissionRequested", permissionRequested)

    super.onSaveInstanceState(outState)
  }

  private fun openCameraSettings(showToast: (String) -> Unit) {

    try {

      startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()),
      )

      return

    } catch (_: ActivityNotFoundException) {
      // Some devices have no app settings activity.
    } catch (_: SecurityException) {
      // Settings access may be restricted on managed devices.
    }

    showToast("Allow camera access for Snap Copy in Android settings.")
  }

  private fun requestCamera() {

    permissionRequested = true

    permission.launch(Manifest.permission.CAMERA)
  }
}
