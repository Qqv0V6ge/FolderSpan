@file:OptIn(ExperimentalForeignApi::class)

package app.filemanager.service.http.server

import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.posix.AF_INET
import platform.posix.IPPROTO_TCP
import platform.posix.O_RDONLY
import platform.posix.SOCK_STREAM
import platform.posix.bind
import platform.posix.close
import platform.posix.open
import platform.posix.pread
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.socket

/**
 * HttpShareFileServer的iOS平台实现类
 */
actual class HttpShareFileServer private actual constructor(fileShareState: FileShareState) :
    HttpShareFileServerCommon(fileShareState) {
    private val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var serverStartJob: Job? = null

    actual companion object {
        private var instance: HttpShareFileServer? = null

        actual fun getInstance(fileShareState: FileShareState): HttpShareFileServer {
            val existing = instance
            if (existing != null) return existing
            return HttpShareFileServer(fileShareState).also { item -> instance = item }
        }
    }

    actual override fun start(port: Int) {
        if (serverStartJob?.isActive == true || isRunning()) {
            LogKit.d("HttpShareFileServer(iOS) 已在运行，跳过重复启动")
            fileShareState.updateHttpServerRunning(true)
            return
        }

        try {
            ensurePortAvailable(port)
            LogKit.i("启动 HttpShareFileServer(iOS)，端口: $port")
            val engine = embeddedServer(CIO, port) {
                configureFileSharing()
            }
            server = engine
            fileShareState.updateHttpServerRunning(true)
            serverStartJob = serverScope.launch {
                try {
                    engine.start(wait = true)
                } catch (_: CancellationException) {
                    // stop() 触发协程取消属于正常流程
                } catch (error: Throwable) {
                    val message = error.toServerStartFailureMessage(port)
                    if (error.isPortInUseError()) {
                        LogKit.w("HttpShareFileServer(iOS) 运行失败: $message")
                    } else {
                        LogKit.e("HttpShareFileServer(iOS) 运行失败: $message", error)
                    }
                    if (server === engine) {
                        server = null
                    }
                    fileShareState.updateHttpServerRunning(false)
                    notifyServerStartFailure("简易分享服务", port, error)
                }
            }
            LogKit.i("HttpShareFileServer(iOS) 启动请求已提交，端口: $port")
        } catch (e: Exception) {
            val message = e.toServerStartFailureMessage(port)
            if (e.isPortInUseError()) {
                LogKit.w("启动 HttpShareFileServer(iOS) 失败: $message")
            } else {
                LogKit.e("启动 HttpShareFileServer(iOS) 失败: $message", e)
            }
            server = null
            serverStartJob = null
            fileShareState.updateHttpServerRunning(false)
            notifyServerStartFailure("简易分享服务", port, e)
        }
    }

    actual override suspend fun stop() {
        withContext(Dispatchers.Default) {
            try {
                server?.stop(500, 1000)
            } catch (e: Exception) {
                e.printStackTrace()
            }
            try {
                serverStartJob?.cancelAndJoin()
            } catch (e: Exception) {
                LogKit.w("取消 HttpShareFileServer(iOS) 协程失败: ${e.message}", e)
            } finally {
                serverStartJob = null
                server = null
                fileShareState.updateHttpServerRunning(false)
            }
        }
    }

    actual override fun isRunning(): Boolean {
        return server != null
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

    private fun ensurePortAvailable(port: Int) {
        if (isPortAvailable(port)) return
        LogKit.w("HttpShareFileServer(iOS) 端口已被占用: $port")
        throw IllegalStateException("Address already in use: $port")
    }

    private fun isPortAvailable(port: Int): Boolean {
        val socketFd = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP)
        if (socketFd < 0) return false
        return try {
            memScoped {
                val address = alloc<sockaddr_in>()
                address.sin_len = sizeOf<sockaddr_in>().convert()
                address.sin_family = AF_INET.convert()
                address.sin_port = port.toNetworkOrderPort()
                address.sin_addr.s_addr = 0u
                bind(
                    socketFd,
                    address.ptr.reinterpret<sockaddr>(),
                    sizeOf<sockaddr_in>().convert()
                ) == 0
            }
        } finally {
            close(socketFd)
        }
    }
}

private const val IO_BUFFER_SIZE = 8 * 1024

private fun Int.toNetworkOrderPort(): UShort {
    val value = this and 0xFFFF
    val networkOrder = ((value and 0xFF) shl 8) or ((value ushr 8) and 0xFF)
    return networkOrder.toUShort()
}
