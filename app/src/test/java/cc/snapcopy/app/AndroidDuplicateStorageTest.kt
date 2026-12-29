package cc.snapcopy.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import cc.snapcopy.app.data.AndroidDuplicateStorage
import cc.snapcopy.app.data.AndroidStorage
import cc.snapcopy.app.data.CleanupAccess
import cc.snapcopy.app.data.Deduplicator
import cc.snapcopy.app.data.DeleteOrder
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.SavedFile
import cc.snapcopy.app.data.TransferRequests
import cc.snapcopy.app.data.downloadsPickerStart
import cc.snapcopy.app.data.folderDisplayName
import cc.snapcopy.app.data.uploadFile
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.StorageVolumeBuilder
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AndroidDuplicateStorageTest {
    private val context = RuntimeEnvironment.getApplication()
    private val storage = AndroidDuplicateStorage(context)

    @Test
    fun uploadPickerAcceptsReorderedMetadataAndUnknownLengthsWithoutOpeningFiles() {
        provide("picked") { _, _, _, _ ->
            MatrixCursor(arrayOf(Document.COLUMN_SIZE, Document.COLUMN_DISPLAY_NAME)).apply {
                addRow(arrayOf(null, "../résumé.txt"))
            }
        }
        val file = context.contentResolver.uploadFile(Uri.parse("content://picked/1")).file
        assertEquals("résumé.txt", file.filename)
        assertNull(file.size)
        assertNull(file.thumbnailUrl)
        assertThrows(IllegalArgumentException::class.java) {
            context.contentResolver.uploadFile(Uri.parse("file:///private.txt"))
        }
    }

    @Implements(Environment::class)
    class DownloadsEnvironment : ShadowEnvironment() {
        companion object {
            var granted = false

            @JvmStatic
            @Implementation
            fun isExternalStorageManager() = granted
        }
    }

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
    @Config(shadows = [DownloadsEnvironment::class])
    fun downloadsIncludesUnindexedFilesFromOtherAppsAndRechecksAccess() {
        val root = Destination.Downloads
        val access = AndroidStorage(context)
        val volume = StorageVolumeBuilder(
            "primary", context.cacheDir, "Internal", Process.myUserHandle(), Environment.MEDIA_MOUNTED,
        ).setIsPrimary(true).build()
        shadowOf(context.getSystemService(StorageManager::class.java)).addStorageVolume(volume)
        val folder = File(context.cacheDir, "Download").apply { mkdirs() }
        val keep = File(folder, "image.jpg").apply { writeText("same") }
        val copy = File(folder, "image (1).jpg").apply { writeText("same") }
        keep.setLastModified(1_700_000_000_000L)
        val other = File(folder, "other.bin").apply { writeText("diff") }
        File(folder, ".pending-1-photo.jpg").writeText("same")
        File(folder, ".trashed-1-photo.jpg").writeText("same")
        val child = File(folder, "child").apply { mkdirs() }
        File(child, "nested.jpg").writeText("same")

        DownloadsEnvironment.granted = false
        assertTrue(runBlocking { access.writable(root) })
        assertEquals(CleanupAccess.ALL_FILES, access.requiredCleanupAccess(root))
        assertThrows(SecurityException::class.java) { runBlocking { storage.list(root) } }
        DownloadsEnvironment.granted = true
        assertNull(access.requiredCleanupAccess(root))
        val listed = runBlocking { storage.list(root) }
        assertEquals(setOf(keep.name, copy.name, other.name), listed.map { it.name }.toSet())
        storage.open(listed.single { it.name == keep.name }).use {
            assertEquals("same", it.reader().readText())
        }
        val cleanup = Deduplicator(storage)
        val plan = runBlocking { cleanup.scan(root, DeleteOrder.NEWEST_FIRST) { _, _ -> } }
        assertEquals(1, plan.count)
        assertEquals(copy.name, plan.duplicates.single().remove.name)
        DownloadsEnvironment.granted = false
        assertThrows(SecurityException::class.java) {
            runBlocking { cleanup.delete(plan) { _, _ -> } }
        }
        assertTrue(copy.exists())
        DownloadsEnvironment.granted = true
        assertEquals(1, runBlocking { cleanup.delete(plan) { _, _ -> } })
        assertFalse(copy.exists())
        assertTrue(keep.exists() && other.exists() && File(child, "nested.jpg").exists())
    }

    @Test
    fun downloadsIsTheDefaultAndOnlyAcceptsTheExactFolderGrant() {
        val access = AndroidStorage(context)
        val folder = Destination.Downloads
        val start = downloadsPickerStart()
        assertEquals(folder, access.current)
        assertEquals("primary:Download", DocumentsContract.getDocumentId(start))
        val wrong = DocumentsContract.buildTreeDocumentUri(
            start.authority!!, "primary:Download/Snap Copy",
        )
        assertThrows(IOException::class.java) {
            runBlocking { access.grantCleanupFolder(folder, wrong.toString()) }
        }
        val tree = DocumentsContract.buildTreeDocumentUri(start.authority!!, "primary:Download")
        runBlocking { access.grantCleanupFolder(folder, tree.toString()) }
        assertEquals(folder, access.current)
        val grantedFolder = Destination.Folder(tree.toString())
        assertEquals(grantedFolder, AndroidStorage(context).cleanupDestination)
        assertNull(access.requiredCleanupAccess(grantedFolder))
        runBlocking { access.rememberDownloads() }
        assertFalse(context.contentResolver.persistedUriPermissions.any { it.uri == tree })
    }

    @Test
    @Config(sdk = [29])
    fun androidTenUsesTheActualDownloadsTreeGrant() = runBlocking {
        val access = AndroidStorage(context)
        access.rememberDownloads()
        val root = Destination.Downloads
        assertEquals(CleanupAccess.FOLDER, access.requiredCleanupAccess(root))
        val tree = DocumentsContract.buildTreeDocumentUri(
            "com.android.providers.downloads.documents", "downloads",
        )
        access.grantCleanupFolder(root, tree.toString())
        val picked = Destination.Folder(tree.toString())
        assertEquals(picked, access.cleanupDestination)
        assertNull(access.requiredCleanupAccess(picked))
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
