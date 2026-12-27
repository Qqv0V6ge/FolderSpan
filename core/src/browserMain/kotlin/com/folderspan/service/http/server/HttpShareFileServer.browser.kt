package com.folderspan.service.http.server

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.http.server.linkshare.*
import com.folderspan.service.http.server.mp4.mp4Preview
import com.folderspan.service.webui.BrowserHttpListener
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PrivateFileStorage

actual class HttpShareFileServer actual constructor(callbacks: PlatformHttpCallbacks) : HttpShareFileServerCommon(callbacks) {
    private val listener = BrowserHttpListener(callbacks)
    actual override suspend fun start(port: Int) { listener.start("link-share", port) }
    actual override suspend fun stop() = listener.stop()
    actual override fun isRunning() = listener.running

    override suspend fun downloadLocalFile(filePath: String, file: FileSimpleInfo?, request: LinkShareHttpRequest, delivery: LinkShareFileDelivery): LinkShareHttpResponse {
        val target = FileUtils.getFile(FileAccessPermission.Allowed, filePath).getOrThrow()
        val presentation = resolveLinkShareFilePresentation(target.name, delivery, file?.mineType ?: target.mineType)
        if (!PrivateFileStorage.owns(filePath)) {
            request.mp4Preview(presentation, target.size) { start, end ->
                FileUtils.readFileRange(FileAccessPermission.Allowed, filePath, start, end).getOrThrow()
            }?.let { return it }
        }
        val range = request.resolveLinkShareFileRange(target.size)
        range.emptyResponse(presentation)?.let { return it }
        val start = range.offset
        val length = checkNotNull(range.contentLength)
        val response = LinkShareHttpResponse.stream(
            range.statusCode, length, presentation.contentType, presentation.headers + range.headers,
        ) {
            FileUtils.readFileRangeChunks(FileAccessPermission.Allowed, filePath, start, start + length, 1024L * 1024).collect { write(it.getOrThrow().second) }
        }
        if (PrivateFileStorage.owns(filePath)) return response
        return response.copy(body = (response.body as LinkShareHttpResponseBody.Stream).copy(
            hostFileRange = LinkShareHostFileRange(filePath, start, length),
        ))
    }
}
