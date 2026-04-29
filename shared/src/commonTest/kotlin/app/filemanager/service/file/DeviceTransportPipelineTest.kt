package app.filemanager.service.file

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class DeviceTransportPipelineTest {
    @Test
    fun pipelineTransfersAllBytesWithConcurrentWorkers() = runBlocking {
        val chunkSize = 1024
        val totalBytes = chunkSize * 6 + 137
        val source = ByteArray(totalBytes) { index -> (index % 251).toByte() }
        val target = ByteArray(totalBytes)
        val concurrencyMutex = Mutex()
        var activeReads = 0
        var maxActiveReads = 0
        var activeWrites = 0
        var maxActiveWrites = 0

        val result = runDeviceTransportPipeline(
            totalBytes = totalBytes.toLong(),
            config = DeviceTransportPipelineConfig(
                chunkSize = chunkSize,
                pipelineDepth = 4,
            ),
            readChunk = { _, startOffset, endOffset ->
                concurrencyMutex.withLock {
                    activeReads += 1
                    maxActiveReads = maxOf(maxActiveReads, activeReads)
                }
                try {
                    delay(20.milliseconds)
                    Result.success(source.copyOfRange(startOffset.toInt(), endOffset.toInt()))
                } finally {
                    concurrencyMutex.withLock {
                        activeReads -= 1
                    }
                }
            },
            writeChunk = { chunk ->
                concurrencyMutex.withLock {
                    activeWrites += 1
                    maxActiveWrites = maxOf(maxActiveWrites, activeWrites)
                }
                try {
                    delay(20.milliseconds)
                    chunk.bytes.copyInto(target, destinationOffset = chunk.startOffset.toInt())
                    Result.success(true)
                } finally {
                    concurrencyMutex.withLock {
                        activeWrites -= 1
                    }
                }
            }
        )

        assertTrue(result.isSuccess)
        assertContentEquals(source, target)
        assertTrue(maxActiveReads > 1, "expected concurrent reads, actual=$maxActiveReads")
        assertTrue(maxActiveWrites > 1, "expected concurrent writes, actual=$maxActiveWrites")
    }

    @Test
    fun pipelineFailsWhenReadChunkLengthMismatchesRequestedRange() = runBlocking {
        val result = runDeviceTransportPipeline(
            totalBytes = 4096L,
            config = DeviceTransportPipelineConfig(
                chunkSize = 1024,
                pipelineDepth = 2,
            ),
            readChunk = { index, _, _ ->
                if (index == 1) {
                    Result.success(ByteArray(128))
                } else {
                    Result.success(ByteArray(1024))
                }
            },
            writeChunk = {
                Result.success(true)
            }
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("长度") == true)
    }
}
