package cc.snapcopy.app.data

import java.net.URI
import java.net.URLDecoder

data class TransferFile(
    val encFilename: String,
    val filename: String,
    val size: Long?,
    val thumbnailUrl: String?,
)

fun transferId(link: String?): String? {
    val uri = link?.let { runCatching { URI(it) }.getOrNull() } ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) || !uri.host.equals("snapcopy.cc", ignoreCase = true) ||
        (uri.rawUserInfo != null) || (uri.port !in setOf(-1, 443))
    ) return null
    val prefix = "/download/"
    val path = uri.rawPath ?: return null
    if (!path.startsWith(prefix)) return null
    val segment = path.substring(prefix.length)
    if (segment.isEmpty() || ('/' in segment)) return null
    return uri.path.substring(prefix.length)
}

private val attachmentParameter = Regex(
    """(?:^|;)\s*(filename\*?)\s*=\s*(?:"((?:\\.|[^"\\])*)"|([^;]*))""",
    RegexOption.IGNORE_CASE,
)

fun outputFilename(disposition: String?, listedName: String): String {
    val names = attachmentParameter.findAll(disposition.orEmpty()).associate { match ->
        val value = match.groups[2]?.value?.replace(Regex("""\\(["\\])"""), "$1")
            ?: match.groupValues[3].trim()
        match.groupValues[1].lowercase() to value
    }
    val extended = names["filename*"]?.split('\'', limit = 3)?.takeIf {
        (it.size == 3) && it[0].equals("UTF-8", ignoreCase = true)
    }?.let { runCatching { URLDecoder.decode(it[2].replace("+", "%2B"), "UTF-8") }.getOrNull() }
    return sequenceOf(extended, names["filename"], listedName).filterNotNull()
        .map { it.substringAfterLast('/').substringAfterLast('\\').replace(Regex("""\p{Cc}"""), "_") }
        .firstOrNull { it.isNotBlank() && (it != ".") && (it != "..") } ?: "download"
}

sealed interface Destination {
    data object Downloads : Destination
    data object DownloadRoot : Destination
    data class Folder(val uri: String) : Destination
}

interface FolderAccess {
    val current: Destination?
    suspend fun writable(destination: Destination): Boolean
    suspend fun remember(uri: String): Destination.Folder
    suspend fun rememberDownloads(atRoot: Boolean)
}
