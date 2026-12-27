package com.folderspan.service.http.server.mp4

import com.folderspan.service.http.server.linkshare.LinkShareFilePresentation
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import java.io.FileInputStream
import java.nio.ByteBuffer

internal suspend fun LinkShareHttpRequest.mp4ChannelPreview(
    presentation: LinkShareFilePresentation,
    size: Long,
    etag: String?,
    input: FileInputStream,
): LinkShareHttpResponse? = mp4Preview(presentation, size, etag, input::close) { start, end ->
    // Positional reads keep the original stream untouched if the layout is unsupported.
    val buffer = ByteBuffer.allocate((end - start).toInt())
    while (buffer.hasRemaining()) {
        check(input.channel.read(buffer, start + buffer.position()) > 0) { "Incomplete MP4 range" }
    }
    buffer.array()
}
