package cc.snapcopy.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.snapcopy.app.data.InvalidSecureData
import cc.snapcopy.app.data.SecureKeys
import cc.snapcopy.app.data.SecureManifest
import cc.snapcopy.app.data.TransferKeyMismatch
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.encodeTransferKey
import cc.snapcopy.app.data.originalSize
import cc.snapcopy.app.ui.OpenSans
import cc.snapcopy.app.ui.SnapCopyTheme
import cc.snapcopy.app.ui.TransferKeyDialog
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class SecureShareDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    // The web client's secure-crypto.spec.ts and manifest.ts use the same fixed v2 vector.
    private val id = "00000000-0000-4000-8000-000000000001"
    private val encryptedName = "CwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLIyUgTT5AzfxUo55ridBc7A3POpsEoIBPjx1QWZ6KW38"
    private fun manifest(wrapped: String) = SecureManifest(JSONObject("""
        {
            "version":2,
            "kdf":{"algorithm":"Argon2id","iterations":2,"memoryMiB":64},
            "salt":"CAgICAgICAgICAgICAgICA",
            "nonce":"CQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJ",
            "wrappedTransferKey":"$wrapped"
        }
    """.trimIndent()))

    @Test
    fun webNamesFilesAndPreviewsAuthenticateInTheirOwnContexts() {
        val manifest = manifest("BWv69VQUnOmGa3ZGn3Uff4O-tWMJ91Xdmk8rA0uPNmN-Y0E72FVupmNeh0yXWHsw")
        val secret = requireNotNull(encodeTransferKey("fixture words for cafe\u0301"))
        val wrong = requireNotNull(encodeTransferKey("wrong key"))
        val failure = runCatching { SecureKeys.open(id, wrong, manifest) }
        assertTrue(failure.exceptionOrNull() is TransferKeyMismatch)
        assertTrue(wrong.all { it == 0.toByte() })

        SecureKeys.open(id, secret, manifest).use { keys ->
            assertTrue(secret.all { it == 0.toByte() })
            assertEquals("résumé 北.txt", keys.filename(encryptedName))
            fun read(bytes: ByteArray, preview: Boolean = false): String {
                val size = originalSize(bytes.size.toLong())
                return keys.stream(bytes.inputStream(), encryptedName, size, preview, TransferRequests())
                    .use { it.readBytes().decodeToString() }
            }

            val decoder = Base64.getDecoder()
            val empty = decoder.decode("B4DBgYzn0WK6OeuQb3UwzEGznEdG42eQr/ikJEaEd+9iNqMKRo2VSCM=")
            val file = decoder.decode(
                "3ihvSNubIOCaudb2rOGvPfByubbNs8H5KnP/G4fzVuGXZDyy7s4lOy48nDIYoTelU9g5CYY4AQ=="
            )
            val preview = decoder.decode(
                "mgF6lL+qympDcdzEoCh5LysEuXif9k1lWT3iRAz9gdHxA+/Mvjy8Aj1eSnKIXCd8GdSDc2jJ21Lq0w=="
            )
            assertEquals("", read(empty))
            assertEquals("Snap Copy file", read(file))
            assertEquals("Snap Copy preview", read(preview, preview = true))
            assertTrue(runCatching { read(preview) }.exceptionOrNull() is InvalidSecureData)
            file[file.lastIndex]++
            assertTrue(runCatching { read(file) }.exceptionOrNull() is InvalidSecureData)
        }
    }

    @Test
    fun fourCharacterKeyFromTheDialogUnlocksAWebTransfer() {
        // A separate libsodium-wrappers-sumo v2 fixture with a four-character key.
        val manifest = manifest("VKDFpVd51YNWZoP5VsDjtFpA4ls3uA9Aqh9hsUfKrGjUV5Gz5xf4ClrepV-9w4eI")
        val file = "CwsLCwsLCwsLCwsLCwsLCwsLCwsLCwsLIWp0nJ98AVKHarl1wYBMMs-M2KCMVanE"
        var submitted: ByteArray? = null
        compose.setContent {
            SnapCopyTheme {
                TransferKeyDialog(
                    KeyPrompt(),
                    onUnlock = { submitted = encodeTransferKey(it) },
                    onCancel = {},
                )
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("asdf")
        compose.onNodeWithText("Continue").performClick().assertIsNotEnabled()
        val secret = compose.runOnIdle { requireNotNull(submitted) }
        SecureKeys.open(id, secret, manifest).use { keys ->
            assertEquals("test.txt", keys.filename(file))
        }
        assertTrue(secret.all { it == 0.toByte() })
    }

    @Test
    fun keyEntryRequiresExplicitSubmissionAndAllowsRetryAndCancel() {
        var submitted = ""
        var cancelled = false
        val prompt = mutableStateOf(KeyPrompt())
        compose.setContent {
            SnapCopyTheme {
                TransferKeyDialog(
                    prompt.value,
                    onUnlock = {
                        submitted = it
                        prompt.value = KeyPrompt(error = "Try again")
                    },
                    onCancel = { cancelled = true },
                )
            }
        }
        compose.onNodeWithText("Secure Copy — Download").assertDoesNotExist()
        compose.onNodeWithText("Generate passphrase").assertDoesNotExist()
        compose.onNodeWithText("Confirm key").assertDoesNotExist()
        compose.onNodeWithText(
            "Enter the key used to encrypt these files to unlock them. " +
                "Your key stays on this device."
        ).assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout ->
            val results = mutableListOf<TextLayoutResult>()
            assertTrue(getLayout(results))
            val layout = results.single()
            assertEquals(OpenSans, layout.layoutInput.style.fontFamily)
            assertFalse(layout.hasVisualOverflow)
        }
        compose.onNodeWithText("Your key stays on this device.").assertDoesNotExist()
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("sample key")
        compose.onNodeWithText("Show").performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Try again").assertExists()
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle {
            assertEquals("sample key", submitted)
            assertTrue(cancelled)
        }
    }
}
