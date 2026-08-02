package com.folderspan.ui.state.main

import com.folderspan.service.file.MAX_DEVICE_TRANSPORT_CHUNKS
import com.folderspan.service.operation.OperationParallelismConfig
import com.folderspan.test.runSuspendTest
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

class TaskFileTransferRecoveryTest {
    @Test
    fun pendingChunkIndexesExposeLazyBoundaryView() {
        val completedChunks = 3
        val indexes = pendingTransferChunkIndexes(
            completedChunks = completedChunks,
            totalChunks = MAX_DEVICE_TRANSPORT_CHUNKS,
        )

        assertEquals(MAX_DEVICE_TRANSPORT_CHUNKS - completedChunks, indexes.size)
        assertEquals(completedChunks, indexes.first())
        assertEquals(MAX_DEVICE_TRANSPORT_CHUNKS - 1, indexes.last())
        assertFailsWith<IndexOutOfBoundsException> { indexes[indexes.size] }
    }

    @Test
    fun oversizedDeclarationFailsBeforeCheckpointOrChunkWork() = runSuspendTest {
        var checkpointLoaded = false
        var checkpointSaved = false
        var readCalled = false
        val result = copyFileWithTransferCheckpoint(
            taskKey = 700L,
            entryId = "oversized-entry",
            destPath = "/dest/oversized.bin",
            fileSize = MAX_DEVICE_TRANSPORT_CHUNKS.toLong() + 1L,
            chunkSize = 1,
            loadCheckpoint = {
                checkpointLoaded = true
                null
            },
            saveCheckpoint = { checkpointSaved = true },
            deleteCheckpoint = {},
            targetSize = { 0L },
            readChunk = { _, _ ->
                readCalled = true
                Result.success(byteArrayOf())
            },
            writeChunk = { _, _, _ -> Result.success(true) },
            ensureRunning = {},
        )

        assertTrue(result.isFailure)
        assertFalse(checkpointLoaded)
        assertFalse(checkpointSaved)
        assertFalse(readCalled)
    }

    @Test
    fun recoveryThresholdStartsAtThirtyChunks() {
        val threshold = taskFileRecoveryMinBytes()

        assertFalse(shouldUseTaskFileRecovery(threshold - 1L))
        assertTrue(shouldUseTaskFileRecovery(threshold))
    }

    @Test
    fun singleFileCopyAndMoveUseChunkOverallProgress() {
        assertTrue(
            shouldUseChunkOverallProgressForSingleFileTask(
                taskType = TaskType.Copy,
                totalEntries = 1,
                stage = TaskRuntimeStage.COPY,
            )
        )
        assertTrue(
            shouldUseChunkOverallProgressForSingleFileTask(
                taskType = TaskType.Move,
                totalEntries = 2,
                stage = TaskRuntimeStage.COPY,
            )
        )
        assertFalse(
            shouldUseChunkOverallProgressForSingleFileTask(
                taskType = TaskType.Copy,
                totalEntries = 3,
                stage = TaskRuntimeStage.COPY,
            )
        )
        assertFalse(
            shouldUseChunkOverallProgressForSingleFileTask(
                taskType = TaskType.Move,
                totalEntries = 2,
                stage = TaskRuntimeStage.DELETE_SOURCE,
            )
        )
    }

    @Test
    fun copyFileWithTransferCheckpointContinuesFromCompletedChunk() = runSuspendTest {
        val sourceBytes = ByteArray(12) { index -> index.toByte() }
        val targetBytes = ByteArray(12) { 0 }
        sourceBytes.copyInto(targetBytes, startIndex = 0, endIndex = 4)
        val readRanges = mutableListOf<Pair<Long, Long>>()
        val savedCheckpoints = mutableListOf<TaskRuntimeTransferCheckpoint>()
        val checkpoint = TaskRuntimeTransferCheckpoint(
            taskKey = 701L,
            entryId = "copy-entry",
            destPath = "/dest/file.bin",
            fileSize = sourceBytes.size.toLong(),
            chunkSize = 4,
            sourceIdentity = "source-v1",
            completedChunks = 1,
            createdAt = 1L,
        )

        val result = copyFileWithTransferCheckpoint(
            taskKey = checkpoint.taskKey,
            entryId = checkpoint.entryId,
            destPath = checkpoint.destPath,
            fileSize = checkpoint.fileSize,
            chunkSize = checkpoint.chunkSize,
            loadCheckpoint = { checkpoint },
            saveCheckpoint = { savedCheckpoints += it },
            deleteCheckpoint = {},
            targetSize = { 4L },
            sourceIdentity = { "source-v1" },
            validateCompletedPrefix = { true },
            readChunk = { startOffset, endOffset ->
                readRanges += startOffset to endOffset
                Result.success(sourceBytes.copyOfRange(startOffset.toInt(), endOffset.toInt()))
            },
            writeChunk = { _, startOffset, bytes ->
                bytes.copyInto(targetBytes, destinationOffset = startOffset.toInt())
                Result.success(true)
            },
            ensureRunning = {},
        )

        assertTrue(result.getOrThrow())
        assertEquals(listOf(4L to 8L, 8L to 12L), readRanges)
        assertContentEquals(sourceBytes, targetBytes)
        assertEquals(3, savedCheckpoints.last().completedChunks)
    }

    @Test
    fun copyFileWithTransferCheckpointRestartsWhenSourceIdentityChanged() = runSuspendTest {
        val sourceBytes = ByteArray(8) { index -> (index + 1).toByte() }
        val targetBytes = ByteArray(8) { 0 }
        val readRanges = mutableListOf<Pair<Long, Long>>()
        var deletedCheckpoint = false
        val checkpoint = TaskRuntimeTransferCheckpoint(
            taskKey = 705L,
            entryId = "copy-entry",
            destPath = "/dest/file.bin",
            fileSize = sourceBytes.size.toLong(),
            chunkSize = 4,
            sourceIdentity = "old-source",
            completedChunks = 1,
            createdAt = 1L,
        )

        val result = copyFileWithTransferCheckpoint(
            taskKey = checkpoint.taskKey,
            entryId = checkpoint.entryId,
            destPath = checkpoint.destPath,
            fileSize = checkpoint.fileSize,
            chunkSize = checkpoint.chunkSize,
            loadCheckpoint = { checkpoint },
            saveCheckpoint = {},
            deleteCheckpoint = { deletedCheckpoint = true },
            targetSize = { 4L },
            sourceIdentity = { "new-source" },
            validateCompletedPrefix = { true },
            readChunk = { startOffset, endOffset ->
                readRanges += startOffset to endOffset
                Result.success(sourceBytes.copyOfRange(startOffset.toInt(), endOffset.toInt()))
            },
            writeChunk = { _, startOffset, bytes ->
                bytes.copyInto(targetBytes, destinationOffset = startOffset.toInt())
                Result.success(true)
            },
            ensureRunning = {},
        )

        assertTrue(result.getOrThrow())
        assertTrue(deletedCheckpoint)
        assertEquals(listOf(0L to 4L, 4L to 8L), readRanges)
        assertContentEquals(sourceBytes, targetBytes)
    }

    @Test
    fun copyFileWithTransferCheckpointResetsWhenTargetIsMissing() = runSuspendTest {
        val sourceBytes = ByteArray(8) { index -> (index + 1).toByte() }
        val targetBytes = ByteArray(8) { 0 }
        val readRanges = mutableListOf<Pair<Long, Long>>()
        var deletedCheckpoint = false
        val checkpoint = TaskRuntimeTransferCheckpoint(
            taskKey = 702L,
            entryId = "copy-entry",
            destPath = "/dest/file.bin",
            fileSize = sourceBytes.size.toLong(),
            chunkSize = 4,
            completedChunks = 1,
            createdAt = 1L,
        )

        val result = copyFileWithTransferCheckpoint(
            taskKey = checkpoint.taskKey,
            entryId = checkpoint.entryId,
            destPath = checkpoint.destPath,
            fileSize = checkpoint.fileSize,
            chunkSize = checkpoint.chunkSize,
            loadCheckpoint = { checkpoint },
            saveCheckpoint = {},
            deleteCheckpoint = { deletedCheckpoint = true },
            targetSize = { null },
            readChunk = { startOffset, endOffset ->
                readRanges += startOffset to endOffset
                Result.success(sourceBytes.copyOfRange(startOffset.toInt(), endOffset.toInt()))
            },
            writeChunk = { _, startOffset, bytes ->
                bytes.copyInto(targetBytes, destinationOffset = startOffset.toInt())
                Result.success(true)
            },
            ensureRunning = {},
        )

        assertTrue(result.getOrThrow())
        assertTrue(deletedCheckpoint)
        assertEquals(listOf(0L to 4L, 4L to 8L), readRanges)
        assertContentEquals(sourceBytes, targetBytes)
    }

    @Test
    fun copyFileWithTransferCheckpointUsesAdaptiveParallelChunks() = runSuspendTest {
        val sourceBytes = ByteArray(16) { index -> (index + 1).toByte() }
        val targetBytes = ByteArray(16) { 0 }
        val savedCheckpoints = mutableListOf<TaskRuntimeTransferCheckpoint>()
        val activityMutex = Mutex()
        var activeReads = 0
        var maxActiveReads = 0

        val result = copyFileWithTransferCheckpoint(
            taskKey = 703L,
            entryId = "copy-entry",
            destPath = "/dest/file.bin",
            fileSize = sourceBytes.size.toLong(),
            chunkSize = 4,
            loadCheckpoint = { null },
            saveCheckpoint = { savedCheckpoints += it },
            deleteCheckpoint = {},
            targetSize = { 0L },
            readChunk = { startOffset, endOffset ->
                activityMutex.withLock {
                    activeReads++
                    maxActiveReads = maxOf(maxActiveReads, activeReads)
                }
                try {
                    delay(50.milliseconds)
                    Result.success(sourceBytes.copyOfRange(startOffset.toInt(), endOffset.toInt()))
                } finally {
                    activityMutex.withLock {
                        activeReads--
                    }
                }
            },
            writeChunk = { _, startOffset, bytes ->
                bytes.copyInto(targetBytes, destinationOffset = startOffset.toInt())
                Result.success(true)
            },
            ensureRunning = {},
            operationConfig = OperationParallelismConfig(
                initialParallelism = 2,
                maxParallelism = 2,
                queueCapacity = 4,
                hardMaxParallelism = 2,
            ),
            dynamicMaxParallelismProvider = { 2 },
        )

        assertTrue(result.getOrThrow())
        assertTrue(maxActiveReads > 1)
        assertContentEquals(sourceBytes, targetBytes)
        assertEquals(4, savedCheckpoints.last().completedChunks)
    }

    @Test
    fun copyFileWithTransferCheckpointCanCopyChunkDirectlyWithoutByteArrayRead() = runSuspendTest {
        val sourceBytes = ByteArray(12) { index -> (index + 1).toByte() }
        val targetBytes = ByteArray(12) { 0 }
        val copiedRanges = mutableListOf<Pair<Long, Long>>()
        var readChunkCalls = 0

        val result = copyFileWithTransferCheckpoint(
            taskKey = 704L,
            entryId = "copy-entry",
            destPath = "/dest/file.bin",
            fileSize = sourceBytes.size.toLong(),
            chunkSize = 4,
            loadCheckpoint = { null },
            saveCheckpoint = {},
            deleteCheckpoint = {},
            targetSize = { 0L },
            readChunk = { _, _ ->
                readChunkCalls++
                Result.failure(AssertionError("readChunk should not be called when direct copy is available"))
            },
            writeChunk = { _, _, _ ->
                Result.failure(AssertionError("writeChunk should not be called when direct copy is available"))
            },
            copyChunkDirectly = { _, startOffset, endOffset ->
                copiedRanges += startOffset to endOffset
                sourceBytes.copyInto(
                    destination = targetBytes,
                    destinationOffset = startOffset.toInt(),
                    startIndex = startOffset.toInt(),
                    endIndex = endOffset.toInt(),
                )
                Result.success(true)
            },
            ensureRunning = {},
        )

        assertTrue(result.getOrThrow())
        assertEquals(0, readChunkCalls)
        assertEquals(listOf(0L to 4L, 4L to 8L, 8L to 12L), copiedRanges)
        assertContentEquals(sourceBytes, targetBytes)
    }
}
