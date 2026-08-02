package com.folderspan.service.http.server

import strings.AppStrings

import com.folderspan.extensions.classNames
import com.folderspan.security.HttpHeaderText
import com.folderspan.security.ContainedDestination
import com.folderspan.security.platformHandleBoundLocalPathAccess
import com.folderspan.service.http.server.linkshare.LinkShareHttpHeader
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.utils.LogKit
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import platform.Foundation.NSLock

actual class HttpShareFileServer private actual constructor(fileShareState: FileShareState) :
    HttpShareFileServerCommon(fileShareState) {
    private val serverStateLock = NSLock()
    private var httpServer: LinkShareRawHttpServer? = null

    actual companion object {
        private val instanceLock = NSLock()
        private var instance: HttpShareFileServer? = null

        actual fun getInstance(fileShareState: FileShareState): HttpShareFileServer {
            instanceLock.lock()
            return try {
                instance ?: HttpShareFileServer(fileShareState).also { item -> instance = item }
            } finally {
                instanceLock.unlock()
            }
        }
    }

    actual override fun start(port: Int) {
        val httpsPort = defaultLinkShareHttpsPort(port)
        val conflictingFileSharePort = SettingsUtils.fileShare.isEnabled() &&
            SettingsUtils.fileShare.getPort() == port
        if (conflictingFileSharePort) {
            val error = IllegalStateException("文件共享服务与简易分享服务不能使用相同端口 $port")
            val message = error.toServerStartFailureMessage(port)
            LogKit.e("启动 HttpShareFileServer(iOS raw) 失败: $message", error)
            fileShareState.updateHttpServerRunning(false)
            notifyServerStartFailure(AppStrings.ui_simple_sharing_service, port, error)
            return
        }

        try {
            serverStateLock.lock()
            try {
                if (httpServer != null) {
                    LogKit.d(AppStrings.ui_httpsharefileserver_ios_raw_already_running_skip_repeated_startup)
                    fileShareState.updateHttpServerRunning(true)
                    return
                }

                LogKit.i(AppStrings.ui_start_httpsharefileserver_ios_raw_http_https_port_arg0.format(arg0 = (port).toString()))
                configureLinkSharePorts(port, httpsPort)
                val http = LinkShareRawHttpServer("auto") { request -> dispatchLinkShareRequest(request) }
                http.start(port)
                httpServer = http
                fileShareState.updateHttpServerRunning(true)
                LogKit.i(AppStrings.ui_httpsharefileserver_ios_raw_startup_completed_port_arg0.format(arg0 = (port).toString()))
            } finally {
                serverStateLock.unlock()
            }
        } catch (e: Throwable) {
            val message = e.toServerStartFailureMessage(port)
            LogKit.e(AppStrings.ui_failed_start_httpsharefileserver_ios_raw_arg0.format(arg0 = (message).toString()), e)
            runBlocking { stop() }
            if (e.isPortInUseFailure()) {
                notifyServerPortInUse(AppStrings.ui_simple_sharing_service, port)
            } else {
                notifyServerStartFailure(AppStrings.ui_simple_sharing_service, port, e)
            }
        }
    }

    actual override suspend fun stop() {
        val httpToStop: LinkShareRawHttpServer?
        serverStateLock.lock()
        try {
            httpToStop = httpServer
            httpServer = null
            fileShareState.updateHttpServerRunning(false)
        } finally {
            serverStateLock.unlock()
        }
        withContext(Dispatchers.Default) {
            runCatching { httpToStop?.stop() }
        }
    }

    actual override fun isRunning(): Boolean {
        serverStateLock.lock()
        return try {
            httpServer?.isRunning() == true
        } finally {
            serverStateLock.unlock()
        }
    }

    override suspend fun downloadLocalFile(
        filePath: String,
        request: LinkShareHttpRequest,
        secureDestination: ContainedDestination?,
    ): LinkShareHttpResponse {
        if (secureDestination != null) {
            return respondSecureDownload(filePath, secureDestination, request)
        }
        return LinkShareHttpResponse.text(403, "本地下载缺少句柄绑定目标")
    }

    private fun respondSecureDownload(
        filePath: String,
        destination: ContainedDestination,
        request: LinkShareHttpRequest,
    ): LinkShareHttpResponse {
        val handle = platformHandleBoundLocalPathAccess().openRead(destination).getOrNull()
            ?: return LinkShareHttpResponse.text(404, AppStrings.ui_arg0_does_not_exist.format(arg0 = filePath))
        val fileSize = handle.size
        val fileName = destination.relativePath.segments.last()
        val range = parseRangeHeader(request.header("Range"), fileSize)
        val headers = mutableListOf(
            LinkShareHttpHeader("Content-Disposition", contentDispositionAttachment(fileName)),
            LinkShareHttpHeader("Cache-Control", "no-cache, no-store, must-revalidate"),
            LinkShareHttpHeader("Accept-Ranges", "bytes"),
        )
        val statusCode = if (range == null) 200 else 206
        val start = range?.first ?: 0L
        val length = range?.let { it.last - it.first + 1 } ?: fileSize
        if (range != null) headers += LinkShareHttpHeader("Content-Range", "bytes ${range.first}-${range.last}/$fileSize")
        headers += LinkShareHttpHeader("Content-Length", length.toString())
        return LinkShareHttpResponse.stream(
            statusCode = statusCode,
            contentLength = length,
            contentType = "application/octet-stream",
            headers = headers,
        ) {
            try {
                var offset = start
                var remaining = length
                while (remaining > 0L) {
                    val requested = minOf(IO_BUFFER_SIZE.toLong(), remaining).toInt()
                    val bytes = handle.read(offset, requested).getOrElse { throw it }
                    if (bytes.size != requested) throw IllegalStateException("安全下载读取提前结束")
                    write(bytes, 0, bytes.size)
                    offset += bytes.size.toLong()
                    remaining -= bytes.size.toLong()
                }
            } finally {
                handle.close()
            }
        }
    }
}

private const val IO_BUFFER_SIZE = 8 * 1024

internal fun parseRangeHeader(rangeHeader: String?, fileSize: Long): LongRange? {
    if (rangeHeader == null || !rangeHeader.startsWith("bytes=") || fileSize <= 0) return null
    val rangeParts = rangeHeader.substring(6).split("-", limit = 2)
    if (rangeParts.size != 2) return null
    val start = rangeParts[0].toLongOrNull() ?: return null
    val end = if (rangeParts[1].isNotEmpty()) rangeParts[1].toLongOrNull() ?: return null else fileSize - 1
    if (start < 0 || end >= fileSize || start > end) return null
    return start..end
}

internal fun contentDispositionAttachment(fileName: String): String {
    return HttpHeaderText.contentDispositionAttachment(fileName)
}

private fun Throwable.isExpectedClientDisconnect(): Boolean {
    var current: Throwable? = this
    while (current != null) {
        val error = current
        val names = error.classNames().map { item -> item.lowercase() }
        if (names.any { name ->
                name.endsWith("eofexception") ||
                    name.endsWith("closedwritechannelexception") ||
                    name.endsWith("closedreceivechannelexception") ||
                    name.endsWith("closedchannelexception")
            }
        ) {
            return true
        }

        val message = buildString {
            append(error.message.orEmpty())
            append(' ')
            append(error.toString())
        }.lowercase()
        if (
            message.contains("connection reset") ||
            message.contains("broken pipe") ||
            message.contains("socket closed") ||
            message.contains("closed inbound") ||
            message.contains("close_notify") ||
            message.contains("client disconnected") ||
            message.contains("channel was closed") ||
            message.contains("closed write channel")
        ) {
            return true
        }
        current = error.cause
    }
    return false
}
