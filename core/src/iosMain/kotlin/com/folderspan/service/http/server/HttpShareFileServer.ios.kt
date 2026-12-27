package com.folderspan.service.http.server

import com.folderspan.utils.FileAccessPermission
import strings.AppStrings

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.classNames
import com.folderspan.service.http.server.linkshare.LinkShareFileDelivery
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.server.linkshare.resolveLinkShareFilePresentation
import com.folderspan.service.http.server.linkshare.resolveLinkShareFileRange
import com.folderspan.service.http.server.mp4.mp4Preview
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import platform.Foundation.NSLock

actual class HttpShareFileServer actual constructor(callbacks: PlatformHttpCallbacks) :
    HttpShareFileServerCommon(callbacks) {
    private val serverStateLock = NSLock()
    private var httpServer: LinkShareRawHttpServer? = null

    actual override suspend fun start(port: Int) {
        val httpsPort = defaultLinkShareHttpsPort(port)
        val conflictingFileSharePort = SettingsUtils.fileShare.isEnabled() &&
            SettingsUtils.fileShare.getPort() == port
        if (conflictingFileSharePort) {
            val error = IllegalStateException(AppStrings.ui_file_sharing_service_and_simple_sharing_service_cannot_use_the_same_port_arg0.format(arg0 = (port).toString()))
            val message = error.toServerStartFailureMessage(port)
            LogKit.e(AppStrings.ui_failed_start_httpsharefileserver_ios_raw_arg0.format(arg0 = message), error)
            callbacks.running(false)
            notifyServerStartFailure(ServerStartNotificationService.SimpleSharing, port, error)
            return
        }

        try {
            serverStateLock.lock()
            try {
                if (httpServer != null) {
                    LogKit.d(AppStrings.ui_httpsharefileserver_ios_raw_already_running_skip_repeated_startup)
                    callbacks.running(true)
                    return
                }

                LogKit.i(AppStrings.ui_start_httpsharefileserver_ios_raw_http_https_port_arg0.format(arg0 = (port).toString()))
                configureLinkSharePorts(port, httpsPort)
                val http = LinkShareRawHttpServer(
                    scheme = "auto",
                    handler = { request -> dispatchLinkShareRequest(request) },
                )
                http.start(port)
                httpServer = http
                callbacks.running(true)
                LogKit.i(AppStrings.ui_httpsharefileserver_ios_raw_startup_completed_port_arg0.format(arg0 = (port).toString()))
            } finally {
                serverStateLock.unlock()
            }
        } catch (e: Throwable) {
            val message = e.toServerStartFailureMessage(port)
            LogKit.e(AppStrings.ui_failed_start_httpsharefileserver_ios_raw_arg0.format(arg0 = message), e)
            stop()
            if (e.isPortInUseFailure()) {
                notifyServerPortInUse(ServerStartNotificationService.SimpleSharing, port)
            } else {
                notifyServerStartFailure(ServerStartNotificationService.SimpleSharing, port, e)
            }
        }
    }

    actual override suspend fun stop() {
        val httpToStop: LinkShareRawHttpServer?
        serverStateLock.lock()
        try {
            httpToStop = httpServer
            httpServer = null
            callbacks.running(false)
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
        file: FileSimpleInfo?,
        request: LinkShareHttpRequest,
        delivery: LinkShareFileDelivery,
    ): LinkShareHttpResponse {
        val resolvedFile = FileUtils.getFile(FileAccessPermission.Allowed, filePath).getOrNull()
            ?: return LinkShareHttpResponse.text(404, AppStrings.ui_arg0_does_not_exist.format(arg0 = filePath))
        val range = request.resolveLinkShareFileRange(resolvedFile.size.coerceAtLeast(0L))
        val presentation = resolveLinkShareFilePresentation(
            fileName = resolvedFile.name,
            requestedDelivery = delivery,
            fileMimeTypeHint = file?.mineType ?: resolvedFile.mineType,
        )
        request.mp4Preview(presentation, resolvedFile.size) { start, end ->
            FileUtils.readFileRange(FileAccessPermission.Allowed, filePath, start, end).getOrThrow()
        }?.let { return it }
        range.emptyResponse(presentation)?.let { return it }
        val length = checkNotNull(range.contentLength)
        return LinkShareHttpResponse.stream(
            statusCode = range.statusCode,
            contentLength = length,
            contentType = presentation.contentType,
            headers = presentation.headers + range.headers,
        ) {
            runCatching {
                FileSystem.SYSTEM.openReadOnly(filePath.toPath()).use { handle ->
                    handle.source(range.offset).buffer().use { source ->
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
                    LogKit.w(AppStrings.ui_failed_read_shared_file_arg0.format(arg0 = (error.message).toString()), error)
                }
            }
        }
    }
}

private const val IO_BUFFER_SIZE = 8 * 1024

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
