package app.filemanager.service.http.server

import app.filemanager.extensions.classNames
import app.filemanager.service.http.server.linkshare.LinkShareHttpHeader
import app.filemanager.service.http.server.linkshare.LinkShareHttpRequest
import app.filemanager.service.http.server.linkshare.LinkShareHttpResponse
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import platform.Foundation.NSLock

actual class HttpShareFileServer private actual constructor(fileShareState: FileShareState) :
    HttpShareFileServerCommon(fileShareState) {
    private val serverStateLock = NSLock()
    private var httpServer: LinkShareRawHttpServer? = null
    private var httpsServer: LinkShareRawHttpServer? = null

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
            SettingsUtils.fileShare.getPort().let { fileSharePort -> fileSharePort == port || fileSharePort == httpsPort }
        if (conflictingFileSharePort) {
            val error = IllegalStateException("文件共享服务与简易分享服务不能使用相同端口 $port")
            val message = error.toServerStartFailureMessage(port)
            LogKit.e("启动 HttpShareFileServer(iOS raw) 失败: $message", error)
            fileShareState.updateHttpServerRunning(false)
            notifyServerStartFailure("简易分享服务", port, error)
            return
        }

        try {
            serverStateLock.lock()
            try {
                if (httpServer != null || httpsServer != null) {
                    LogKit.d("HttpShareFileServer(iOS raw) 已在运行，跳过重复启动")
                    fileShareState.updateHttpServerRunning(true)
                    return
                }

                LogKit.i("启动 HttpShareFileServer(iOS raw)，HTTP端口: $port, HTTPS端口: ${httpsPort ?: "不可用"}")
                configureLinkSharePorts(port, httpsPort)
                val http = LinkShareRawHttpServer("http") { request -> dispatchLinkShareRequest(request) }
                http.start(port)
                httpServer = http
                if (httpsPort != null) {
                    val https = LinkShareRawHttpServer("https") { request -> dispatchLinkShareRequest(request) }
                    https.start(httpsPort)
                    httpsServer = https
                }
                fileShareState.updateHttpServerRunning(true)
                LogKit.i("HttpShareFileServer(iOS raw) 启动完成，端口: $port")
            } finally {
                serverStateLock.unlock()
            }
        } catch (e: Throwable) {
            val message = e.toServerStartFailureMessage(port)
            LogKit.e("启动 HttpShareFileServer(iOS raw) 失败: $message", e)
            runBlocking { stop() }
            if (e.isPortInUseFailure()) {
                notifyServerPortInUse("简易分享服务", port)
            } else {
                notifyServerStartFailure("简易分享服务", port, e)
            }
        }
    }

    actual override suspend fun stop() {
        val httpToStop: LinkShareRawHttpServer?
        val httpsToStop: LinkShareRawHttpServer?
        serverStateLock.lock()
        try {
            httpToStop = httpServer
            httpsToStop = httpsServer
            httpServer = null
            httpsServer = null
            fileShareState.updateHttpServerRunning(false)
        } finally {
            serverStateLock.unlock()
        }
        withContext(Dispatchers.Default) {
            runCatching { httpsToStop?.stop() }
            runCatching { httpToStop?.stop() }
        }
    }

    actual override fun isRunning(): Boolean {
        serverStateLock.lock()
        return try {
            httpServer?.isRunning() == true || httpsServer?.isRunning() == true
        } finally {
            serverStateLock.unlock()
        }
    }

    override suspend fun downloadLocalFile(filePath: String, request: LinkShareHttpRequest): LinkShareHttpResponse {
        val fileInfo = FileUtils.getFile(filePath).getOrNull()
            ?: return LinkShareHttpResponse.text(404, "$filePath 不存在")
        val fileSize = fileInfo.size
        val range = parseRangeHeader(request.header("Range"), fileSize)
        val headers = mutableListOf(
            LinkShareHttpHeader("Content-Disposition", contentDispositionAttachment(fileInfo.name)),
            LinkShareHttpHeader("Cache-Control", "no-cache, no-store, must-revalidate"),
            LinkShareHttpHeader("Accept-Ranges", "bytes"),
        )
        val statusCode: Int
        val start: Long
        val length: Long
        if (range != null) {
            statusCode = 206
            start = range.first
            length = range.last - range.first + 1
            headers += LinkShareHttpHeader("Content-Range", "bytes ${range.first}-${range.last}/$fileSize")
        } else {
            statusCode = 200
            start = 0L
            length = fileSize
        }
        headers += LinkShareHttpHeader("Content-Length", length.coerceAtLeast(0).toString())
        if (length <= 0L) {
            return LinkShareHttpResponse.bytes(
                bytes = byteArrayOf(),
                contentType = "application/octet-stream",
                headers = headers,
            )
        }
        return LinkShareHttpResponse.stream(
            statusCode = statusCode,
            contentLength = length,
            contentType = "application/octet-stream",
            headers = headers,
        ) {
            runCatching {
                FileSystem.SYSTEM.openReadOnly(filePath.toPath()).use { handle ->
                    handle.source(start).buffer().use { source ->
                        val buffer = ByteArray(IO_BUFFER_SIZE)
                        var remaining = length
                        while (remaining > 0) {
                            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                            val readCount = source.read(buffer, 0, toRead)
                            if (readCount <= 0) break
                            write(buffer, 0, readCount)
                            remaining -= readCount
                        }
                    }
                }
            }.onFailure { error ->
                if (!error.isExpectedClientDisconnect()) {
                    LogKit.w("读取分享文件失败: ${error.message}", error)
                }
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
    val escaped = fileName.replace("\\", "\\\\").replace("\"", "\\\"")
    return "attachment; filename=\"$escaped\""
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
