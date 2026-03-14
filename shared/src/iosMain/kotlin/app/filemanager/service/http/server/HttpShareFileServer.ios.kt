@file:OptIn(ExperimentalForeignApi::class)

package app.filemanager.service.http.server

import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondBytesWriter
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import platform.Foundation.NSLock
import platform.posix.O_RDONLY
import platform.posix.close
import platform.posix.open
import platform.posix.pread

/**
 * HttpShareFileServer的iOS平台实现类
 */
actual class HttpShareFileServer private actual constructor(fileShareState: FileShareState) :
    HttpShareFileServerCommon(fileShareState) {
    private val serverStateLock = NSLock()
    private var runningPort: Int? = null
    private val serverScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error ->
            val port = serverStateLock.withLock {
                server = null
                val currentPort = runningPort
                runningPort = null
                fileShareState.updateHttpServerRunning(false)
                currentPort
            }
            val message = port?.let { error.toServerStartFailureMessage(it) }
                ?: (error.message ?: "简易分享服务发生未处理异常")
            LogKit.e("HttpShareFileServer(iOS) 运行异常: $message", error)
            if (port != null) {
                if (error.isPortInUseFailure()) {
                    notifyServerPortInUse("简易分享服务", port)
                } else {
                    notifyServerStartFailure("简易分享服务", port, error)
                }
            }
        }
    )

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
        if (SettingsUtils.fileShare.isEnabled() && SettingsUtils.fileShare.getPort() == port) {
            val error = IllegalStateException("文件共享服务与简易分享服务不能使用相同端口 $port")
            val message = error.toServerStartFailureMessage(port)
            LogKit.e("启动 HttpShareFileServer(iOS) 失败: $message", error)
            fileShareState.updateHttpServerRunning(false)
            notifyServerStartFailure("简易分享服务", port, error)
            return
        }

        try {
            serverStateLock.lock()
            try {
                if (server != null) {
                    LogKit.d("HttpShareFileServer(iOS) 已在运行，跳过重复启动")
                    fileShareState.updateHttpServerRunning(true)
                    return
                }

                LogKit.i("启动 HttpShareFileServer(iOS)，端口: $port")
                val engine = serverScope.embeddedServer(CIO, port) {
                    configureFileSharing()
                }
                engine.start(wait = false)
                server = engine
                runningPort = port
                fileShareState.updateHttpServerRunning(true)
                LogKit.i("HttpShareFileServer(iOS) 启动请求已提交，端口: $port")
            } finally {
                serverStateLock.unlock()
            }
        } catch (e: Throwable) {
            val message = e.toServerStartFailureMessage(port)
            LogKit.e("启动 HttpShareFileServer(iOS) 失败: $message", e)
            serverStateLock.lock()
            try {
                server = null
                runningPort = null
                fileShareState.updateHttpServerRunning(false)
            } finally {
                serverStateLock.unlock()
            }
            if (e.isPortInUseFailure()) {
                notifyServerPortInUse("简易分享服务", port)
            } else {
                notifyServerStartFailure("简易分享服务", port, e)
            }
        }
    }

    actual override suspend fun stop() {
        val serverToStop: EmbeddedServer<*, *>?
        serverStateLock.lock()
        try {
            serverToStop = server
            server = null
            runningPort = null
            fileShareState.updateHttpServerRunning(false)
        } finally {
            serverStateLock.unlock()
        }

        withContext(Dispatchers.Default) {
            try {
                serverToStop?.stop(500, 1000)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    actual override fun isRunning(): Boolean {
        serverStateLock.lock()
        return try {
            server != null
        } finally {
            serverStateLock.unlock()
        }
    }

    override suspend fun ApplicationCall.downloadFile(filePath: String) {
        val fileInfo = FileUtils.getFile(filePath).getOrNull()
        if (fileInfo == null) {
            respond(HttpStatusCode.NotFound, "$filePath 不存在")
            return
        }
        val fileSize = fileInfo.size

        response.header(
            HttpHeaders.ContentDisposition,
            ContentDisposition.Attachment.withParameter(
                ContentDisposition.Parameters.FileName, fileInfo.name
            ).toString()
        )
        response.header(HttpHeaders.CacheControl, "no-cache, no-store, must-revalidate")
        response.header(HttpHeaders.AcceptRanges, "bytes")

        val rangeHeader = request.header(HttpHeaders.Range)
        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val rangeValue = rangeHeader.substring(6)
            val rangeParts = rangeValue.split("-")
            if (rangeParts.size == 2) {
                try {
                    val start = rangeParts[0].toLong()
                    val end = if (rangeParts[1].isNotEmpty()) rangeParts[1].toLong() else fileSize - 1

                    if (start < 0 || end >= fileSize || start > end) {
                        respondFileRange(filePath, 0L, fileSize)
                        return
                    }

                    val rangeSize = end - start + 1
                    response.status(HttpStatusCode.PartialContent)
                    response.header(HttpHeaders.ContentRange, "bytes $start-$end/$fileSize")
                    respondFileRange(filePath, start, rangeSize)
                } catch (e: NumberFormatException) {
                    respondFileRange(filePath, 0L, fileSize)
                }
            } else {
                respondFileRange(filePath, 0L, fileSize)
            }
        } else {
            respondFileRange(filePath, 0L, fileSize)
        }
    }

    private suspend fun ApplicationCall.respondFileRange(
        filePath: String,
        start: Long,
        length: Long
    ) {
        val safeLength = length.coerceAtLeast(0)
        response.header(HttpHeaders.ContentLength, safeLength.toString())
        if (safeLength == 0L) {
            respondBytes(byteArrayOf(), ContentType.Application.OctetStream)
            return
        }
        respondBytesWriter(
            contentType = ContentType.Application.OctetStream,
            contentLength = safeLength
        ) {
            streamFileRange(filePath, start, safeLength)
        }
    }

    private suspend fun ByteWriteChannel.streamFileRange(
        filePath: String,
        start: Long,
        length: Long
    ) {
        val fd = open(filePath, O_RDONLY)
        if (fd < 0) return
        try {
            val buffer = ByteArray(IO_BUFFER_SIZE)
            var offset = start
            var remaining = length
            while (remaining > 0) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val readCount = buffer.usePinned { pinned ->
                    pread(fd, pinned.addressOf(0), toRead.toULong(), offset)
                }
                if (readCount <= 0L) break
                writeFully(buffer, 0, readCount.toInt())
                offset += readCount
                remaining -= readCount
            }
        } finally {
            close(fd)
        }
    }

    private fun Application.configureFileSharing() {
        configureRoutes()
    }

}

private const val IO_BUFFER_SIZE = 8 * 1024

private fun Int.toNetworkOrderPort(): UShort {
    val value = this and 0xFFFF
    val networkOrder = ((value and 0xFF) shl 8) or ((value ushr 8) and 0xFF)
    return networkOrder.toUShort()
}

private inline fun <T> NSLock.withLock(block: () -> T): T {
    lock()
    return try {
        block()
    } finally {
        unlock()
    }
}
