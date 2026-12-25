package cc.snapcopy.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.InputStream
import java.security.MessageDigest

enum class DeleteOrder {

  OLDEST_FIRST,
  NEWEST_FIRST,
}

internal data class SavedFile(
  val uri: String,
  val name: String,
  val size: Long,
  val modified: Long,
  val canDelete: Boolean = true,
)

internal interface DuplicateStorage {

  suspend fun list(destination: Destination): List<SavedFile>

  fun open(file: SavedFile): InputStream

  suspend fun deleteIfUnchanged(
    destination: Destination,
    keep: SavedFile,
    remove: SavedFile,
  ): Boolean
}

internal data class Duplicate(val keep: SavedFile, val remove: SavedFile, val hash: String)

class DuplicatePlan internal constructor(
  val destination: Destination,
  internal val duplicates: List<Duplicate>,
  val skipped: Int,
) {

  val count = duplicates.size
  val bytes = duplicates.sumOf { it.remove.size }
}

class Deduplicator internal constructor(
  private val storage: DuplicateStorage,
  private val io: CoroutineDispatcher = Dispatchers.IO,
) {

  suspend fun scan(
    destination: Destination,
    order: DeleteOrder,
    progress: (checked: Int, total: Int) -> Unit,
  ): DuplicatePlan = withContext(io) {

    val seen = hashSetOf<String>()
    val bySize = mutableMapOf<Long, MutableList<SavedFile>>()
    var skipped = 0
    for (file in storage.list(destination)) {
      ensureActive()
      if (!seen.add(file.uri)) continue
      if (!file.canDelete || file.size < 0 || file.modified <= 0) {
        skipped++
      } else {
        bySize.getOrPut(file.size) { ArrayList(1) }.add(file)
      }
    }

    bySize.values.removeAll { it.size == 1 }
    val total = bySize.values.sumOf { it.size }
    val duplicates = mutableListOf<Duplicate>()
    var checked = 0
    progress(checked, total)
    if (total == 0) return@withContext DuplicatePlan(destination, duplicates, skipped)

    // Providers can report the same modification time for an entire batch.
    val byAge = compareBy(SavedFile::modified, SavedFile::name, SavedFile::uri)
    val comparator = if (order == DeleteOrder.OLDEST_FIRST) byAge else byAge.reversed()
    val hasher = FileHasher()

    for (sameSize in bySize.values) {
      val groups = mutableMapOf<String, MutableList<SavedFile>>()

      for (file in sameSize) {
        ensureActive()
        val hash = tryFile { storage.open(file).use { hasher.fingerprint(it, file.size) } }

        if (hash == null) {
          skipped++
        } else {
          groups.getOrPut(hash) { ArrayList(1) }.add(file)
        }
        progress(++checked, total)
      }

      for ((hash, copies) in groups) {
        if (copies.size < 2) continue

        copies.sortWith(comparator)
        val keep = copies.last()

        for (index in 0 until copies.lastIndex) {
          duplicates.add(Duplicate(keep, copies[index], hash))
        }
      }
    }
    DuplicatePlan(destination, duplicates, skipped)
  }

  suspend fun delete(
    plan: DuplicatePlan,
    progress: (checked: Int, deleted: Int) -> Unit,
  ): Int = withContext(io) {

    // Only consider the confirmed pairs that still belong to this folder.
    val current = storage.list(plan.destination).associateBy(SavedFile::uri)
    val hasher = FileHasher(compare = true)
    var deleted = 0

    plan.duplicates.forEachIndexed { index, duplicate ->
      ensureActive()
      val (keep, remove, hash) = duplicate

      if ((current[keep.uri] == keep) && (current[remove.uri] == remove)) {
        val removed = tryFile {
          val verified = storage.open(keep).use { original ->
            storage.open(remove).use { copy ->
              hasher.fingerprint(original, keep.size, copy) == hash
            }
          }

          verified && storage.deleteIfUnchanged(plan.destination, keep, remove)
        }

        if (removed == true) {
          deleted++
        }
      }
      progress(index + 1, deleted)
    }
    deleted
  }

  // Each scan or deletion owns its buffers and digest, including when operations overlap.
  private class FileHasher(compare: Boolean = false) {

    private val buffer = ByteArray(64 * 1024)
    private val comparison = if (compare) ByteArray(buffer.size) else null
    private val digest = MessageDigest.getInstance("SHA-256")

    suspend fun fingerprint(source: InputStream, size: Long, copy: InputStream? = null): String? {

      val input = DataInputStream(source)
      val other = copy?.let(::DataInputStream)
      // A previous stream may have failed or differed halfway through a file.
      digest.reset()
      var remaining = size

      while (remaining > 0) {
        currentCoroutineContext().ensureActive()
        val count = minOf(remaining, buffer.size.toLong()).toInt()
        input.readFully(buffer, 0, count)
        if (other != null) {
          // Check the pair byte for byte as well as matching the original scan's hash.
          requireNotNull(comparison)
          other.readFully(comparison, 0, count)
          for (index in 0 until count) {
            if (buffer[index] != comparison[index]) return null
          }
        }
        digest.update(buffer, 0, count)
        remaining -= count
      }

      if (input.read() != -1 || (other != null && other.read() != -1)) return null
      return digest.digest().toHexString()
    }
  }

  // A missing file or a provider error must not turn a partial read into a match.
  private inline fun <T> tryFile(action: () -> T): T? =
    try {
      action()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      null
    }
}
