package com.folderspan.service.http.server

import strings.AppStrings

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.http.server.linkshare.LINK_SHARE_STREAM_BUFFER_BYTES
import com.folderspan.service.http.server.linkshare.LinkShareFileDelivery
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
import java.io.InputStream
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path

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
            if (httpsPort != null && internalHttpsPort != null) {
                schemeSwitchingHttpProxy.start(
                    publicHttpPort = port,
                    internalHttpPort = internalHttpPort,
                    internalTlsPort = internalHttpsPort,
                    bindLan = true,
                    allowPlainHttpOnLan = true,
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
        val target = File(filePath)
        if (!target.exists()) {
            return LinkShareHttpResponse.text(404, AppStrings.ui_arg0_does_not_exist.format(arg0 = filePath))
        }
        val path = target.toPath()
        val platformMimeType = runCatching { Files.probeContentType(path) }.getOrNull()
        val presentation = resolveLinkShareFilePresentation(
            fileName = target.name,
            requestedDelivery = delivery,
            fileMimeTypeHint = file?.mineType,
            platformMimeTypeHint = platformMimeType,
        )
        val version = path.downloadETag()
        val input = runCatching { target.inputStream() }
            .onFailure { error -> LogKit.w(AppStrings.ui_failed_open_download_stream_arg0.format(arg0 = (error.message).toString())) }
            .getOrNull()
            ?: return LinkShareHttpResponse.text(404, AppStrings.ui_arg0_does_not_exist.format(arg0 = filePath))

        val openedSize = runCatching { input.channel.size() }.getOrNull()
        val etag = version?.takeIf { openedSize != null && path.downloadETag(openedSize) == it }
        if (openedSize != null) {
            request.mp4ChannelPreview(presentation, openedSize, etag, input)?.let { return it }
        }
        val range = request.resolveLinkShareFileRange(openedSize ?: target.length(), etag)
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

private fun Path.downloadETag(expectedSize: Long? = null): String? {
    // shortcut: providers without Unix change-time keep plain Range until they expose a file version.
    val attrs = runCatching {
        Files.readAttributes(this, "unix:isRegularFile,dev,ino,size,lastModifiedTime,ctime")
    }.getOrNull() ?: return null
    val size = attrs["size"] ?: return null
    if (attrs["isRegularFile"] != true || (expectedSize != null && size != expectedSize)) return null
    return linkShareStrongFileETag(
        attrs["dev"] ?: return null,
        attrs["ino"] ?: return null,
        size,
        attrs["lastModifiedTime"] ?: return null,
        attrs["ctime"] ?: return null,
    )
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
