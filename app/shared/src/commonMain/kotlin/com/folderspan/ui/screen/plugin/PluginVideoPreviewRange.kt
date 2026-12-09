package com.folderspan.ui.screen.plugin

internal data class VideoPreviewRange(
    val statusCode: Int,
    val offset: Long,
    val length: Long,
    val contentRange: String? = null,
)

internal fun planVideoPreviewRange(rangeHeader: String?, size: Long): VideoPreviewRange {
    require(size >= 0L)
    if (rangeHeader == null) return VideoPreviewRange(200, 0L, size)
    val unsatisfiable = VideoPreviewRange(416, 0L, 0L, "bytes */$size")
    val header = rangeHeader.trim()
    if (size == 0L || !header.startsWith("bytes=", ignoreCase = true)) return unsatisfiable
    val bounds = header.substring(6).split('-', limit = 2)
    if (bounds.size != 2 || bounds.any { bound -> bound.any { it !in '0'..'9' } }) return unsatisfiable
    val (first, last) = bounds
    val start: Long
    val end: Long
    if (first.isEmpty()) {
        if (last.isEmpty()) return unsatisfiable
        val suffixLength = last.toLongOrNull() ?: Long.MAX_VALUE
        if (suffixLength == 0L) return unsatisfiable
        start = size - suffixLength.coerceAtMost(size)
        end = size - 1L
    } else {
        start = first.toLongOrNull() ?: return unsatisfiable
        end = (last.toLongOrNull() ?: Long.MAX_VALUE).coerceAtMost(size - 1L)
        if (start > end) return unsatisfiable
    }
    return VideoPreviewRange(206, start, end - start + 1L, "bytes $start-$end/$size")
}
