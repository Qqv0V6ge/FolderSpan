package com.folderspan.service.http.clipboard

import io.ktor.http.Url

const val DEFAULT_DOWNLOAD_CONNECTIONS = 4
const val MAX_DOWNLOAD_CONNECTIONS = 16

private val managedDownloadHeaders = setOf(
    "accept-encoding", "authorization", "connection", "content-encoding", "content-length", "content-range", "cookie",
    "expect", "host", "if-match", "if-modified-since", "if-none-match", "if-range", "if-unmodified-since", "keep-alive",
    "proxy-authenticate", "proxy-authorization", "proxy-connection", "range", "te", "trailer", "transfer-encoding", "upgrade",
)

class DownloadRequestOptions(
    val connections: Int = DEFAULT_DOWNLOAD_CONNECTIONS,
    val cookie: String = "",
    val authorization: String = "",
    headers: Map<String, String> = emptyMap(),
) {
    val headers: Map<String, String> = headers.toMap()

    init {
        require(connections in CLIPBOARD_DOWNLOAD_MIN_THREADS..MAX_DOWNLOAD_CONNECTIONS)
        require(validateClipboardCookie(cookie) == null)
        require(authorization.encodeToByteArray().size <= 8_192 && authorization.none(Char::isISOControl))
        validateDownloadRequestHeaders(this.headers)
    }

    override fun toString(): String = "DownloadRequestOptions(<redacted>)"
}

class ImportedDownloadRequest internal constructor(
    val url: String,
    val options: DownloadRequestOptions,
) {
    override fun toString(): String = "ImportedDownloadRequest(<redacted>)"
}

private val downloadRequestLine = Regex("""GET[ \t]+([^ \t]+)[ \t]+HTTP/(?:1\.[01]|2(?:\.0)?|3(?:\.0)?)""")

fun parseRawDownloadRequest(text: String): ImportedDownloadRequest {
    require(text.encodeToByteArray().size <= 32_768)
    val lines = text.trimEnd('\r', '\n').lines()
    val target = requireNotNull(downloadRequestLine.matchEntire(lines.firstOrNull().orEmpty())).groupValues[1]
    require(target.none(Char::isISOControl) && '#' !in target && '\\' !in target)
    val headers = linkedMapOf<String, String>()
    var endOfHeaders = false
    for (line in lines.drop(1)) {
        if (line.isEmpty()) {
            endOfHeaders = true
            continue
        }
        require(!endOfHeaders)
        val separator = line.indexOf(':')
        require(separator > 0)
        val name = line.substring(0, separator)
        require(name.length <= 64 && name.all(::isHeaderTokenCharacter))
        val key = name.lowercase()
        require(key !in headers)
        val value = line.substring(separator + 1).trim(' ', '\t')
        require(value.none(Char::isISOControl))
        headers[key] = value
    }
    val host = headers.remove("host")
    if (host != null) {
        require(host.isNotEmpty() && host.none { it.isWhitespace() || it in "/?#@\\,%;" })
    }
    val urlText = if (target.startsWith('/') && !target.startsWith("//")) {
        "https://${requireNotNull(host)}$target"
    } else target
    require(urlText.startsWith("https://", ignoreCase = true) || urlText.startsWith("http://", ignoreCase = true))
    val url = Url(urlText)
    require(url.host.isNotBlank() && url.user == null && url.password == null && url.fragment.isEmpty())
    if (host != null) require(sameClipboardUrlOrigin(urlText, "${url.protocol.name}://$host/"))
    val cookie = headers.remove("cookie").orEmpty()
    val authorization = headers.remove("authorization").orEmpty()
    val connectionFields = headers["connection"].orEmpty().split(',').map { it.trim().lowercase() }
    val custom = headers.filterKeys { it !in managedDownloadHeaders && it !in connectionFields }
    return ImportedDownloadRequest(url.toString(), DownloadRequestOptions(cookie = cookie, authorization = authorization, headers = custom))
}

data class DownloadConnectionResult(val status: Int, val size: Long? = null)

fun parseDownloadRequestHeaders(text: String): Map<String, String> {
    require(text.encodeToByteArray().size <= 16_384)
    val headers = linkedMapOf<String, String>()
    val names = mutableSetOf<String>()
    for (line in text.lineSequence().filterNot(String::isBlank)) {
        val separator = line.indexOf(':')
        require(separator > 0)
        val name = line.substring(0, separator).trim(' ')
        require(names.add(name.lowercase()))
        headers[name] = line.substring(separator + 1).trim(' ')
    }
    validateDownloadRequestHeaders(headers)
    return headers
}

internal fun validateDownloadRequestHeaders(headers: Map<String, String>) {
    require(headers.size <= 16)
    val names = mutableSetOf<String>()
    var bytes = 0
    for ((name, value) in headers) {
        val lower = name.lowercase()
        require(name.length in 1..64 && name.all(::isHeaderTokenCharacter))
        require(lower !in managedDownloadHeaders && names.add(lower))
        val valueBytes = value.encodeToByteArray().size
        require(valueBytes <= 4_096 && value.none(Char::isISOControl))
        bytes += name.length + valueBytes
    }
    require(bytes <= 16_384)
}
