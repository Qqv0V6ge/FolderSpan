package com.folderspan.service.http.server

import strings.AppStrings

import android.provider.OpenableColumns
import androidx.core.net.toUri
import com.folderspan.androidContext
import com.folderspan.security.HttpHeaderText
import com.folderspan.security.ContainedDestination
import com.folderspan.security.platformHandleBoundLocalPathAccess
import com.folderspan.service.http.server.linkshare.LinkShareHttpHeader
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.utils.LogKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.ServerSocket

actual class HttpShareFileServer private actual constructor(fileShareState: FileShareState) :
    HttpShareFileServerCommon(fileShareState) {
    private val schemeSwitchingHttpProxy = HttpPortSchemeSwitchingProxy()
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
            LogKit.d(AppStrings.ui_httpsharefileserver_already_running_skip_repeated_startup)
            fileShareState.updateHttpServerRunning(true)
            return
        }

        try {
            val httpsPort = defaultLinkShareHttpsPort(port)
            val internalHttpPort = if (httpsPort != null) allocateInternalServerPort(port) else port
            val internalHttpsPort = httpsPort?.let { allocateInternalServerPort(port, internalHttpPort) }
            if (httpsPort != null && internalHttpsPort != null) {
                schemeSwitchingHttpProxy.start(
                    publicHttpPort = port,
                    internalHttpPort = internalHttpPort,
                    internalTlsPort = internalHttpsPort
                )
            }
            configureLinkSharePorts(port, httpsPort)
            LogKit.i(
                AppStrings.ui_start_httpsharefileserver_raw_http_https_port_arg0.format(arg0 = (port).toString()) +
                    AppStrings.ui_internal_http_port_arg0_internal_tls_port_arg1.format(arg0 = (internalHttpPort).toString(), arg1 = (internalHttpsPort ?: AppStrings.ui_not_available).toString())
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
            LogKit.i(AppStrings.ui_httpsharefileserver_raw_startup_completed_port_arg0.format(arg0 = (port).toString()))
        } catch (e: Throwable) {
            val message = e.toServerStartFailureMessage(port)
            LogKit.e(AppStrings.ui_failed_start_httpsharefileserver_raw_arg0.format(arg0 = (message).toString()), e)
            runBlocking { stopAfterStartFailure() }
            fileShareState.updateHttpServerRunning(false)
            if (e.isPortInUseFailure()) {
                notifyServerPortInUse(AppStrings.ui_simple_sharing_service, port)
            } else {
                notifyServerStartFailure(AppStrings.ui_simple_sharing_service, port, e)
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

    override suspend fun downloadLocalFile(
        filePath: String,
        request: LinkShareHttpRequest,
        secureDestination: ContainedDestination?,
    ): LinkShareHttpResponse {
        if (secureDestination != null) {
            return respondSecureDownload(filePath, secureDestination, request)
        }
        if (!filePath.startsWith("content://")) {
            return LinkShareHttpResponse.text(403, "本地下载缺少句柄绑定目标")
        }
        val target = resolveDownloadTarget(filePath)
            ?: return LinkShareHttpResponse.text(404, AppStrings.ui_arg0_does_not_exist.format(arg0 = (filePath).toString()))
        return respondDownload(
            fileName = target.fileName,
            fileSize = target.fileSize,
            contentType = target.contentType,
            notFoundMessage = AppStrings.ui_arg0_does_not_exist.format(arg0 = (filePath).toString()),
            rangeHeader = request.header("Range"),
            inputProvider = target.inputProvider
        )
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
        val headers = mutableListOf(
            LinkShareHttpHeader("Content-Disposition", contentDispositionAttachment(fileName)),
            LinkShareHttpHeader("Cache-Control", "no-cache, no-store, must-revalidate"),
            LinkShareHttpHeader("Accept-Ranges", "bytes"),
        )
        val range = parseRangeHeader(request.header("Range"), fileSize)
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
                    val requested = minOf(DEFAULT_BUFFER_SIZE.toLong(), remaining).toInt()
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
                LogKit.w(AppStrings.ui_failed_read_content_uri_metadata_arg0_arg1.format(arg0 = (filePath).toString(), arg1 = (error.message).toString()))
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
            .onFailure { error -> LogKit.w(AppStrings.ui_failed_open_download_stream_arg0.format(arg0 = (error.message).toString())) }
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
    return HttpHeaderText.contentDispositionAttachment(fileName)
}
