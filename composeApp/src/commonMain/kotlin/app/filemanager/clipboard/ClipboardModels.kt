package app.filemanager.clipboard

data class ClipboardContent(
    val texts: List<String> = emptyList(),
    val filePaths: List<String> = emptyList()
)

data class ClipboardParseResult(
    val paths: List<String>,
    val urls: List<String>
)

fun parseClipboardContent(content: ClipboardContent): ClipboardParseResult {
    return parseClipboardContent(content.texts, content.filePaths)
}

internal fun parseClipboardContent(
    texts: List<String>,
    filePaths: List<String>
): ClipboardParseResult {
    val paths = LinkedHashSet<String>()
    val urls = LinkedHashSet<String>()

    filePaths.forEach { entry ->
        val path = normalizeEntry(entry)
        if (path.isNotBlank()) {
            paths.add(path)
        }
    }

    texts.forEach { text ->
        text.lineSequence().forEach { line ->
            val entry = normalizeEntry(line)
            if (entry.isBlank()) return@forEach
            if (isFileUrl(entry)) {
                val path = fileUrlToPath(entry)
                if (path.isNotBlank()) {
                    paths.add(path)
                }
                return@forEach
            }
            if (looksLikeUrl(entry)) {
                urls.add(entry)
                return@forEach
            }
            paths.add(entry)
        }
    }

    return ClipboardParseResult(paths = paths.toList(), urls = urls.toList())
}

private val schemeRegex = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")
private val windowsPathRegex = Regex("^[a-zA-Z]:[\\\\/].*")

private fun normalizeEntry(entry: String): String {
    val trimmed = entry.trim()
    if (trimmed.length >= 2) {
        val first = trimmed.first()
        val last = trimmed.last()
        if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
            return trimmed.substring(1, trimmed.length - 1).trim()
        }
    }
    return trimmed
}

private fun isFileUrl(value: String): Boolean = value.startsWith("file://", ignoreCase = true)

private fun looksLikeUrl(value: String): Boolean {
    if (windowsPathRegex.matches(value)) return false
    return schemeRegex.matches(value)
}

private fun fileUrlToPath(value: String): String {
    var path = value.removePrefix("file://")
    if (path.startsWith("localhost/")) {
        path = path.removePrefix("localhost")
    }
    if (path.startsWith("/")) {
        if (path.length >= 3 && path[0] == '/' && path[2] == ':') {
            path = path.drop(1)
        }
    }
    return decodePercent(path)
}

private fun decodePercent(value: String): String {
    val bytes = ArrayList<Byte>(value.length)
    var index = 0
    while (index < value.length) {
        val char = value[index]
        if (char == '%' && index + 2 < value.length) {
            val hi = hexValue(value[index + 1])
            val lo = hexValue(value[index + 2])
            if (hi >= 0 && lo >= 0) {
                bytes.add(((hi shl 4) + lo).toByte())
                index += 3
                continue
            }
        }
        val encoded = char.toString().encodeToByteArray()
        encoded.forEach { item ->  bytes.add(item) }
        index += 1
    }
    return bytes.toByteArray().decodeToString()
}

private fun hexValue(char: Char): Int {
    return when (char) {
        in '0'..'9' -> char.code - '0'.code
        in 'a'..'f' -> char.code - 'a'.code + 10
        in 'A'..'F' -> char.code - 'A'.code + 10
        else -> -1
    }
}
