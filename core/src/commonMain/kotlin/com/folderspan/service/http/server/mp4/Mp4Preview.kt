package com.folderspan.service.http.server.mp4

import com.folderspan.service.http.server.linkshare.LinkShareFileDelivery
import com.folderspan.service.http.server.linkshare.LinkShareFilePresentation
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBodyWriter
import com.folderspan.service.http.server.linkshare.linkShareStrongFileETag
import com.folderspan.service.http.server.linkshare.resolveLinkShareFileRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.Buffer

private const val MAX_INDEX_BYTES = 8 * 1024 * 1024
private const val MAX_PREFIX_BYTES = 64 * 1024
private const val WINDOW_BYTES = 512 * 1024
private const val OUTPUT_BYTES = 256 * 1024
private val indexPermits = Semaphore(2)

private typealias ReadRange = suspend (start: Long, endExclusive: Long) -> ByteArray

internal suspend fun LinkShareHttpRequest.mp4Preview(
    presentation: LinkShareFilePresentation,
    size: Long,
    etag: String? = null,
    close: () -> Unit = {},
    read: ReadRange,
): LinkShareHttpResponse? {
    if (presentation.delivery != LinkShareFileDelivery.Preview || presentation.contentType != "video/mp4" ||
        isApiRequest() || size < 32
    ) return null

    val preview = try {
        indexPermits.withPermit { readPreview(size, read) }
    } catch (error: CancellationException) {
        close()
        throw error
    } catch (_: Exception) {
        // A provider may expose a sequential stream even when it reports a file size.
        null
    } ?: return null

    val range = resolveLinkShareFileRange(size, etag?.let { linkShareStrongFileETag("mp4-preview-v1", it) })
    range.emptyResponse(presentation)?.let {
        close()
        return it
    }
    val length = checkNotNull(range.contentLength)
    return LinkShareHttpResponse.stream(
        range.statusCode, length, presentation.contentType, presentation.headers + range.headers,
    ) {
        try {
            preview.writeTo(this, range.offset, range.offset + length, read)
        } finally {
            close()
        }
    }
}

private suspend fun readPreview(size: Long, read: ReadRange): Mp4Preview? {
    var position = 0L
    val prefix = Buffer()
    var moov: ByteArray? = null
    var mdatHeader: ByteArray? = null
    var sourceStart = 0L
    var sourceSize = 0L
    var boxCount = 0
    while (position < size) {
        if (++boxCount > 32 || size - position < 8) return null
        val bytes = read(position, position + minOf(16L, size - position))
        val header = Buffer().write(bytes)
        val shortSize = header.readInt().toLong() and 0xffffffffL
        val type = header.readUtf8(4)
        val headerSize = if (shortSize == 1L) 16 else 8
        val length = when (shortSize) {
            0L -> if (type == "mdat") size - position else return null
            1L -> header.readLong()
            else -> shortSize
        }
        if (length < headerSize || length > size - position || (position == 0L && type != "ftyp")) return null
        when (type) {
            "ftyp", "free", "skip", "wide" -> {
                if ((type == "ftyp" && position != 0L) || length > MAX_PREFIX_BYTES - prefix.size) return null
                prefix.write(read(position, position + length))
            }
            "moov" -> {
                if (moov != null || length > MAX_INDEX_BYTES) return null
                moov = ByteArray(length.toInt()).also { index ->
                    var written = 0
                    while (written < index.size) {
                        val count = minOf(index.size - written, WINDOW_BYTES)
                        val block = read(position + written, position + written + count)
                        if (block.size != count) return null
                        block.copyInto(index, written)
                        written += count
                    }
                }
            }
            "mdat" -> {
                if (mdatHeader != null) return null
                mdatHeader = bytes.copyOf(headerSize)
                sourceStart = position + headerSize
                sourceSize = length - headerSize
            }
            else -> return null
        }
        position += length
    }
    val index = moov ?: return null
    val media = mdatHeader ?: return null
    val targetStart = size - sourceSize
    if (prefix.size + index.size + media.size != targetStart) return null
    val layout = buildMp4Layout(index, sourceStart, sourceSize, targetStart) ?: return null
    return Mp4Preview(listOf(prefix.readByteArray(), index, media), layout, size, sourceStart + sourceSize)
}

private class Mp4Preview(
    val headers: List<ByteArray>,
    val layout: Mp4Layout,
    val size: Long,
    val sourceEnd: Long,
) {
    suspend fun writeTo(writer: LinkShareHttpResponseBodyWriter, start: Long, end: Long, read: ReadRange) {
        var position = start
        var base = 0L
        for (header in headers) {
            val next = base + header.size
            if (position < next) {
                val count = (minOf(next, end) - position).toInt()
                writer.write(header, (position - base).toInt(), count)
                position += count
                if (position == end) return
            }
            base = next
        }

        val offsets = layout.offsets
        val found = offsets.asList().binarySearch(position)
        var chunk = if (found < 0) -found - 2 else found
        // Each track advances independently. Bound their combined read-ahead to one MiB.
        val windows = Array(layout.trackCount) { ReadWindow() }
        val windowSize = 2L * WINDOW_BYTES / windows.size
        val output = ByteArray(minOf(end - position, OUTPUT_BYTES.toLong()).toInt())
        while (position < end) {
            currentCoroutineContext().ensureActive()
            val limit = minOf(output.size.toLong(), end - position).toInt()
            var used = 0
            while (used < limit) {
                val chunkEnd = offsets.getOrNull(chunk + 1) ?: size
                val source = layout.sources[chunk] + (position - offsets[chunk])
                val window = windows[layout.tracks[chunk].toInt()]
                if (!window.contains(source)) {
                    val count = minOf(sourceEnd - source, end - position, windowSize)
                    window.bytes = read(source, source + count)
                    check(window.bytes.size.toLong() == count) { "Short MP4 range read" }
                    window.start = source
                }
                val from = (source - window.start).toInt()
                val count = minOf(chunkEnd - position, (window.bytes.size - from).toLong(), (limit - used).toLong()).toInt()
                window.bytes.copyInto(output, used, from, from + count)
                used += count
                position += count
                if (position == chunkEnd) chunk++
            }
            writer.write(output, 0, used)
        }
    }
}

private class ReadWindow {
    var start = 0L
    var bytes = ByteArray(0)
    fun contains(offset: Long): Boolean = offset >= start && offset - start < bytes.size
}
