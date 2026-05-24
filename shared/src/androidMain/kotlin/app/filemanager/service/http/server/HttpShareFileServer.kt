package app.filemanager.service.http.server

import android.provider.OpenableColumns
import androidx.core.net.toUri
import app.filemanager.androidContext
import app.filemanager.service.http.server.linkshare.LinkShareHttpHeader
import app.filemanager.service.http.server.linkshare.LinkShareHttpRequest
import app.filemanager.service.http.server.linkshare.LinkShareHttpResponse
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.LogKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.ServerSocket

actual class HttpShareFileServer private actual constructor(fileShareState: FileShareState) :
    HttpShareFileServerCommon(fileShareState) {
    private val schemeSwitchingHttpProxy = HttpPortSchemeSwitchingProxy()
    private val schemeRedirectingTlsProxy = HttpSchemeRedirectingTlsProxy()
    private var httpServer: LinkShareRawHttpServer? = null
    private var httpsServer: LinkShareRawHttpServer? = null

    actual companion object {
        @Volatile
        private var instance: HttpShareFileServer? = null

        actual fun getInstance(fileShareState: FileShareState): HttpShareFileServer {
            return instance ?: synchronized(this) {
                instance ?: HttpShareFileServer(fileShareState).also { item -> instance = item }
            }
        }
    }

    actual override fun start(port: Int) {
        if (isRunning()) {
            LogKit.d("HttpShareFileServer 已在运行，跳过重复启动")
            fileShareState.updateHttpServerRunning(true)
            return
        }

        try {
            val httpsPort = defaultLinkShareHttpsPort(port)
            val internalHttpPort = if (httpsPort != null) allocateInternalServerPort(port, httpsPort) else port
            val internalHttpsPort = httpsPort?.let { publicHttpsPort ->
                allocateInternalServerPort(port, publicHttpsPort, internalHttpPort)
            }
            if (httpsPort != null && internalHttpsPort != null) {
                schemeSwitchingHttpProxy.start(
                    publicHttpPort = port,
                    internalHttpPort = internalHttpPort,
                    internalTlsPort = internalHttpsPort
                )
                schemeRedirectingTlsProxy.start(
                    publicHttpsPort = httpsPort,
                    internalTlsPort = internalHttpsPort,
                    httpPort = port
                )
            }
            configureLinkSharePorts(port, httpsPort)
            LogKit.i(
                "启动 HttpShareFileServer(raw)，HTTP端口: $port, HTTPS端口: ${httpsPort ?: "不可用"}, " +
                    "内部HTTP端口: $internalHttpPort, 内部TLS端口: ${internalHttpsPort ?: "不可用"}"
            )

            val http = LinkShareRawHttpServer("http") { request -> dispatchLinkShareRequest(request) }
            http.start(
                port = internalHttpPort,
                host = if (httpsPort != null) "127.0.0.1" else null,
                tls = false
            )
            httpServer = http

            if (internalHttpsPort != null) {
                val https = LinkShareRawHttpServer("https") { request -> dispatchLinkShareRequest(request) }
                https.start(port = internalHttpsPort, host = "127.0.0.1", tls = true)
                httpsServer = https
            }

            fileShareState.updateHttpServerRunning(true)
            LogKit.i("HttpShareFileServer(raw) 启动完成，端口: $port")
        } catch (e: Throwable) {
            val message = e.toServerStartFailureMessage(port)
            LogKit.e("启动 HttpShareFileServer(raw) 失败: $message", e)
            runBlocking { stopAfterStartFailure() }
            fileShareState.updateHttpServerRunning(false)
            if (e.isPortInUseFailure()) {
                notifyServerPortInUse("简易分享服务", port)
            } else {
                notifyServerStartFailure("简易分享服务", port, e)
            }
        }
    }

    actual override suspend fun stop() {
        withContext(Dispatchers.IO) {
            stopTransportProxies()
            runCatching { httpsServer?.stop() }
            runCatching { httpServer?.stop() }
            httpsServer = null
            httpServer = null
            fileShareState.updateHttpServerRunning(false)
        }
    }

    actual override fun isRunning(): Boolean {
        return httpServer?.isRunning() == true || httpsServer?.isRunning() == true
    }

    override suspend fun downloadLocalFile(filePath: String, request: LinkShareHttpRequest): LinkShareHttpResponse {
        val target = resolveDownloadTarget(filePath)
            ?: return LinkShareHttpResponse.text(404, "$filePath 不存在")
        return respondDownload(
            fileName = target.fileName,
            fileSize = target.fileSize,
            contentType = target.contentType,
            notFoundMessage = "$filePath 不存在",
            rangeHeader = request.header("Range"),
            inputProvider = target.inputProvider
        )
    }

    private data class DownloadTarget(
        val fileName: String,
        val fileSize: Long,
        val contentType: String,
        val inputProvider: () -> InputStream?,
    )

    private fun resolveDownloadTarget(filePath: String): DownloadTarget? {
        if (filePath.startsWith("content://")) {
            val resolver = androidContext().contentResolver
            val uri = filePath.toUri()
            var fileName = uri.lastPathSegment ?: "file"
            var fileSize = -1L
            val mimeType = resolver.getType(uri) ?: "application/octet-stream"
            runCatching {
                resolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIndex != -1) fileName = cursor.getString(nameIndex) ?: fileName
                        if (sizeIndex != -1) fileSize = cursor.getLong(sizeIndex)
                    }
                }
            }.onFailure { error ->
                LogKit.w("读取内容Uri元数据失败: $filePath, ${error.message}")
            }
            return DownloadTarget(fileName, fileSize, mimeType) { resolver.openInputStream(uri) }
        }

        val file = File(filePath)
        if (!file.exists()) return null
        return DownloadTarget(file.name, file.length(), "application/octet-stream") { file.inputStream() }
    }

    private fun respondDownload(
        fileName: String,
        fileSize: Long,
        contentType: String,
        notFoundMessage: String,
        rangeHeader: String?,
        inputProvider: () -> InputStream?,
    ): LinkShareHttpResponse {
        val input = runCatching { inputProvider() }
            .onFailure { error -> LogKit.w("打开下载流失败: ${error.message}") }
            .getOrNull()
            ?: return LinkShareHttpResponse.text(404, notFoundMessage)

        val headers = mutableListOf(
            LinkShareHttpHeader("Content-Disposition", contentDispositionAttachment(fileName)),
            LinkShareHttpHeader("Cache-Control", "no-cache, no-store, must-revalidate"),
            LinkShareHttpHeader("Accept-Ranges", "bytes"),
        )
        val range = parseRangeHeader(rangeHeader, fileSize)
        val statusCode: Int
        val start: Long
        val length: Long?
        if (range != null) {
            statusCode = 206
            start = range.first
            length = range.last - range.first + 1
            headers += LinkShareHttpHeader("Content-Range", "bytes ${range.first}-${range.last}/$fileSize")
            headers += LinkShareHttpHeader("Content-Length", length.toString())
        } else {
            statusCode = 200
            start = 0L
            length = fileSize.takeIf { item -> item >= 0L }
            if (length != null) headers += LinkShareHttpHeader("Content-Length", length.toString())
        }

        return LinkShareHttpResponse.stream(
            statusCode = statusCode,
            contentLength = length,
            contentType = contentType,
            headers = headers,
        ) {
            input.use { stream ->
                if (start > 0L) stream.skipFully(start)
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var remaining = length
                while (remaining == null || remaining > 0L) {
                    val readLength = remaining?.let { item -> minOf(buffer.size.toLong(), item).toInt() } ?: buffer.size
                    val read = stream.read(buffer, 0, readLength)
                    if (read <= 0) break
                    write(buffer, 0, read)
                    remaining = remaining?.minus(read.toLong())
                }
            }
        }
    }

    private suspend fun stopAfterStartFailure() {
        stopTransportProxies()
        runCatching { httpsServer?.stop() }
        runCatching { httpServer?.stop() }
        httpsServer = null
        httpServer = null
    }

    private suspend fun stopTransportProxies() {
        runCatching { schemeSwitchingHttpProxy.stop() }
        runCatching { schemeRedirectingTlsProxy.stop() }
    }

    private fun allocateInternalServerPort(vararg reservedPorts: Int): Int {
        var candidate: Int
        do {
            candidate = ServerSocket(0).use { socket -> socket.localPort }
        } while (reservedPorts.contains(candidate))
        return candidate
    }
}

internal fun parseRangeHeader(rangeHeader: String?, fileSize: Long): LongRange? {
    if (rangeHeader == null || !rangeHeader.startsWith("bytes=") || fileSize <= 0) return null
    val rangeParts = rangeHeader.substring(6).split("-", limit = 2)
    if (rangeParts.size != 2) return null
    val start = rangeParts[0].toLongOrNull() ?: return null
    val end = if (rangeParts[1].isNotEmpty()) rangeParts[1].toLongOrNull() ?: return null else fileSize - 1
    if (start < 0 || end >= fileSize || start > end) return null
    return start..end
}

internal fun InputStream.skipFully(target: Long) {
    var remaining = target
    while (remaining > 0) {
        val skipped = skip(remaining)
        if (skipped <= 0) {
            if (read() == -1) break
            remaining--
        } else {
            remaining -= skipped
        }
    }
}

internal fun contentDispositionAttachment(fileName: String): String {
    val escaped = fileName.replace("\\", "\\\\").replace("\"", "\\\"")
    return "attachment; filename=\"$escaped\""
}
