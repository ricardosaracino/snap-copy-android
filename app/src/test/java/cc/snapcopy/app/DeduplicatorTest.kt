package cc.snapcopy.app

import cc.snapcopy.app.data.Deduplicator
import cc.snapcopy.app.data.DeleteOrder
import cc.snapcopy.app.data.Destination
import cc.snapcopy.app.data.DuplicateStorage
import cc.snapcopy.app.data.SavedFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream

internal class MemoryFiles : DuplicateStorage {
    val files = mutableListOf<SavedFile>()
    val contents = mutableMapOf<String, ByteArray>()
    val reads = mutableListOf<String>()
    val removed = mutableListOf<String>()
    var reject: String? = null

    fun add(id: String, modified: Long, bytes: ByteArray = byteArrayOf(1, 2, 3)) {
        files.add(SavedFile(id, "$id.txt", bytes.size.toLong(), modified))
        contents[id] = bytes
    }

    override suspend fun list(destination: Destination) = files.toList()

    override fun open(file: SavedFile): InputStream {
        reads.add(file.uri)
        return contents[file.uri]?.inputStream() ?: throw IOException()
    }

    override suspend fun deleteIfUnchanged(
        destination: Destination,
        keep: SavedFile,
        remove: SavedFile,
    ): Boolean {
        if ((reject == remove.uri) || (keep !in files) || !files.remove(remove)) return false
        removed.add(remove.uri)
        return true
    }
}

class DeduplicatorTest {
    private val storage = MemoryFiles()
    private val cleanup = Deduplicator(storage)
    private val folder = Destination.Downloads

    @Test
    fun keepsNewestAndIgnoresNamesUniqueSizesAndRepeatedRows() = runBlocking {
        val bytes = ByteArray(65537) { it.toByte() }
        storage.add("middle", 2, bytes)
        storage.add("oldest", 1, bytes)
        storage.add("newest", 3, bytes)
        storage.add("different", 4, bytes.copyOf().apply { this[lastIndex]++ })
        storage.add("unique", 5)
        storage.files.add(storage.files.first())
        val progress = mutableListOf<Int>()
        val plan = cleanup.scan(folder, DeleteOrder.OLDEST_FIRST) { checked, total ->
            assertEquals(4, total)
            progress.add(checked)
        }
        assertEquals(listOf(0, 1, 2, 3, 4), progress)
        assertEquals(2, plan.count)
        assertEquals(2L * bytes.size, plan.bytes)
        assertEquals(4, storage.reads.size)
        assertTrue("unique" !in storage.reads)
        assertTrue(storage.removed.isEmpty())
        assertEquals(2, cleanup.delete(plan) { _, _ -> })
        assertEquals(listOf("oldest", "middle"), storage.removed)
    }

    @Test
    fun conflictingRowsAreSkippedBothBeforeAndAfterConfirmation() = runBlocking {
        storage.add("a", 1)
        storage.add("b", 2)
        val keeper = storage.files.last()
        val plan = cleanup.scan(folder, DeleteOrder.OLDEST_FIRST) { _, _ -> }
        storage.files.add(0, keeper.copy(modified = 99))
        storage.files.add(keeper)
        storage.reads.clear()

        val rescanned = cleanup.scan(folder, DeleteOrder.OLDEST_FIRST) { _, _ -> }
        assertEquals(1, rescanned.skipped)
        assertEquals(0, rescanned.count)
        assertEquals(0, cleanup.delete(plan) { _, _ -> })
        assertTrue(storage.reads.isEmpty())
        assertTrue(storage.removed.isEmpty())
    }

    @Test
    fun tiedTimestampsUseNameThenUriInBothDirections() = runBlocking {
        storage.add("b", 1)
        storage.add("a", 1)
        storage.add("c", 1)
        storage.files.replaceAll { it.copy(name = if (it.uri == "a") "z" else "a") }
        for ((order, expected) in listOf(
            DeleteOrder.OLDEST_FIRST to "a", DeleteOrder.NEWEST_FIRST to "b",
        )) {
            val plan = cleanup.scan(folder, order) { _, _ -> }
            assertEquals(2, plan.count)
            assertTrue(plan.duplicates.all { it.keep.uri == expected })
        }
    }

    @Test
    fun keepsOldestAndContinuesWhenOneDeletionFails() = runBlocking {
        storage.add("a", 1)
        storage.add("b", 2)
        storage.add("c", 3)
        storage.reject = "c"
        val plan = cleanup.scan(folder, DeleteOrder.NEWEST_FIRST) { _, _ -> }
        assertEquals(1, cleanup.delete(plan) { _, _ -> })
        assertEquals(listOf("b"), storage.removed)
    }

    @Test
    fun missingKeeperChangedMetadataAndNewDuplicatesAreNeverDeleted() = runBlocking {
        storage.add("a", 1)
        storage.add("b", 2)
        storage.add("c", 3)
        val plan = cleanup.scan(folder, DeleteOrder.OLDEST_FIRST) { _, _ -> }
        storage.files[0] = storage.files[0].copy(modified = 10)
        storage.add("new", 1)
        storage.contents["b"] = byteArrayOf(3, 2, 1)
        assertEquals(0, cleanup.delete(plan) { _, _ -> })
        storage.contents["b"] = storage.contents.getValue("c")
        storage.files.removeAll { (uri) -> uri == "c" }
        assertEquals(0, cleanup.delete(plan) { _, _ -> })
        assertTrue(storage.removed.isEmpty())
    }

    @Test
    fun replacingBothCopiesWithNewIdenticalContentsInvalidatesConfirmation() = runBlocking {
        storage.add("first", 1)
        storage.add("second", 1)
        val plan = cleanup.scan(folder, DeleteOrder.NEWEST_FIRST) { _, _ -> }
        assertEquals(1, plan.count)
        storage.contents.values.forEach { it.fill(0) }
        assertEquals(0, cleanup.delete(plan) { _, _ -> })
    }

    @Test
    fun aChangedPairDoesNotPreventCheckingShorterFiles() = runBlocking {
        storage.add("a", 1)
        storage.add("b", 2)
        storage.add("c", 1, byteArrayOf(1))
        storage.add("d", 2, byteArrayOf(1))
        val plan = cleanup.scan(folder, DeleteOrder.OLDEST_FIRST) { _, _ -> }
        storage.contents["a"] = byteArrayOf(1, 2, 4)
        assertEquals(1, cleanup.delete(plan) { _, _ -> })
        assertEquals(listOf("c"), storage.removed)
    }

    @Test
    fun partialReadDoesNotChangeTheFingerprintOfTheNextFile() = runBlocking {
        val bytes = ByteArray(65_537) { it.toByte() }
        storage.add("truncated", 1, bytes)
        storage.contents["truncated"] = bytes.copyOf(65_536)
        storage.add("older", 2, bytes)
        storage.add("newer", 3, bytes)

        val plan = cleanup.scan(folder, DeleteOrder.OLDEST_FIRST) { _, _ -> }
        assertEquals(1, plan.skipped)
        assertEquals("newer", plan.duplicates.single().keep.uri)
        assertEquals(1, cleanup.delete(plan) { _, _ -> })
        assertEquals(listOf("older"), storage.removed)
    }

    @Test
    fun skipsUnreadablePartialReadOnlyAndUndatedFiles() = runBlocking {
        storage.add("missing", 1)
        storage.contents.remove("missing")
        storage.add("partial", 2)
        storage.contents["partial"] = byteArrayOf(1)
        storage.add("unknown", 0)
        storage.add("good", 4)
        storage.files.add(storage.files.last().copy(uri = "protected", canDelete = false))
        val plan = cleanup.scan(folder, DeleteOrder.NEWEST_FIRST) { _, _ -> }
        assertEquals(0, plan.count)
        assertEquals(4, plan.skipped)
    }
}
