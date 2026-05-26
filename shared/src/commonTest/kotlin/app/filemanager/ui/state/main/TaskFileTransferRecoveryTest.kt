package app.filemanager.ui.state.main

import app.filemanager.test.runSuspendTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TaskFileTransferRecoveryTest {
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
}
