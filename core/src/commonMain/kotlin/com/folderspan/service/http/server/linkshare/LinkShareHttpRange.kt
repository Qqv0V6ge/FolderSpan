package com.folderspan.service.http.server.linkshare

import okio.ByteString.Companion.encodeUtf8

internal data class LinkShareFileRange(
    val statusCode: Int,
    val offset: Long,
    val contentLength: Long?,
    private val contentRange: String? = null,
    private val etag: String? = null,
) {
    val headers: List<LinkShareHttpHeader>
        get() = buildList {
            contentRange?.let { add(LinkShareHttpHeader("Content-Range", it)) }
            etag?.let { add(LinkShareHttpHeader("ETag", it)) }
        }

    fun emptyResponse(presentation: LinkShareFilePresentation): LinkShareHttpResponse? {
        if (contentLength != 0L) return null
        return LinkShareHttpResponse.bytes(
            statusCode = statusCode,
            contentType = presentation.contentType,
            headers = presentation.headers + headers,
        )
    }
}

internal fun linkShareStrongFileETag(vararg versionParts: Any): String =
    "\"${versionParts.joinToString("\u0000").encodeUtf8().sha256().hex()}\""

internal fun LinkShareHttpRequest.resolveLinkShareFileRange(fileSize: Long, etag: String? = null): LinkShareFileRange {
    val ifMatch = headers["if-match"]
    if (ifMatch != null && ifMatch.none { value ->
            value.trim() == "*" || (etag != null && value.splitToSequence(',').any { it.trim() == etag })
        }
    ) {
        return LinkShareFileRange(412, 0L, 0L, etag = etag)
    }

    val ifRange = headers["if-range"]
    val rangeHeader = header("Range").takeIf {
        ifRange == null || (etag != null && ifRange.singleOrNull()?.trim() == etag)
    }
    return resolveLinkShareFileRange(rangeHeader, fileSize).copy(etag = etag)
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
