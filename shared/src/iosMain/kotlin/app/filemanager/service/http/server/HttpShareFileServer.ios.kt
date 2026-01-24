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
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.posix.O_RDONLY
import platform.posix.close
import platform.posix.open
import platform.posix.pread

/**
 * HttpShareFileServer的iOS平台实现类
 */
actual class HttpShareFileServer private actual constructor(fileShareState: FileShareState) :
    HttpShareFileServerCommon(fileShareState) {

    actual companion object {
        private var instance: HttpShareFileServer? = null

        actual fun getInstance(fileShareState: FileShareState): HttpShareFileServer {
            val existing = instance
            if (existing != null) return existing
            return HttpShareFileServer(fileShareState).also { item ->  instance = item }
        }
    }

    actual override fun start(port: Int, mode: HttpShareServerMode) {
        try {
            LogKit.i("启动 HttpShareFileServer(iOS)，端口: $port")
            server = embeddedServer(CIO, port) {
                configureFileSharing(mode)
            }.start(wait = false)
            LogKit.i("HttpShareFileServer 启动成功，端口: $port")
        } catch (e: Exception) {
            LogKit.e("启动 HttpShareFileServer 失败: ${e.message}", e)
            server = null
            throw e
        } finally {
            fileShareState.updateHttpServerRunning(isRunning())
        }
    }

    actual override suspend fun stop() {
        withContext(Dispatchers.Default) {
            try {
                server?.stop(500, 1000)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                server = null
                fileShareState.updateHttpServerRunning(isRunning())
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

    private fun Application.configureFileSharing(mode: HttpShareServerMode) {
        configureRoutes(mode)
    }
}

private const val IO_BUFFER_SIZE = 8 * 1024
