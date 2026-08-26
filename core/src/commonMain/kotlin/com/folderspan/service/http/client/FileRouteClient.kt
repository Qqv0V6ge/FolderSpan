package com.folderspan.service.http.client

import com.folderspan.utils.FileAccessPermission
import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.exception.DeviceCopyUnsupportedException
import com.folderspan.service.data.*
import com.folderspan.service.file.DeviceFileClient
import com.folderspan.service.http.archive.*
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_BUFFER_BYTES
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_RANGE_BYTES
import com.folderspan.service.operation.HttpTransferStatus
import com.folderspan.service.operation.HttpTransferStatusCache
import com.folderspan.service.operation.HttpTransferStatusHeaders
import com.folderspan.ui.state.main.isTaskLevelTransferFailure
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.ProtoBufCodec
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.*
import io.ktor.util.date.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.EOFException
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.milliseconds

private const val DEVICE_COPY_LONG_STREAM_TIMEOUT_MS = 120_000L
private const val DEVICE_COPY_STREAM_TIMEOUT_MS = 30_000L
private const val DEVICE_COPY_BLOCK_TIMEOUT_MS = 20_000L
private const val DEVICE_COPY_WRITE_BLOCK_SOCKET_TIMEOUT_MS = 60_000L
private const val DEVICE_COPY_WRITE_BLOCK_MAX_ATTEMPTS = 2
private const val DEVICE_COPY_WRITE_BLOCK_RETRY_DELAY_MS = 250L
private const val FOLDER_CREATE_MAX_ATTEMPTS = 2
private const val FOLDER_CREATE_RETRY_DELAY_MS = 250L

private fun Throwable.isRetryableWriteBlockError(): Boolean {
    var current: Throwable? = this
    while (current != null) {
        if (current is HttpRequestTimeoutException) return true
        val message = current.message.orEmpty().lowercase()
        if (message.contains("timeout") || message.contains("timed out")) return true
        current = current.cause
    }
    return false
}

private data class ArchiveUploadStreamItem(
    val entry: FolderSpanArchiveEntryRequest,
    val headerBytes: ByteArray,
)

private data class ArchiveUploadStreamPlan(
    val items: List<ArchiveUploadStreamItem>,
    val contentLength: Long,
    val completedRelativePaths: Set<String>,
) {
    fun toOutgoingContent(): OutgoingContent.WriteChannelContent {
        return object : OutgoingContent.WriteChannelContent() {
            override val contentLength: Long = this@ArchiveUploadStreamPlan.contentLength

            override suspend fun writeTo(channel: ByteWriteChannel) {
                channel.writeFully(FolderSpanArchiveCodec.MAGIC)
                items.forEach { item ->
                    channel.writeFully(FolderSpanArchiveCodec.headerLengthBytes(item.headerBytes.size))
                    channel.writeFully(item.headerBytes)
                    if (!item.entry.directory) {
                        var writtenBytes = 0L
                        FileUtils.readFileRangeChunks(FileAccessPermission.Allowed,
                            path = item.entry.sourcePath,
                            start = 0L,
                            end = item.entry.size,
                            chunkSize = FOLDER_SPAN_ARCHIVE_BUFFER_BYTES.toLong(),
                        ).collect { result ->
                            val (_, chunk) = result.getOrElse { error -> throw error }
                            if (chunk.isEmpty()) return@collect
                            channel.writeFully(chunk)
                            writtenBytes += chunk.size
                        }
                        if (writtenBytes != item.entry.size) {
                            throw IllegalStateException(
                                "本地文件读取长度不匹配: path=${item.entry.sourcePath}, " +
                                    "expect=${item.entry.size}, actual=$writtenBytes"
                            )
                        }
                    }
                }
                channel.writeFully(FolderSpanArchiveCodec.headerLengthBytes(0))
            }
        }
    }

    companion object {
        fun from(entries: List<FolderSpanArchiveEntryRequest>): ArchiveUploadStreamPlan {
            var contentLength = FolderSpanArchiveCodec.MAGIC.size.toLong() + 4L
            val completed = linkedSetOf<String>()
            val items = entries.map { entry ->
                val relativePath = FolderSpanArchiveCodec.normalizeRelativePath(entry.relativePath)
                val headerBytes = FolderSpanArchiveCodec.encodeHeader(
                    FolderSpanArchiveEntryHeader(
                        relativePath = relativePath,
                        kind = if (entry.directory) FolderSpanArchiveEntryKind.Directory else FolderSpanArchiveEntryKind.File,
                        size = if (entry.directory) 0L else entry.size,
                        modifiedTimeMillis = entry.modifiedTimeMillis,
                        hidden = entry.hidden,
                        mimeType = entry.mimeType,
                    )
                )
                contentLength += 4L + headerBytes.size + if (entry.directory) 0L else entry.size
                completed += relativePath
                ArchiveUploadStreamItem(
                    entry = entry.copy(relativePath = relativePath),
                    headerBytes = headerBytes,
                )
            }
            return ArchiveUploadStreamPlan(
                items = items,
                contentLength = contentLength,
                completedRelativePaths = completed,
            )
        }
    }
}

class FileRouteClient(
    private val httpClient: HttpClient,
    private val manager: HttpRouteClientManager
) : DeviceFileClient {
    private val transferStatusCache = HttpTransferStatusCache()
    private val transferPlanner = AdaptiveHttpTransferPlanner()
    private val transferPlannerMutex = Mutex()

    override fun transferStatus(): HttpTransferStatus = transferStatusCache.current()

    private fun updateTransferStatus(response: HttpResponse) {
        HttpTransferStatusHeaders.parse { name -> response.headers[name] }?.let { status ->
            transferStatusCache.update(status)
        }
    }

    private fun verifyPlainByteStream(response: HttpResponse, expectedPlainLength: Long) {
        val contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (contentLength != null && contentLength != expectedPlainLength) {
            throw Exception("读取长度不匹配: expect=$expectedPlainLength, header=$contentLength")
        }
    }

    private suspend fun currentTransferPlan(): AdaptiveHttpTransferPlan =
        transferPlannerMutex.withLock {
            transferPlanner.plan(transferStatus())
        }

    internal suspend fun adaptiveTransferPlan(): AdaptiveHttpTransferPlan =
        currentTransferPlan()

    private suspend fun recordTransferSuccess(bytesTransferred: Long, durationMillis: Long) {
        transferPlannerMutex.withLock {
            transferPlanner.recordSuccess(bytesTransferred, durationMillis)
        }
    }

    private suspend fun recordTransferFailure(error: Throwable) {
        transferPlannerMutex.withLock {
            if (transferStatus().busy) {
                transferPlanner.recordBusy()
            }
            transferPlanner.recordFailure(error)
        }
    }

    override suspend fun copyPath(
        srcPath: String,
        destPath: String,
        onProgress: (suspend (CopyPathProgress) -> Unit)?,
        requestId: String?,
    ): Result<Boolean> {
        return copyPath(srcPath = srcPath, destPath = destPath, onProgress = onProgress, requestId = requestId, batchId = null)
    }

    override suspend fun renames(renameInfos: List<RenameInfo>): Result<List<Result<Boolean>>> {
        return renames(renameInfos = renameInfos, requestId = null, batchId = null)
    }

    suspend fun renames(
        renameInfos: List<RenameInfo>,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<Result<Boolean>>> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("重命名请求（客户端）: count=${renameInfos.size}")
            val response = httpClient.post("/api/files/rename") {
                setFolderSpanRequestBody(ProtoBufCodec.encode(RenameRequest(renameInfos)), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("重命名失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val list = decodeHttpSuccessBody<List<SerializableResult>>(bytes)
                .map { result -> result.toResult<Boolean>() }
            LogKit.d("重命名响应: count=${list.size}")
            Result.success(list)
            } catch (e: Exception) {
            LogKit.e("重命名异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun createFolders(paths: List<String>): Result<List<Result<Boolean>>> {
        return createFolders(infos = paths, requestId = null, batchId = null)
    }

    suspend fun createFolders(
        infos: List<String>,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<Result<Boolean>>> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            var attempt = 1
            var finalResult: Result<List<Result<Boolean>>>? = null
            while (finalResult == null) {
                try {
                    val response = httpClient.post("/api/files/create-folder") {
                        setFolderSpanRequestBody(
                            ProtoBufCodec.encode(CreateFolderRequest(infos)),
                            manager.encryptedHttpTransport,
                        )
                    }
                    updateTransferStatus(response)

                    if (!response.status.isSuccess()) {
                        val error = readHttpResponseException(response)
                        LogKit.w("创建文件夹失败: HTTP ${response.status.value} ${error.message}")
                        throw error
                    }

                    val bytes = response.folderSpanBodyBytes()
                    val list = decodeHttpSuccessBody<List<SerializableResult>>(bytes)
                        .map { result -> result.toResult<Boolean>() }
                    finalResult = Result.success(list)
                } catch (e: Exception) {
                    if (attempt < FOLDER_CREATE_MAX_ATTEMPTS && e.isRetryableDeviceConnectionError()) {
                        LogKit.w(
                            "创建文件夹请求发生瞬时连接异常，准备重试: " +
                                "count=${infos.size}, attempt=$attempt/$FOLDER_CREATE_MAX_ATTEMPTS, error=${e.message}"
                        )
                        delay((FOLDER_CREATE_RETRY_DELAY_MS * attempt).milliseconds)
                        attempt++
                        continue
                    }
                    if (e is CancellationException) {
                        LogKit.w("创建文件夹请求已终止: ${e.message}")
                    } else {
                        LogKit.e("创建文件夹异常: ${e.message}", e)
                    }
                    finalResult = Result.failure(e)
                }
            }
            finalResult
        }
    }

    suspend fun copyPath(
        srcPath: String,
        destPath: String,
        onProgress: (suspend (CopyPathProgress) -> Unit)? = null,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<Boolean> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
                LogKit.i("设备内复制（客户端）: src=$srcPath, dest=$destPath")
                val statement = httpClient.preparePost("/api/files/copy") {
                    timeout {
                        requestTimeoutMillis = DEVICE_COPY_STREAM_TIMEOUT_MS
                        connectTimeoutMillis = DEVICE_COPY_BLOCK_TIMEOUT_MS
                        socketTimeoutMillis = DEVICE_COPY_STREAM_TIMEOUT_MS
                    }
                    headers {
                        append(HttpHeaders.Accept, ContentType.Application.OctetStream.toString())
                    }
                    setFolderSpanRequestBody(
                        ProtoBufCodec.encode(CopyPathRequest(srcPath, destPath, resolveRequiredCopyRequestId(requestId))),
                        manager.encryptedHttpTransport
                    )
                }

                statement.execute { response ->
                    updateTransferStatus(response)
                    if (!response.status.isSuccess()) {
                        val error = when (response.status) {
                            HttpStatusCode.NotFound,
                            HttpStatusCode.MethodNotAllowed,
                            HttpStatusCode.NotImplemented -> DeviceCopyUnsupportedException(
                                "当前设备不支持设备内直接复制: HTTP ${response.status.value}"
                            )

                            else -> readHttpResponseException(response)
                        }
                        LogKit.w("设备内复制失败: HTTP ${response.status.value} ${error.message}")
                        throw error
                    }

                    var terminal: CopyPathProgress? = null
                    val channel = response.bodyAsChannel()
                    while (true) {
                        val size = try {
                            channel.readInt()
                        } catch (_: EOFException) {
                            break
                        } catch (e: Throwable) {
                            if (channel.isClosedForRead) break else throw e
                        }
                        if (size <= 0) continue

                        val progressBytes = ByteArray(size)
                        channel.readFully(progressBytes, 0, size)
                        val progress = ProtoBufCodec.decode<CopyPathProgress>(progressBytes)
                        onProgress?.invoke(progress)
                        if (progress.done) {
                            terminal = progress
                        }
                    }

                    val terminalEvent = terminal ?: throw Exception("复制进度中断")
                    if (!terminalEvent.success) {
                        throw Exception(terminalEvent.message.ifBlank { "复制失败" })
                    }
                    LogKit.d("设备内复制完成: success=true")
                    Result.success(true)
                }
            } catch (e: Exception) {
                LogKit.e("设备内复制异常: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    override suspend fun controlCopy(
        requestId: String,
        action: CopyPathControlAction,
    ): Result<Boolean> {
        return manager.requestRegistry.trackResult {
            try {
                val response = httpClient.post("/api/files/copy-control") {
                    setFolderSpanRequestBody(
                        ProtoBufCodec.encode(CopyPathControlRequest(requestId, action)),
                        manager.encryptedHttpTransport
                    )
                }

                if (!response.status.isSuccess()) {
                    val error = readHttpResponseException(response)
                    LogKit.w("设备复制控制失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                val bytes = response.folderSpanBodyBytes()
                val success = decodeHttpSuccessBody<Boolean>(bytes)
                Result.success(success)
            } catch (e: Exception) {
                LogKit.e("设备复制控制异常: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    override suspend fun deletes(paths: List<String>): Result<List<Result<Boolean>>> {
        return deletes(paths = paths, requestId = null, batchId = null)
    }

    suspend fun deletes(
        paths: List<String>,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<Result<Boolean>>> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("删除（客户端）: count=${paths.size}")
            val response = httpClient.post("/api/files/delete") {
                setFolderSpanRequestBody(ProtoBufCodec.encode(DeleteRequest(paths)), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("删除失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val list = decodeHttpSuccessBody<List<SerializableResult>>(bytes)
                .map { result -> result.toResult<Boolean>() }
            LogKit.d("删除响应: count=${list.size}")
            Result.success(list)
            } catch (e: Exception) {
            LogKit.e("删除异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun writeBytes(
        fileSize: Long,
        blockIndex: Long,
        blockLength: Long,
        path: String,
        byteArray: ByteArray,
        startOffset: Long,
    ): Result<Boolean> {
        return writeBytes(
            fileSize = fileSize,
            blockIndex = blockIndex,
            blockLength = blockLength,
            path = path,
            byteArray = byteArray,
            startOffset = startOffset,
            requestId = null,
            batchId = null,
        )
    }

    suspend fun writeBytes(
        fileSize: Long,
        blockIndex: Long,
        blockLength: Long,
        path: String,
        byteArray: ByteArray,
        startOffset: Long,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<Boolean> {
        suspend fun execute(): Result<Boolean> {
            return try {
                if (byteArray.size.toLong() != blockLength) {
                    throw IllegalArgumentException("写入数据大小与声明块长度不匹配")
                }
                if (blockLength > DEVICE_DIRECT_MAX_LENGTH.toLong()) {
                    throw IllegalArgumentException("写入范围超过设备直连单块限制: $DEVICE_DIRECT_MAX_LENGTH")
                }
                val encodedFileSize = when {
                    fileSize <= Int.MAX_VALUE.toLong() -> fileSize
                    else -> Int.MAX_VALUE.toLong()
                }
                val metadata = WriteBytesStreamRequest(
                    fileSize = encodedFileSize,
                    blockIndex = blockIndex,
                    blockLength = blockLength,
                    path = path,
                    actualFileSizeText = fileSize.toString(),
                    blockStartOffset = startOffset,
                )
                var attempt = 0
                var lastFailure: Exception? = null
                while (attempt < DEVICE_COPY_WRITE_BLOCK_MAX_ATTEMPTS) {
                    attempt += 1
                    try {
                        val response = httpClient.post("/api/files/write-bytes") {
                            timeout {
                                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                                connectTimeoutMillis = DEVICE_COPY_BLOCK_TIMEOUT_MS
                                socketTimeoutMillis = DEVICE_COPY_WRITE_BLOCK_SOCKET_TIMEOUT_MS
                            }
                            contentType(ContentType.Application.OctetStream)
                            accept(ContentType.Application.ProtoBuf)
                            val encodedMetadata = Base64.encode(ProtoBufCodec.encode(metadata))
                            header(WRITE_BYTES_STREAM_REQUEST_HEADER, encodedMetadata)
                            setFolderSpanRequestBody(byteArray, manager.encryptedHttpTransport)
                        }

                        if (!response.status.isSuccess()) {
                            updateTransferStatus(response)
                            val error = readHttpResponseException(response)
                            LogKit.w("写入块失败: HTTP ${response.status.value} ${error.message}")
                            throw error
                        }

                        updateTransferStatus(response)
                        val bytes = response.folderSpanBodyBytes()
                        val ok = decodeHttpSuccessBody<Boolean>(bytes)
                        if (!ok) LogKit.w("写入块返回失败: path=$path, idx=$blockIndex")
                        return Result.success(ok)
                    } catch (e: Exception) {
                        lastFailure = e
                        if (attempt < DEVICE_COPY_WRITE_BLOCK_MAX_ATTEMPTS && e.isRetryableWriteBlockError()) {
                            LogKit.w(
                                "写入块超时，准备重试: path=$path, idx=$blockIndex, " +
                                    "offset=$startOffset, attempt=$attempt/$DEVICE_COPY_WRITE_BLOCK_MAX_ATTEMPTS, " +
                                    "error=${e.message}"
                            )
                            delay((DEVICE_COPY_WRITE_BLOCK_RETRY_DELAY_MS * attempt).milliseconds)
                            continue
                        }
                        throw e
                    }
                }
                Result.failure(lastFailure ?: Exception("写入块失败"))
            } catch (e: Exception) {
                if (e.isTaskLevelTransferFailure()) {
                    LogKit.w("写入块中止: ${e.message}")
                } else {
                    LogKit.e("写入块异常: ${e.message}", e)
                }
                Result.failure(e)
            }
        }

        if (requestId.isNullOrBlank() && batchId.isNullOrBlank()) {
            return execute()
        }
        return manager.requestRegistry.trackResult(requestId, batchId) {
            execute()
        }
    }

    suspend fun streamUploadRangeFromLocal(
        sourcePath: String,
        destinationPath: String,
        fileSize: Long,
        sourceOffset: Long,
        destinationOffset: Long,
        expectedBytes: Long,
        requestId: String? = null,
        batchId: String? = null,
        onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit,
    ): Result<Boolean> {
        suspend fun execute(): Result<Boolean> {
            return try {
                if (sourceOffset < 0L || destinationOffset < 0L || expectedBytes < 0L) {
                    throw IllegalArgumentException("上传范围无效")
                }
                if (destinationOffset + expectedBytes > fileSize) {
                    throw IllegalArgumentException("上传范围超过文件大小")
                }
                if (expectedBytes > DEVICE_DIRECT_STREAM_RANGE_BYTES.toLong()) {
                    throw IllegalArgumentException("流式写入范围超过设备直连长流限制: $DEVICE_DIRECT_STREAM_RANGE_BYTES")
                }
                val encodedFileSize = when {
                    fileSize <= Int.MAX_VALUE.toLong() -> fileSize
                    else -> Int.MAX_VALUE.toLong()
                }
                val metadata = WriteBytesStreamRequest(
                    fileSize = encodedFileSize,
                    blockIndex = 0L,
                    blockLength = expectedBytes,
                    path = destinationPath,
                    actualFileSizeText = fileSize.toString(),
                    blockStartOffset = destinationOffset,
                )
                val encodedMetadata = Base64.encode(ProtoBufCodec.encode(metadata))
                val uploadContent = object : OutgoingContent.WriteChannelContent() {
                    override val contentLength: Long = expectedBytes

                    override suspend fun writeTo(channel: ByteWriteChannel) {
                        var writtenBytes = 0L
                        FileUtils.readFileRangeChunks(FileAccessPermission.Allowed,
                            path = sourcePath,
                            start = sourceOffset,
                            end = sourceOffset + expectedBytes,
                            chunkSize = DEVICE_DIRECT_STREAM_BUFFER_BYTES.toLong(),
                        ).collect { result ->
                            val (offset, chunk) = result.getOrElse { error -> throw error }
                            val expectedOffset = sourceOffset + writtenBytes
                            if (offset != expectedOffset) {
                                throw IllegalStateException("上传读取范围偏移不连续")
                            }
                            if (chunk.isEmpty()) return@collect
                            channel.writeFully(chunk)
                            onBytesWritten(destinationOffset + writtenBytes, chunk.size)
                            writtenBytes += chunk.size
                        }
                        if (writtenBytes != expectedBytes) {
                            throw IllegalStateException("上传读取长度不匹配: expect=$expectedBytes, actual=$writtenBytes")
                        }
                    }
                }
                val plan = currentTransferPlan()
                val startedAt = getTimeMillis()
                val response = httpClient.post("/api/files/stream-upload") {
                    timeout {
                        requestTimeoutMillis = maxOf(DEVICE_COPY_LONG_STREAM_TIMEOUT_MS, plan.requestTimeoutMillis)
                        connectTimeoutMillis = DEVICE_COPY_BLOCK_TIMEOUT_MS
                        socketTimeoutMillis = maxOf(DEVICE_COPY_LONG_STREAM_TIMEOUT_MS, plan.requestTimeoutMillis)
                    }
                    contentType(ContentType.Application.OctetStream)
                    accept(ContentType.Application.ProtoBuf)
                    header(WRITE_BYTES_STREAM_REQUEST_HEADER, encodedMetadata)
                    setBody(uploadContent)
                }

                if (!response.status.isSuccess()) {
                    updateTransferStatus(response)
                    val error = readHttpResponseException(response)
                    LogKit.w("长流上传范围失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                updateTransferStatus(response)
                val ok = decodeHttpSuccessBody<Boolean>(response.folderSpanBodyBytes())
                if (!ok) LogKit.w("长流上传范围返回失败: path=$destinationPath, offset=$destinationOffset")
                if (ok) recordTransferSuccess(expectedBytes, getTimeMillis() - startedAt)
                Result.success(ok)
            } catch (e: Exception) {
                recordTransferFailure(e)
                if (e.isTaskLevelTransferFailure()) {
                    LogKit.w("长流上传范围中止: ${e.message}")
                } else {
                    LogKit.e("长流上传范围异常: ${e.message}", e)
                }
                Result.failure(e)
            }
        }

        if (requestId.isNullOrBlank() && batchId.isNullOrBlank()) {
            return execute()
        }
        return manager.requestRegistry.trackResult(requestId, batchId) {
            execute()
        }
    }

    override suspend fun readBytes(
        path: String,
        startOffset: Long,
        endOffset: Long,
    ): Result<ByteArray> {
        return readBytes(path = path, startOffset = startOffset, endOffset = endOffset, requestId = null, batchId = null)
    }

    suspend fun readBytes(
        path: String,
        startOffset: Long,
        endOffset: Long,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<ByteArray> {
        suspend fun execute(): Result<ByteArray> =
            try {
                val expectedSize = (endOffset - startOffset).coerceAtLeast(0L)
                if (expectedSize > DEVICE_DIRECT_MAX_LENGTH.toLong()) {
                    throw Exception("读取范围超过设备直连单块限制: $DEVICE_DIRECT_MAX_LENGTH")
                }
                val plan = currentTransferPlan()
                val startedAt = getTimeMillis()
                val response = httpClient.post("/api/files/read-bytes") {
                    timeout {
                        requestTimeoutMillis = plan.requestTimeoutMillis
                        connectTimeoutMillis = plan.requestTimeoutMillis
                        socketTimeoutMillis = plan.requestTimeoutMillis
                    }
                    accept(ContentType.Application.OctetStream)
                    setFolderSpanRequestBody(
                        ProtoBufCodec.encode(ReadBytesRequest(path, startOffset, endOffset)),
                        manager.encryptedHttpTransport
                    )
                }

                if (!response.status.isSuccess()) {
                    updateTransferStatus(response)
                    val error = readHttpResponseException(response)
                    LogKit.w("读取范围失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                updateTransferStatus(response)
                verifyPlainByteStream(response, expectedSize)
                val data = ByteArray(expectedSize.toInt())
                val channel = response.bodyAsChannel()
                channel.readHttpRawByteRangeInto(
                    expectedLength = expectedSize,
                    target = data,
                    endOfStreamMessage = "文件字节流提前结束",
                )
                recordTransferSuccess(expectedSize, getTimeMillis() - startedAt)
                Result.success(data)
            } catch (e: Exception) {
                recordTransferFailure(e)
                LogKit.e("读取范围异常: ${e.message}", e)
                Result.failure(e)
            }

        if (requestId.isNullOrBlank() && batchId.isNullOrBlank()) {
            return execute()
        }
        return manager.requestRegistry.trackResult(requestId, batchId) {
            execute()
        }
    }

    suspend fun downloadBytesToFile(
        remotePath: String,
        startOffset: Long,
        endOffset: Long,
        localPath: String,
        fileSize: Long,
        localOffset: Long,
        requestId: String? = null,
        batchId: String? = null,
        onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit,
    ): Result<Boolean> {
        suspend fun execute(): Result<Boolean> =
            try {
                val expectedSize = (endOffset - startOffset).coerceAtLeast(0L)
                if (expectedSize > DEVICE_DIRECT_MAX_LENGTH.toLong()) {
                    throw Exception("读取范围超过设备直连单块限制: $DEVICE_DIRECT_MAX_LENGTH")
                }
                val plan = currentTransferPlan()
                val startedAt = getTimeMillis()
                val response = httpClient.post("/api/files/read-bytes") {
                    timeout {
                        requestTimeoutMillis = plan.requestTimeoutMillis
                        connectTimeoutMillis = plan.requestTimeoutMillis
                        socketTimeoutMillis = plan.requestTimeoutMillis
                    }
                    accept(ContentType.Application.OctetStream)
                    setFolderSpanRequestBody(
                        ProtoBufCodec.encode(ReadBytesRequest(remotePath, startOffset, endOffset)),
                        manager.encryptedHttpTransport
                    )
                }

                if (!response.status.isSuccess()) {
                    updateTransferStatus(response)
                    val error = readHttpResponseException(response)
                    LogKit.w("下载范围流写失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                updateTransferStatus(response)
                verifyPlainByteStream(response, expectedSize)
                val data = ByteArray(expectedSize.toInt())
                val channel = response.bodyAsChannel()
                channel.readHttpRawByteRangeInto(
                    expectedLength = expectedSize,
                    target = data,
                    endOfStreamMessage = "文件字节流提前结束",
                )
                val write = FileUtils.writeBytes(FileAccessPermission.Allowed,
                    path = localPath,
                    fileSize = fileSize,
                    data = data,
                    offset = localOffset,
                )
                if (write.isFailure || !write.getOrDefault(false)) {
                    throw write.exceptionOrNull() ?: Exception("写入失败")
                }
                onBytesWritten(localOffset, data.size)
                recordTransferSuccess(expectedSize, getTimeMillis() - startedAt)
                Result.success(true)
            } catch (e: Exception) {
                recordTransferFailure(e)
                LogKit.e("下载范围流写异常: ${e.message}", e)
                Result.failure(e)
            }

        if (requestId.isNullOrBlank() && batchId.isNullOrBlank()) {
            return execute()
        }
        return manager.requestRegistry.trackResult(requestId, batchId) {
            execute()
        }
    }

    override suspend fun downloadRangeToFile(
        remotePath: String,
        startOffset: Long,
        endOffset: Long,
        localPath: String,
        fileSize: Long,
        localOffset: Long,
        onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit,
    ): Result<Boolean> = downloadRangeToFile(
        remotePath = remotePath,
        startOffset = startOffset,
        endOffset = endOffset,
        localPath = localPath,
        fileSize = fileSize,
        localOffset = localOffset,
        requestId = null,
        batchId = null,
        onBytesWritten = onBytesWritten,
    )

    suspend fun downloadRangeToFile(
        remotePath: String,
        startOffset: Long,
        endOffset: Long,
        localPath: String,
        fileSize: Long,
        localOffset: Long = startOffset,
        requestId: String? = null,
        batchId: String? = null,
        onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit,
    ): Result<Boolean> {
        val expectedSize = (endOffset - startOffset).coerceAtLeast(0L)
        return when (selectDeviceDirectDownloadToFileRoute(expectedSize)) {
            DeviceDirectReadRoute.ReadBytes -> downloadBytesToFile(
                remotePath = remotePath,
                startOffset = startOffset,
                endOffset = endOffset,
                localPath = localPath,
                fileSize = fileSize,
                localOffset = localOffset,
                requestId = requestId,
                batchId = batchId,
                onBytesWritten = onBytesWritten,
            )
            DeviceDirectReadRoute.StreamFile -> streamFileRangeToFile(
                remotePath = remotePath,
                startOffset = startOffset,
                endOffset = endOffset,
                localPath = localPath,
                fileSize = fileSize,
                localOffset = localOffset,
                requestId = requestId,
                batchId = batchId,
                onBytesWritten = onBytesWritten,
            )
        }
    }

    suspend fun streamFileRangeToFile(
        remotePath: String,
        startOffset: Long,
        endOffset: Long,
        localPath: String,
        fileSize: Long,
        localOffset: Long = startOffset,
        requestId: String? = null,
        batchId: String? = null,
        onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit,
    ): Result<Boolean> {
        suspend fun execute(): Result<Boolean> {
            val expectedSize = (endOffset - startOffset).coerceAtLeast(0L)
            val plan = currentTransferPlan()
            val startedAt = getTimeMillis()
            val result = streamHttpRangeToFile(
                httpClient = httpClient,
                endpoint = "/api/files/stream-file",
                requestBody = ProtoBufCodec.encode(DeviceStreamFileRequest(remotePath, startOffset, endOffset)),
                expectedSize = expectedSize,
                maxExpectedSize = DEVICE_DIRECT_STREAM_RANGE_BYTES.toLong(),
                maxExpectedSizeError = "流式读取范围超过设备直连长流限制: $DEVICE_DIRECT_STREAM_RANGE_BYTES",
                localPath = localPath,
                fileSize = fileSize,
                localOffset = localOffset,
                bufferSize = DEVICE_DIRECT_STREAM_BUFFER_BYTES,
                requestTimeoutMs = maxOf(DEVICE_COPY_LONG_STREAM_TIMEOUT_MS, plan.requestTimeoutMillis),
                connectTimeoutMs = DEVICE_COPY_BLOCK_TIMEOUT_MS,
                socketTimeoutMs = maxOf(DEVICE_COPY_LONG_STREAM_TIMEOUT_MS, plan.requestTimeoutMillis),
                updateTransferStatus = ::updateTransferStatus,
                verifyByteStream = ::verifyPlainByteStream,
                encryptedTransport = manager.encryptedHttpTransport,
                failureLogMessage = { response, error ->
                    "长流下载范围失败: HTTP ${response.status.value} ${error.message}"
                },
                exceptionLogMessage = { error -> "长流下载范围异常: ${error.message}" },
                onBytesWritten = onBytesWritten,
            )
            if (result.isSuccess && result.getOrDefault(false)) {
                recordTransferSuccess(expectedSize, getTimeMillis() - startedAt)
            } else {
                result.exceptionOrNull()?.let { error -> recordTransferFailure(error) }
            }
            return result
        }

        if (requestId.isNullOrBlank() && batchId.isNullOrBlank()) {
            return execute()
        }
        return manager.requestRegistry.trackResult(requestId, batchId) {
            execute()
        }
    }

    internal suspend fun downloadArchiveToLocal(
        requestEntries: List<FolderSpanArchiveEntryRequest>,
        destinationRootPath: String,
        requestId: String? = null,
        batchId: String? = null,
        onEntryWritten: suspend (String) -> Unit = {},
    ): Result<Set<String>> {
        suspend fun execute(): Result<Set<String>> =
            try {
                val request = FolderSpanArchiveDownloadRequest(requestEntries)
                FolderSpanArchiveCodec.validateDownloadRequest(request)
                val startedAt = getTimeMillis()
                val expectedBytes = request.entries.sumOf { entry -> if (entry.directory) 0L else entry.size }
                val response = httpClient.post("/api/files/archive-download") {
                    timeout {
                        requestTimeoutMillis = DEVICE_COPY_LONG_STREAM_TIMEOUT_MS
                        connectTimeoutMillis = DEVICE_COPY_BLOCK_TIMEOUT_MS
                        socketTimeoutMillis = DEVICE_COPY_LONG_STREAM_TIMEOUT_MS
                    }
                    accept(ContentType.Application.OctetStream)
                    setFolderSpanRequestBody(
                        ProtoBufCodec.encode(request),
                        manager.encryptedHttpTransport,
                    )
                }

                if (!response.status.isSuccess()) {
                    updateTransferStatus(response)
                    val error = readHttpResponseException(response)
                    LogKit.w("批量小文件归档下载失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                updateTransferStatus(response)
                val completed = extractFolderSpanArchiveToLocal(
                    channel = response.bodyAsChannel(),
                    destinationRootPath = destinationRootPath,
                    onEntryWritten = onEntryWritten,
                )
                recordTransferSuccess(expectedBytes, getTimeMillis() - startedAt)
                Result.success(completed)
            } catch (e: Exception) {
                recordTransferFailure(e)
                LogKit.e("批量小文件归档下载异常: ${e.message}", e)
                Result.failure(e)
            }

        if (requestId.isNullOrBlank() && batchId.isNullOrBlank()) {
            return execute()
        }
        return manager.requestRegistry.trackResult(requestId, batchId) {
            execute()
        }
    }

    internal suspend fun uploadArchiveFromLocal(
        destinationRootPath: String,
        requestEntries: List<FolderSpanArchiveEntryRequest>,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<Set<String>> {
        suspend fun execute(): Result<Set<String>> =
            try {
                val request = FolderSpanArchiveDownloadRequest(requestEntries)
                FolderSpanArchiveCodec.validateDownloadRequest(request)
                val uploadPlan = ArchiveUploadStreamPlan.from(request.entries)
                val metadata = Base64.encode(
                    ProtoBufCodec.encode(FolderSpanArchiveUploadRequest(destinationRootPath))
                )
                val startedAt = getTimeMillis()
                val response = httpClient.post("/api/files/archive-upload") {
                    timeout {
                        requestTimeoutMillis = DEVICE_COPY_LONG_STREAM_TIMEOUT_MS
                        connectTimeoutMillis = DEVICE_COPY_BLOCK_TIMEOUT_MS
                        socketTimeoutMillis = DEVICE_COPY_LONG_STREAM_TIMEOUT_MS
                    }
                    contentType(ContentType.Application.OctetStream)
                    accept(ContentType.Application.ProtoBuf)
                    header(FOLDER_SPAN_ARCHIVE_UPLOAD_REQUEST_HEADER, metadata)
                    setBody(uploadPlan.toOutgoingContent())
                }

                if (!response.status.isSuccess()) {
                    updateTransferStatus(response)
                    val error = readHttpResponseException(response)
                    LogKit.w("批量小文件归档上传失败: HTTP ${response.status.value} ${error.message}")
                    throw error
                }

                updateTransferStatus(response)
                val ok = decodeHttpSuccessBody<Boolean>(response.folderSpanBodyBytes())
                if (!ok) throw Exception("批量小文件归档上传返回失败")
                recordTransferSuccess(
                    bytesTransferred = request.entries.sumOf { entry -> if (entry.directory) 0L else entry.size },
                    durationMillis = getTimeMillis() - startedAt,
                )
                Result.success(uploadPlan.completedRelativePaths)
            } catch (e: Exception) {
                recordTransferFailure(e)
                LogKit.e("批量小文件归档上传异常: ${e.message}", e)
                Result.failure(e)
            }

        if (requestId.isNullOrBlank() && batchId.isNullOrBlank()) {
            return execute()
        }
        return manager.requestRegistry.trackResult(requestId, batchId) {
            execute()
        }
    }

    override suspend fun getFileByPath(path: String): Result<FileSimpleInfo> {
        return getFileByPath(path = path, requestId = null, batchId = null)
    }

    suspend fun getFileByPath(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<FileSimpleInfo> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("按路径获取文件: $path")
            val response = httpClient.post("/api/files/get-file-by-path") {
                setFolderSpanRequestBody(ProtoBufCodec.encode(GetFileByPathRequest(path)), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("按路径获取文件失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val info = decodeHttpSuccessBody<FileSimpleInfo>(bytes)
            LogKit.d("按路径获取文件成功: ${info.name}")
            Result.success(info)
            } catch (e: Exception) {
            LogKit.e("按路径获取文件异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun getFileByPathAndName(path: String, name: String): Result<FileSimpleInfo> {
        return getFileByPathAndName(path = path, name = name, requestId = null, batchId = null)
    }

    suspend fun getFileByPathAndName(
        path: String,
        name: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<FileSimpleInfo> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("按路径+名称获取文件: $path/${name}")
            val response = httpClient.post("/api/files/get-file-by-path-and-name") {
                setFolderSpanRequestBody(
                    ProtoBufCodec.encode(GetFileByPathAndNameRequest(path, name)),
                    manager.encryptedHttpTransport
                )
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("按路径+名称获取文件失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val info = decodeHttpSuccessBody<FileSimpleInfo>(bytes)
            LogKit.d("按路径+名称获取文件成功: ${info.name}")
            Result.success(info)
            } catch (e: Exception) {
            LogKit.e("按路径+名称获取文件异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun getFileInfoByPath(path: String): Result<FileInfo> {
        return getFileInfoByPath(path = path, requestId = null, batchId = null)
    }

    suspend fun getFileInfoByPath(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<FileInfo> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("按路径获取文件信息: $path")
            val response = httpClient.post("/api/files/get-file-info-by-path") {
                setFolderSpanRequestBody(ProtoBufCodec.encode(GetFileByPathRequest(path)), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("按路径获取文件信息失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val info = decodeHttpSuccessBody<FileInfo>(bytes)
            LogKit.d("按路径获取文件信息成功: ${info.name}")
            Result.success(info)
            } catch (e: Exception) {
            LogKit.e("按路径获取文件信息异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun getFileInfoByPathAndName(path: String, name: String): Result<FileInfo> {
        return getFileInfoByPathAndName(path = path, name = name, requestId = null, batchId = null)
    }

    suspend fun getFileInfoByPathAndName(
        path: String,
        name: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<FileInfo> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("按路径+名称获取文件信息: $path/${name}")
            val response = httpClient.post("/api/files/get-file-info-by-path-and-name") {
                setFolderSpanRequestBody(
                    ProtoBufCodec.encode(GetFileByPathAndNameRequest(path, name)),
                    manager.encryptedHttpTransport
                )
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("按路径+名称获取文件信息失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val info = decodeHttpSuccessBody<FileInfo>(bytes)
            LogKit.d("按路径+名称获取文件信息成功: ${info.name}")
            Result.success(info)
            } catch (e: Exception) {
            LogKit.e("按路径+名称获取文件信息异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun createFiles(paths: List<String>): Result<List<Result<Boolean>>> {
        return createFiles(paths = paths, requestId = null, batchId = null)
    }

    suspend fun createFiles(
        paths: List<String>,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<Result<Boolean>>> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("创建文件（客户端）: count=${paths.size}")
            val response = httpClient.post("/api/files/create-file") {
                setFolderSpanRequestBody(ProtoBufCodec.encode(CreateFileRequest(paths)), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("创建文件失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val list = decodeHttpSuccessBody<List<SerializableResult>>(bytes)
                .map { result -> result.toResult<Boolean>() }
            LogKit.d("创建文件响应: count=${list.size}")
            Result.success(list)
            } catch (e: Exception) {
            LogKit.e("创建文件异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun readFileLines(path: String): Result<List<String>> {
        return readFileLines(path = path, requestId = null, batchId = null)
    }

    suspend fun readFileLines(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<String>> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("读取文件行（客户端）: path=$path")
            val request = ReadFileLinesRequest(path)
            val response = httpClient.post("/api/files/read-lines") {
                setFolderSpanRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                val error = readHttpResponseException(response)
                LogKit.w("读取文件行失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            val bytes = response.folderSpanBodyBytes()
            val lines = decodeHttpSuccessBody<List<String>>(bytes)
            LogKit.d("读取文件行成功: path=$path, lines=${lines.size}")
            Result.success(lines)
            } catch (e: Exception) {
            LogKit.e("读取文件行异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }

    override suspend fun appendToFile(path: String, content: String): Result<Boolean> {
        return appendToFile(path = path, content = content, requestId = null, batchId = null)
    }

    suspend fun appendToFile(
        path: String,
        content: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<Boolean> {
        return manager.requestRegistry.trackResult(requestId, batchId) {
            try {
            LogKit.i("追加文件内容（客户端）: path=$path, contentLength=${content.length}")
            val request = AppendToFileRequest(path, content)
            val response = httpClient.post("/api/files/append-content") {
                setFolderSpanRequestBody(ProtoBufCodec.encode(request), manager.encryptedHttpTransport)
            }

            if (!response.status.isSuccess()) {
                updateTransferStatus(response)
                val error = readHttpResponseException(response)
                LogKit.w("追加文件内容失败: HTTP ${response.status.value} ${error.message}")
                throw error
            }

            updateTransferStatus(response)
            val bytes = response.folderSpanBodyBytes()
            val success = decodeHttpSuccessBody<Boolean>(bytes)
            LogKit.d("追加文件内容成功: path=$path")
            Result.success(success)
            } catch (e: Exception) {
            LogKit.e("追加文件内容异常: ${e.message}", e)
            Result.failure(e)
        }
        }
    }
}
