package com.folderspan.service.file

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class DeviceTransportPipelineConfig(
    val chunkSize: Int,
    val readParallelism: Int,
    val writeParallelism: Int,
    val queueDepth: Int,
) {
    constructor(
        chunkSize: Int,
        pipelineDepth: Int,
    ) : this(
        chunkSize = chunkSize,
        readParallelism = pipelineDepth,
        writeParallelism = pipelineDepth,
        queueDepth = pipelineDepth,
    )

    val pipelineDepth: Int
        get() = minOf(readParallelism, writeParallelism, queueDepth)

    init {
        require(chunkSize > 0) { "chunkSize must be positive" }
        require(readParallelism > 0) { "readParallelism must be positive" }
        require(writeParallelism > 0) { "writeParallelism must be positive" }
        require(queueDepth > 0) { "queueDepth must be positive" }
    }
}

internal data class DeviceTransportChunk(
    val index: Int,
    val startOffset: Long,
    val endOffset: Long,
    val bytes: ByteArray,
) {
    val size: Int
        get() = bytes.size
}

internal data class DeviceTransportProgress(
    val transferredBytes: Long,
    val completedChunks: Int,
    val totalChunks: Int,
)

/**
 * 单次设备传输允许登记的最大分片数。
 *
 * 该上限同时约束恢复 checkpoint、并发完成状态和分片派发次数，避免远端声明的文件大小
 * 在收到任何文件数据前驱动与声明值成比例的超大内存分配。
 */
internal const val MAX_DEVICE_TRANSPORT_CHUNKS: Int = 1_000_000

internal fun calculateDeviceTransportChunkCount(
    totalBytes: Long,
    chunkSize: Int,
): Int {
    require(totalBytes >= 0L) { "totalBytes must be non-negative" }
    require(chunkSize > 0) { "chunkSize must be positive" }
    if (totalBytes == 0L) return 1

    val chunkSizeLong = chunkSize.toLong()
    // 使用减法形式的向上取整，避免 totalBytes + chunkSize - 1 在 Long 边界溢出。
    val chunkCount = ((totalBytes - 1L) / chunkSizeLong) + 1L
    require(chunkCount <= MAX_DEVICE_TRANSPORT_CHUNKS.toLong()) {
        "device transfer exceeds the configured chunk-count limit"
    }
    return chunkCount.toInt()
}

internal fun calculateDeviceTransportRange(
    chunkIndex: Int,
    totalBytes: Long,
    chunkSize: Int,
): Pair<Long, Long> {
    require(chunkIndex >= 0) { "chunkIndex must be non-negative" }
    require(totalBytes >= 0L) { "totalBytes must be non-negative" }
    require(chunkSize > 0) { "chunkSize must be positive" }

    val startOffset = chunkIndex.toLong() * chunkSize.toLong()
    val endOffset = minOf(startOffset + chunkSize.toLong(), totalBytes)
    require(startOffset <= totalBytes) { "chunk start exceeds total bytes" }
    return startOffset to endOffset
}

internal suspend fun runDeviceTransportPipeline(
    totalBytes: Long,
    config: DeviceTransportPipelineConfig,
    readChunk: suspend (index: Int, startOffset: Long, endOffset: Long) -> Result<ByteArray>,
    writeChunk: suspend (DeviceTransportChunk) -> Result<Boolean>,
    onChunkCommitted: suspend (DeviceTransportProgress) -> Unit = {},
): Result<Long> {
    if (totalBytes < 0L) {
        return Result.failure(IllegalArgumentException("totalBytes must be non-negative"))
    }
    if (totalBytes == 0L) return Result.success(0L)

    return runCatching {
        coroutineScope {
            val totalChunks = calculateDeviceTransportChunkCount(totalBytes, config.chunkSize)
            val readWorkerCount = minOf(config.readParallelism, totalChunks).coerceAtLeast(1)
            val writeWorkerCount = minOf(config.writeParallelism, totalChunks).coerceAtLeast(1)
            val queueCapacity = minOf(config.queueDepth, totalChunks).coerceAtLeast(1)
            val chunkIndexes = Channel<Int>(capacity = readWorkerCount)
            val chunkQueue = Channel<DeviceTransportChunk>(capacity = queueCapacity)
            val progressMutex = Mutex()
            var transferredBytes = 0L
            var completedChunks = 0

            val readers = List(readWorkerCount) {
                launch(Dispatchers.Default) {
                    for (chunkIndex in chunkIndexes) {
                        val (startOffset, endOffset) = calculateDeviceTransportRange(
                            chunkIndex = chunkIndex,
                            totalBytes = totalBytes,
                            chunkSize = config.chunkSize,
                        )
                        val expectedSize = (endOffset - startOffset).coerceAtLeast(0L)
                        val bytes = readChunk(chunkIndex, startOffset, endOffset).getOrElse { error ->
                            throw error
                        }
                        if (bytes.size.toLong() != expectedSize) {
                            throw IllegalStateException("读取的数据长度与请求范围不匹配")
                        }
                        chunkQueue.send(
                            DeviceTransportChunk(
                                index = chunkIndex,
                                startOffset = startOffset,
                                endOffset = endOffset,
                                bytes = bytes,
                            )
                        )
                    }
                }
            }

            val readerCloser = launch(Dispatchers.Default) {
                readers.joinAll()
                chunkQueue.close()
            }

            val writers = List(writeWorkerCount) {
                launch(Dispatchers.Default) {
                    for (chunk in chunkQueue) {
                        val writeResult = writeChunk(chunk)
                        if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                            throw (writeResult.exceptionOrNull() ?: IllegalStateException("写入失败"))
                        }
                        progressMutex.withLock {
                            transferredBytes += chunk.size.toLong()
                            completedChunks += 1
                            onChunkCommitted(
                                DeviceTransportProgress(
                                    transferredBytes = transferredBytes,
                                    completedChunks = completedChunks,
                                    totalChunks = totalChunks,
                                )
                            )
                        }
                    }
                }
            }

            try {
                repeat(totalChunks) { chunkIndex ->
                    chunkIndexes.send(chunkIndex)
                }
            } finally {
                chunkIndexes.close()
            }

            writers.joinAll()
            readerCloser.join()
            transferredBytes
        }
    }
}
