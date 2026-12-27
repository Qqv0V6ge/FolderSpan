package com.folderspan.service.http.server

import strings.AppStrings

import android.os.Build
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import androidx.core.net.toUri
import com.folderspan.androidContext
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.http.server.linkshare.LINK_SHARE_STREAM_BUFFER_BYTES
import com.folderspan.service.http.server.linkshare.LinkShareFileDelivery
import com.folderspan.service.http.server.linkshare.LinkShareFilePresentation
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.server.linkshare.linkShareStrongFileETag
import com.folderspan.service.http.server.linkshare.resolveLinkShareFilePresentation
import com.folderspan.service.http.server.linkshare.resolveLinkShareFileRange
import com.folderspan.service.http.server.mp4.mp4ChannelPreview
import com.folderspan.utils.LogKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.ServerSocket

actual class HttpShareFileServer actual constructor(callbacks: PlatformHttpCallbacks) :
    HttpShareFileServerCommon(callbacks) {
    private val schemeSwitchingHttpProxy = HttpPortSchemeSwitchingProxy()
    private var httpServer: LinkShareRawHttpServer? = null
    private var httpsServer: LinkShareRawHttpServer? = null

    actual override suspend fun start(port: Int) {
        if (isRunning()) {
            LogKit.d(AppStrings.ui_httpsharefileserver_already_running_skip_repeated_startup)
            callbacks.running(true)
            return
        }

        try {
            val httpsPort = defaultLinkShareHttpsPort(port)
            val internalHttpPort = if (httpsPort != null) allocateInternalServerPort(port) else port
            val internalHttpsPort = httpsPort?.let { allocateInternalServerPort(port, internalHttpPort) }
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
                schemeSwitchingHttpProxy.start(
                    publicHttpPort = port,
                    internalHttpPort = internalHttpPort,
                    internalTlsPort = internalHttpsPort,
                    bindLan = true,
                    allowPlainHttpOnLan = true,
                    directHttpHandler = { socket, input ->
                        http.handleProxiedPlainClient(socket, input, fallbackPort = internalHttpPort)
                    },
                )
            }

            callbacks.running(true)
            LogKit.i(AppStrings.ui_httpsharefileserver_raw_startup_completed_port_arg0.format(arg0 = (port).toString()))
        } catch (e: Throwable) {
            val message = e.toServerStartFailureMessage(port)
            LogKit.e(AppStrings.ui_failed_start_httpsharefileserver_raw_arg0.format(arg0 = message), e)
            stopAfterStartFailure()
            callbacks.running(false)
            if (e.isPortInUseFailure()) {
                notifyServerPortInUse(ServerStartNotificationService.SimpleSharing, port)
            } else {
                notifyServerStartFailure(ServerStartNotificationService.SimpleSharing, port, e)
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
            callbacks.running(false)
        }
    }

    actual override fun isRunning(): Boolean {
        return httpServer?.isRunning() == true || httpsServer?.isRunning() == true
    }

    override suspend fun downloadLocalFile(
        filePath: String,
        file: FileSimpleInfo?,
        request: LinkShareHttpRequest,
        delivery: LinkShareFileDelivery,
    ): LinkShareHttpResponse {
        val target = resolveDownloadTarget(filePath)
            ?: return LinkShareHttpResponse.text(404, AppStrings.ui_arg0_does_not_exist.format(arg0 = filePath))
        val presentation = resolveLinkShareFilePresentation(
            fileName = target.fileName,
            requestedDelivery = delivery,
            fileMimeTypeHint = file?.mineType,
            platformMimeTypeHint = target.contentType,
        )
        return respondDownload(
            target = target,
            presentation = presentation,
            notFoundMessage = AppStrings.ui_arg0_does_not_exist.format(arg0 = filePath),
            request = request,
        )
    }

    private data class DownloadTarget(
        val fileName: String,
        val fileSize: Long,
        val contentType: String,
        val isNativeFile: Boolean = false,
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
                        if (sizeIndex != -1 && !cursor.isNull(sizeIndex)) fileSize = cursor.getLong(sizeIndex)
                    }
                }
            }.onFailure { error ->
                LogKit.w(AppStrings.ui_failed_read_content_uri_metadata_arg0_arg1.format(arg0 = filePath, arg1 = (error.message).toString()))
            }
            return DownloadTarget(fileName, fileSize, mimeType) { resolver.openInputStream(uri) }
        }

        val file = File(filePath)
        if (!file.exists()) return null
        return DownloadTarget(file.name, file.length(), "application/octet-stream", isNativeFile = true) {
            file.inputStream()
        }
    }

    private suspend fun respondDownload(
        target: DownloadTarget,
        presentation: LinkShareFilePresentation,
        notFoundMessage: String,
        request: LinkShareHttpRequest,
    ): LinkShareHttpResponse {
        val input = runCatching { target.inputProvider() }
            .onFailure { error -> LogKit.w(AppStrings.ui_failed_open_download_stream_arg0.format(arg0 = (error.message).toString())) }
            .getOrNull()
            ?: return LinkShareHttpResponse.text(404, notFoundMessage)

        // content:// streams may expose only a slice of the backing descriptor.
        val stat = if (target.isNativeFile && input is FileInputStream) {
            runCatching { Os.fstat(input.fd) }.getOrNull()?.takeIf { OsConstants.S_ISREG(it.st_mode) }
        } else {
            null
        }
        val etag = if (stat != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            linkShareStrongFileETag(
                stat.st_dev, stat.st_ino, stat.st_size,
                stat.st_mtim.tv_sec, stat.st_mtim.tv_nsec, stat.st_ctim.tv_sec, stat.st_ctim.tv_nsec,
            )
        } else {
            null
        }
        val size = stat?.st_size ?: target.fileSize
        if (input is FileInputStream && presentation.delivery == LinkShareFileDelivery.Preview &&
            (stat != null || runCatching { input.channel.position() == 0L && input.channel.size() == size }.getOrDefault(false))
        ) {
            request.mp4ChannelPreview(presentation, size, etag, input)?.let { return it }
        }
        val range = request.resolveLinkShareFileRange(size, etag)
        range.emptyResponse(presentation)?.let { response ->
            input.close()
            return response
        }

        return LinkShareHttpResponse.stream(
            statusCode = range.statusCode,
            contentLength = range.contentLength,
            contentType = presentation.contentType,
            headers = presentation.headers + range.headers,
        ) {
            input.use { stream ->
                if (range.offset > 0L) stream.skipFully(range.offset)
                var remaining = range.contentLength
                val maxRead = LINK_SHARE_STREAM_BUFFER_BYTES.toLong()
                val buffer = ByteArray(minOf(remaining ?: maxRead, maxRead).toInt())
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
