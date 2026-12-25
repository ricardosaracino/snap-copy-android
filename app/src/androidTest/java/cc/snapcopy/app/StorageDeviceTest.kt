package cc.snapcopy.app

import android.content.ContentUris
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import cc.snapcopy.app.data.AndroidStorage
import cc.snapcopy.app.data.DeleteOrder
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.folderDisplayName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class StorageDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val testId = "SnapCopyTest-" + UUID.randomUUID()
    private val isolated = object : ContextWrapper(context) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            super.getSharedPreferences("$testId-$name", mode)
    }

    @Test
    fun mediaStoreCommitsOriginalsAndCleansIncompleteFiles() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val storage = AndroidStorage(isolated)
        val destination = requireNotNull(storage.current)
        assertEquals(Destination.Downloads, destination)
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun outputs(): Map<String, Uri> {
            val query = android.os.Bundle().apply {
                putString(
                    android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
                    "_display_name LIKE ?"
                )
                putStringArray(
                    android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                    arrayOf("$testId%")
                )
                if (Build.VERSION.SDK_INT >= 30) putInt(
                    MediaStore.QUERY_ARG_MATCH_PENDING,
                    MediaStore.MATCH_INCLUDE
                )
            }
            return resolver.query(collection, arrayOf("_id", "_display_name"), query, null)!!
                .use { c ->
                    buildMap {
                        while (c.moveToNext()) put(
                            c.getString(1),
                            ContentUris.withAppendedId(collection, c.getLong(0))
                        )
                    }
                }
        }
        try {
            val name = "$testId-é.bin"
            storage.write(
                destination,
                name,
                byteArrayOf(0, 1, -1).inputStream(),
                3,
                TransferRequests()
            ) {}
            storage.write(
                Destination.Downloads,
                name,
                ByteArray(0).inputStream(),
                0,
                TransferRequests()
            ) {}
            assertEquals(2, outputs().size)
            for (uri in outputs().values) {
                resolver.query(uri, arrayOf(MediaStore.Downloads.RELATIVE_PATH), null, null, null)!!.use {
                    assertTrue(it.moveToFirst())
                    assertEquals("Download/", it.getString(0))
                }
            }
            val contents = outputs().values.map {
                resolver.openInputStream(it)!!.use(InputStream::readBytes).toList()
            }
            assertTrue(contents.contains(listOf(0, 1, -1)))
            assertTrue(contents.contains(emptyList()))
            val cancelled = TransferRequests()
            try {
                storage.write(
                    Destination.Downloads,
                    "$testId-cancelled",
                    ByteArray(100).inputStream(),
                    100,
                    cancelled
                ) { n ->
                    if (n > 0) cancelled.cancel()
                }
                fail("Cancellation must interrupt the write")
            } catch (_: CancellationException) {
            }
            try {
                storage.write(
                    Destination.Downloads,
                    "$testId-short",
                    byteArrayOf(1).inputStream(),
                    22,
                    TransferRequests()
                ) {}
                fail("A short response must fail")
            } catch (_: IOException) {
            }
            try {
                storage.write(
                    Destination.Downloads,
                    "$testId-long",
                    ByteArray(8).inputStream(),
                    2,
                    TransferRequests()
                ) {}
                fail("An oversized response must fail")
            } catch (_: IOException) {
            }
            assertEquals(2, outputs().size)
        } finally {
            outputs().values.forEach { resolver.delete(it, null, null) }
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(
                command
            )
        )
            .bufferedReader().use { it.readText() }

    @Test
    fun systemPickerGrantPersistsAndRevocationIsDetected() = runBlocking {
        // Isolate this test's preference and files from the user's chosen directory.
        val storage = AndroidStorage(isolated)
        val path = "/sdcard/Download/$testId"
        shell("mkdir -p $path")
        val authority = "com.android.externalstorage.documents"
        val docId = "primary:Download/$testId"
        val received = CompletableFuture<Uri?>()
        var grant: Uri? = null
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val launcher = activity.activityResultRegistry.register(
                        testId,
                        OpenDocumentTree()
                    ) { received.complete(it) }
                    launcher.launch(DocumentsContract.buildDocumentUri(authority, docId))
                }
                val device = UiDevice.getInstance(instrumentation)
                assertTrue(
                    "The picker should open the disposable folder",
                    device.wait(Until.hasObject(By.text(testId)), 15_000)
                )
                val select =
                    device.findObject(By.res(Pattern.compile(".*:id/(action_menu_select|button_select)")))
                        ?: device.findObject(By.text(Pattern.compile("(?i)use this folder|select|select folder|use folder")))
                requireNotNull(select) { "Folder picker selection action missing" }.click()
                val deadline = android.os.SystemClock.elapsedRealtime() + 12_000
                while (!received.isDone && (android.os.SystemClock.elapsedRealtime() < deadline)) {
                    val allow = device.wait(Until.findObject(By.res("android", "button1")), 350)
                        ?: device.findObject(By.text(Pattern.compile("(?i)allow|grant access")))
                    try {
                        allow?.click()
                    } catch (_: StaleObjectException) {
                        // Some pickers finish as their confirmation button disappears.
                    }
                }
                val uri = requireNotNull(received[1, TimeUnit.SECONDS])
                assertEquals(docId, DocumentsContract.getTreeDocumentId(uri))
                grant = uri
                val dest = storage.remember(uri.toString())
                assertEquals(dest, AndroidStorage(isolated).current)
                assertEquals(testId, resolver.folderDisplayName(uri))
                assertTrue(storage.writable(dest))
                val batch = TransferRequests()
                repeat(2) { index ->
                    storage.write(
                        dest,
                        "é.txt",
                        byteArrayOf(index.toByte()).inputStream(),
                        1,
                        batch
                    ) {}
                }
                storage.write(dest, "é.txt", byteArrayOf(2).inputStream(), 1, TransferRequests()) {}
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, docId)
                val saved = resolver.query(
                    children,
                    arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID),
                    null,
                    null,
                    null,
                )!!.use { cursor ->
                    buildMap<String, Int> {
                        while (cursor.moveToNext()) {
                            val file = DocumentsContract.buildDocumentUriUsingTree(
                                uri,
                                cursor.getString(1)
                            )
                            put(
                                cursor.getString(0),
                                resolver.openInputStream(file)!!.use { it.read() })
                        }
                    }
                }
                assertEquals(mapOf("é.txt" to 0, "é (1).txt" to 1, "é (2).txt" to 2), saved)
                // A new scan should include files copied outside the app into this granted folder.
                val cleanup = storage.deduplicator
                assertEquals(0, cleanup.scan(dest, DeleteOrder.NEWEST_FIRST) { _, _ -> }.count)
                shell("cp $path/é.txt $path/manual.txt")
                assertTrue(shell("ls $path").lines().contains("manual.txt"))
                val plan = cleanup.scan(dest, DeleteOrder.NEWEST_FIRST) { _, _ -> }
                assertEquals(1, plan.count)
                assertEquals(1, cleanup.delete(plan) { _, _ -> })
                assertEquals(0, cleanup.scan(dest, DeleteOrder.NEWEST_FIRST) { _, _ -> }.count)
                resolver.releasePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                grant = null
                assertFalse(storage.writable(dest))
            }
        } finally {
            try {
                grant?.let {
                    resolver.releasePersistableUriPermission(
                        it,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
            } catch (_: SecurityException) {
                // The device can revoke the grant before the test finishes.
            }
            // UiAutomation passes quotes literally. Let find handle the names with spaces.
            shell("find $path -maxdepth 1 -type f -name *.txt -delete")
            shell("rmdir $path")
            context.deleteSharedPreferences("$testId-destination")
        }
    }
}
