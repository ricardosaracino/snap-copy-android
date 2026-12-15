package cc.snapcopy.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import cc.snapcopy.app.data.transferId
import cc.snapcopy.app.ui.QrCameraPreview
import cc.snapcopy.app.ui.SnapCopyTheme
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

internal const val SCANNED_TRANSFER_ID = "cc.snapcopy.app.SCANNED_TRANSFER_ID"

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

      SnapCopyTheme {

        var invalidCode by rememberSaveable { mutableStateOf(false) }
        var cameraError by remember { mutableStateOf(false) }

        LaunchedEffect(invalidCode) {

          if (invalidCode) {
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

                val id = codes.firstNotNullOfOrNull(::transferId)

                if (id == null) {
                  invalidCode = true
                } else {
                  setResult(RESULT_OK, Intent().putExtra(SCANNED_TRANSFER_ID, id))
                  finish()
                }
              },
              onError = { cameraError = true },
            )
          }

          Box(Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp)) {

            Surface(
              modifier = Modifier.align(Alignment.TopStart),
              shape = CircleShape,
              color = Color.Black.copy(alpha = .72f),
            ) {

              IconButton(onClick = ::finish) {

                Icon(painterResource(R.drawable.ic_back), "Close scanner", tint = Color.White)
              }
            }

            when {
              !cameraAllowed -> {
                val settings = permissionRequested && !showRationale

                Column(
                  Modifier.align(Alignment.Center),
                  horizontalAlignment = Alignment.CenterHorizontally,
                ) {

                  Text(
                    "Allow camera access to scan Snap Copy QR codes.",
                    color = Color.White,
                    textAlign = TextAlign.Center,
                  )

                  TextButton(
                    onClick = {

                      if (settings) {
                        openCameraSettings()
                      } else {
                        requestCamera()
                      }
                    },
                  ) {

                    Text(
                      if (settings) {
                        "Open settings"
                      } else {
                        "Allow camera"
                      },
                    )
                  }
                }
              }

              cameraError ->
                Column(
                  Modifier.align(Alignment.Center),
                  horizontalAlignment = Alignment.CenterHorizontally,
                ) {

                  Text(
                    "Couldn’t start the camera. Close any other app using it and try again.",
                    color = Color.White,
                    textAlign = TextAlign.Center,
                  )

                  TextButton(onClick = { cameraError = false }) { Text("Try again") }
                }

              else ->
                Surface(
                  modifier = Modifier.align(Alignment.BottomCenter),
                  shape = CircleShape,
                  color = Color.Black.copy(alpha = .78f),
                ) {

                  Text(
                    if (invalidCode) {
                      "That isn’t a Snap Copy QR code"
                    } else {
                      "Point at a Snap Copy QR code"
                    },
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    color = Color.White,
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

  private fun openCameraSettings() {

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

    Toast.makeText(
      this,
      "Allow camera access for Snap Copy in Android settings.",
      Toast.LENGTH_LONG,
    )
      .show()
  }

  private fun requestCamera() {

    permissionRequested = true

    permission.launch(Manifest.permission.CAMERA)
  }
}
