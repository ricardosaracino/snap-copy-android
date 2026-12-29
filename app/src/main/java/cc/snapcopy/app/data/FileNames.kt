package cc.snapcopy.app.data

import java.net.URLDecoder

private val attachmentParameter =
  Regex(
    """(?:^|;)\s*(filename\*?)\s*=\s*(?:"((?:\\.|[^"\\]++)*+)"|([^;]*))""",
    RegexOption.IGNORE_CASE,
  )

private val quotedEscape = Regex("""\\(["\\])""")

private val controlCharacter = Regex("""\p{Cc}""")

private fun String.sanitizedFilename(): String? =
  substringAfterLast('/').substringAfterLast('\\').replace(controlCharacter, "_")
    .takeIf { it.isNotBlank() && it != "." && it != ".." }

fun outputFilename(disposition: String?, listedName: String): String {
  if (disposition == null) return listedName.sanitizedFilename() ?: "download"

  val names =
    attachmentParameter.findAll(disposition).associate { match ->
      val value = match.groups[2]?.value?.replace(quotedEscape, "$1") ?: match.groupValues[3].trim()

      match.groupValues[1].lowercase() to value
    }

  val extended =
    names["filename*"]
      ?.split('\'', limit = 3)
      ?.takeIf { it.size == 3 && it[0].equals("UTF-8", ignoreCase = true) }
      ?.let { runCatching { URLDecoder.decode(it[2].replace("+", "%2B"), "UTF-8") }.getOrNull() }

  return extended?.sanitizedFilename()
    ?: names["filename"]?.sanitizedFilename()
    ?: listedName.sanitizedFilename()
    ?: "download"
}

internal class FileNames(private val existing: MutableSet<String>) {

  private val nextSuffix = mutableMapOf<String, Int>()

  // A failed creation must leave its name available for the next file in this batch.
  fun <T> create(name: String, write: (String) -> T): T {
    if (name !in existing) return write(name).also { existing.add(name) }

    val extension = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val stem = name.take(extension)
    val suffix = name.drop(extension)
    var number = nextSuffix[name] ?: 1
    while ("$stem ($number)$suffix" in existing) number++

    val candidate = "$stem ($number)$suffix"
    return write(candidate).also {
      existing.add(candidate)
      nextSuffix[name] = number + 1
    }
  }
}
