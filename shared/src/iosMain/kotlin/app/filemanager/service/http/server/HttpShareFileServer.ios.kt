package app.filemanager.service.http.server

import app.filemanager.extensions.classNames
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.utils.io.*
import io.ktor.utils.io.core.*
import kotlinx.coroutines.*
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import platform.Foundation.NSLock

/**
 * HttpShareFileServer的iOS平台实现类
 */
actual class HttpShareFileServer private actual constructor(fileShareState: FileShareState) :
    HttpShareFileServerCommon(fileShareState) {
    private val serverStateLock = NSLock()
    private var runningPort: Int? = null
    private val serverScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error ->
            if (error.isExpectedClientDisconnect()) {
                return@CoroutineExceptionHandler
            }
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
                configureLinkSharePorts(port, null)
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
        runCatching {
            FileSystem.SYSTEM.openReadOnly(filePath.toPath()).use { handle ->
                handle.source(start).buffer().use { source ->
                    val buffer = ByteArray(IO_BUFFER_SIZE)
                    var remaining = length
                    while (remaining > 0) {
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val readCount = source.read(buffer, 0, toRead)
                        if (readCount <= 0) break
                        writeFully(buffer, 0, readCount)
                        remaining -= readCount
                    }
                }
            }
        }.onFailure { error ->
            if (error.isExpectedClientDisconnect()) {
                return@onFailure
            }
            LogKit.w("读取分享文件失败: ${error.message}", error)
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
