package cc.snapcopy.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import cc.snapcopy.app.data.AndroidDuplicateStorage
import cc.snapcopy.app.data.AndroidStorage
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.SavedFile
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.cleanupLocation
import cc.snapcopy.app.data.folderDisplayName
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AndroidDuplicateStorageTest {
    private val context = RuntimeEnvironment.getApplication()
    private val storage = AndroidDuplicateStorage(context.contentResolver, context.packageName)

    private fun provide(
        authority: String,
        rows: (Uri, Array<out String>, String?, Array<out String>?) -> MatrixCursor,
    ) {
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ) = rows(uri, requireNotNull(projection), selection, selectionArgs)

            override fun insert(uri: Uri, values: ContentValues?) = error("Unexpected insert")
            override fun update(
                uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?,
            ): Int = error("Unexpected update")
            override fun delete(
                uri: Uri, selection: String?, selectionArgs: Array<out String>?,
            ): Int = error("Unexpected delete")
            override fun getType(uri: Uri): String? = null
        }
        provider.attachInfo(context, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    @Test
    fun downloadsQueriesOnlyOwnedCompletedFilesAtTheExactDestination() = runBlocking {
        val root = DocumentsContract.buildTreeDocumentUri(
            "com.android.externalstorage.documents", "primary:Download",
        )
        assertEquals(Destination.DownloadRoot, Destination.Folder(root.toString()).cleanupLocation())
        val paths = mutableListOf<String>()
        provide(MediaStore.AUTHORITY) { uri, columns, selection, args ->
            assertEquals(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), uri)
            assertTrue(requireNotNull(selection).contains("relative_path = ?"))
            assertTrue(selection.contains("owner_package_name = ?"))
            assertTrue(selection.contains("is_pending = 0"))
            assertEquals(context.packageName, requireNotNull(args)[1])
            paths.add(args[0])
            MatrixCursor(columns).apply { addRow(arrayOf<Any>(42L, "test.txt", 2L, 5L)) }
        }
        assertEquals(1, storage.list(Destination.Downloads).size)
        assertEquals(1, storage.list(Destination.DownloadRoot).size)
        assertEquals(listOf("Download/Snap Copy/", "Download/"), paths)
    }

    @Test
    fun saveFolderUsesNamedColumnsAndRejectsIncompleteListings() {
        val tree = DocumentsContract.buildTreeDocumentUri("test.save", "root")
        val folder = Destination.Folder(tree.toString())
        val saves = AndroidStorage(context)
        var missing = false
        provide("test.save") { _, columns, _, _ ->
            val column = columns.single()
            if (missing) {
                MatrixCursor(arrayOf("extra")).apply { addRow(arrayOf("wrong")) }
            } else {
                val value: Any = when (column) {
                    Document.COLUMN_FLAGS -> Document.FLAG_DIR_SUPPORTS_CREATE
                    Document.COLUMN_DISPLAY_NAME -> "My photos"
                    else -> error("Unexpected column $column")
                }
                MatrixCursor(arrayOf("extra", column)).apply { addRow(arrayOf(0, value)) }
            }
        }

        runBlocking {
            assertEquals("My photos", context.contentResolver.folderDisplayName(tree))
            assertEquals(folder, saves.remember(folder.uri))
            assertTrue(saves.writable(folder))
            missing = true
            assertFalse(saves.writable(folder))
            assertNull(context.contentResolver.folderDisplayName(tree))
        }
        assertThrows(IOException::class.java) {
            saves.write(folder, "a.jpg", byteArrayOf(1).inputStream(), 1L, TransferRequests()) {}
        }
    }

    @Test
    fun documentColumnsMayBeReorderedButMissingMetadataStopsCleanup() {
        val tree = DocumentsContract.buildTreeDocumentUri("test.columns", "root")
        val folder = Destination.Folder(tree.toString())
        var missing = false
        provide("test.columns") { _, columns, _, _ ->
            if (missing) {
                MatrixCursor(columns.dropLast(1).toTypedArray())
            } else {
                MatrixCursor((columns.reversed() + "extra").toTypedArray()).apply {
                    addRow(arrayOf<Any>(Document.FLAG_SUPPORTS_DELETE, "text/plain", 7L, 13L, "a", "id", 9))
                }
            }
        }
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, "id")
        val file = runBlocking { storage.list(folder).single() }
        assertEquals(SavedFile(uri.toString(), "a", 13, 7), file)
        missing = true
        assertThrows(IOException::class.java) { runBlocking { storage.list(folder) } }
    }

    @Test
    fun aDocumentTreeOnlyListsDirectFilesAndRespectsProviderFlags() = runBlocking {
        val tree = DocumentsContract.buildTreeDocumentUri("test.folder", "root")
        val allowed = Document.FLAG_SUPPORTS_DELETE
        provide("test.folder") { uri, columns, _, _ ->
            assertEquals(DocumentsContract.buildChildDocumentsUriUsingTree(tree, "root"), uri)
            MatrixCursor(columns).apply {
                addRow(arrayOf<Any>("sub", "sub", 0L, 1L, Document.MIME_TYPE_DIR, allowed))
                addRow(arrayOf<Any>("file", "file", 1L, 1L, "text/plain", allowed))
                addRow(arrayOf<Any>("read", "read", 1L, 1L, "text/plain", 0))
                addRow(arrayOf<Any>("tmp", "tmp", 1L, 1L, "text/plain", allowed or Document.FLAG_PARTIAL))
            }
        }
        val files = storage.list(Destination.Folder(tree.toString()))
        assertEquals(listOf("file", "read", "tmp"), files.map(SavedFile::name))
        assertTrue(files[0].canDelete)
        assertFalse(files[1].canDelete)
        assertFalse(files[2].canDelete)
    }
}
