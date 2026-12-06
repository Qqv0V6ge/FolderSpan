package com.folderspan.service.http.server.linkshare

internal data class LinkShareFileRange(
    val statusCode: Int,
    val offset: Long,
    val contentLength: Long?,
    private val contentRange: String? = null,
) {
    val headers: List<LinkShareHttpHeader>
        get() = contentRange?.let { listOf(LinkShareHttpHeader("Content-Range", it)) }.orEmpty()

    fun emptyResponse(presentation: LinkShareFilePresentation): LinkShareHttpResponse? {
        if (contentLength != 0L) return null
        return LinkShareHttpResponse.bytes(
            statusCode = statusCode,
            contentType = presentation.contentType,
            headers = presentation.headers + headers,
        )
    }
}

internal fun resolveLinkShareFileRange(rangeHeader: String?, fileSize: Long): LinkShareFileRange {
    val full = LinkShareFileRange(200, 0L, fileSize.takeIf { it >= 0L })
    val header = rangeHeader?.trim() ?: return full
    if (fileSize < 0L || !header.startsWith("bytes=", ignoreCase = true)) return full
    val parts = header.substringAfter('=').trim().split('-', limit = 2)
    // shortcut: Only single byte ranges are served. Add multipart responses if a client needs them.
    if (parts.size != 2 || parts.any { part -> part.any { it !in '0'..'9' } }) return full
    val (first, last) = parts
    val unsatisfiable = LinkShareFileRange(416, 0L, 0L, "bytes */$fileSize")
    val start: Long
    val end: Long
    if (first.isEmpty()) {
        if (last.isEmpty()) return full
        val suffixLength = last.toLongOrNull() ?: Long.MAX_VALUE
        if (suffixLength == 0L) return unsatisfiable
        if (fileSize == 0L) return full
        start = fileSize - suffixLength.coerceAtMost(fileSize)
        end = fileSize - 1L
    } else {
        start = first.toLongOrNull() ?: return unsatisfiable
        val lastOffset = last.toLongOrNull() ?: Long.MAX_VALUE
        if (lastOffset < start) return full
        if (start >= fileSize) return unsatisfiable
        end = lastOffset.coerceAtMost(fileSize - 1L)
    }
    return LinkShareFileRange(206, start, end - start + 1L, "bytes $start-$end/$fileSize")
}
