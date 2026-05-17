package app.filemanager.routes

import app.filemanager.utils.FileUtils
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.utils.io.*

internal suspend fun ApplicationCall.respondOctetStreamFileRange(
    path: String,
    startOffset: Long,
    endOffset: Long,
    chunkSize: Long,
    appendTransferStatusHeaders: suspend ApplicationCall.() -> Unit,
) {
    val requestSize = endOffset - startOffset
    response.header(HttpHeaders.CacheControl, "no-cache")
    response.header(HttpHeaders.ContentLength, requestSize.toString())
    appendTransferStatusHeaders()

    if (requestSize == 0L) {
        respondBytes(byteArrayOf(), ContentType.Application.OctetStream)
        return
    }

    respondBytesWriter(
        contentType = ContentType.Application.OctetStream,
        contentLength = requestSize,
    ) {
        var bytesWritten = 0L
        FileUtils.readFileRangeChunks(
            path = path,
            start = startOffset,
            end = endOffset,
            chunkSize = chunkSize,
        ).collect { chunkResult ->
            val (offset, data) = chunkResult.getOrElse { error -> throw error }
            if (offset != startOffset + bytesWritten) {
                throw Exception("读取范围偏移不连续")
            }
            writeFully(data)
            bytesWritten += data.size
        }
        if (bytesWritten != requestSize) {
            throw Exception("读取的数据长度与请求范围不匹配")
        }
    }
}
