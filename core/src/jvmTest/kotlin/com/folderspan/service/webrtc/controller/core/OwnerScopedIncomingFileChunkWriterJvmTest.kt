package com.folderspan.service.webrtc.controller.core

import com.folderspan.utils.FileUtils
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OwnerScopedIncomingFileChunkWriterJvmTest {
    @Test
    fun staleOwnerWriteAndCleanupCannotCorruptNewOwnerPublishedFile() = runBlocking {
        withTempDir("webrtc-owner-staging-") { directory ->
            val finalFile = File(directory, "received.bin")
            val staleBytes = "stale-owner".encodeToByteArray()
            val currentBytes = "current-owner".encodeToByteArray()
            val staleWriter = OwnerScopedFileSystemIncomingFileChunkWriter(
                finalPath = finalFile.absolutePath,
                expectedBytes = staleBytes.size.toLong(),
                ownerToken = "stale-owner-token",
            )
            val currentWriter = OwnerScopedFileSystemIncomingFileChunkWriter(
                finalPath = finalFile.absolutePath,
                expectedBytes = currentBytes.size.toLong(),
                ownerToken = "current-owner-token",
            )

            staleWriter.prepare(finalFile.absolutePath, staleBytes.size.toLong()).assertSucceeded()
            currentWriter.prepare(finalFile.absolutePath, currentBytes.size.toLong()).assertSucceeded()
            currentWriter.writeChunk(
                path = finalFile.absolutePath,
                fileSize = currentBytes.size.toLong(),
                data = currentBytes,
                offset = 0L,
            ).assertSucceeded()
            currentWriter.commit(finalFile.absolutePath, currentBytes.size.toLong()).assertSucceeded()

            staleWriter.writeChunk(
                path = finalFile.absolutePath,
                fileSize = staleBytes.size.toLong(),
                data = staleBytes,
                offset = 0L,
            ).assertSucceeded()
            assertEquals("current-owner", finalFile.readText())

            staleWriter.cleanup(finalFile.absolutePath)

            assertEquals("current-owner", finalFile.readText())
            assertFalse(File(directory, ".folderspan-webrtc-stale-owner-token.part").exists())
        }
    }

    @Test
    fun commitAtomicallyReplacesExistingFinalFile() = runBlocking {
        withTempDir("webrtc-owner-replace-") { directory ->
            val finalFile = File(directory, "received.bin").apply {
                writeText("existing-content")
            }
            val replacement = "replacement-content".encodeToByteArray()
            val writer = OwnerScopedFileSystemIncomingFileChunkWriter(
                finalPath = finalFile.absolutePath,
                expectedBytes = replacement.size.toLong(),
                ownerToken = "replacement-owner-token",
            )

            writer.prepare(finalFile.absolutePath, replacement.size.toLong()).assertSucceeded()
            writer.writeChunk(
                path = finalFile.absolutePath,
                fileSize = replacement.size.toLong(),
                data = replacement,
                offset = 0L,
            ).assertSucceeded()
            writer.commit(finalFile.absolutePath, replacement.size.toLong()).assertSucceeded()
            writer.cleanup(finalFile.absolutePath)

            assertEquals("replacement-content", finalFile.readText())
            assertFalse(File(directory, ".folderspan-webrtc-replacement-owner-token.part").exists())
            assertFalse(File(directory, ".folderspan-webrtc-replacement-owner-token.backup").exists())
        }
    }

    @Test
    fun publishedCommitRemainsSuccessfulWhenBackupCleanupNeedsRetry() = runBlocking {
        withTempDir("webrtc-owner-backup-cleanup-") { directory ->
            val finalFile = File(directory, "received.bin").apply {
                writeText("existing-content")
            }
            val replacement = "replacement-content".encodeToByteArray()
            val ownerToken = "backup-cleanup-owner-token"
            val backupFile = File(directory, ".folderspan-webrtc-$ownerToken.backup")
            var backupDeleteAttempts = 0
            val writer = OwnerScopedFileSystemIncomingFileChunkWriter(
                finalPath = finalFile.absolutePath,
                expectedBytes = replacement.size.toLong(),
                ownerToken = ownerToken,
                deleteFile = { path ->
                    if (path == backupFile.absolutePath && backupDeleteAttempts++ == 0) {
                        Result.failure(IllegalStateException("simulated backup cleanup failure"))
                    } else {
                        FileUtils.deleteFile(path)
                    }
                },
            )

            writer.prepare(finalFile.absolutePath, replacement.size.toLong()).assertSucceeded()
            writer.writeChunk(
                path = finalFile.absolutePath,
                fileSize = replacement.size.toLong(),
                data = replacement,
                offset = 0L,
            ).assertSucceeded()

            writer.commit(finalFile.absolutePath, replacement.size.toLong()).assertSucceeded()

            assertEquals("replacement-content", finalFile.readText())
            assertEquals("existing-content", backupFile.readText())
            assertEquals(1, backupDeleteAttempts)

            writer.cleanup(finalFile.absolutePath)

            assertEquals("replacement-content", finalFile.readText())
            assertFalse(backupFile.exists())
            assertEquals(2, backupDeleteAttempts)
        }
    }

    @Test
    fun failedCommitCleanupDoesNotDeleteExistingFinalFile() = runBlocking {
        withTempDir("webrtc-owner-failed-commit-") { directory ->
            val finalFile = File(directory, "received.bin").apply {
                writeText("stable-content")
            }
            val candidate = "candidate-content".encodeToByteArray()
            val ownerToken = "failed-owner-token"
            val writer = OwnerScopedFileSystemIncomingFileChunkWriter(
                finalPath = finalFile.absolutePath,
                expectedBytes = candidate.size.toLong(),
                ownerToken = ownerToken,
            )

            writer.prepare(finalFile.absolutePath, candidate.size.toLong()).assertSucceeded()
            writer.writeChunk(
                path = finalFile.absolutePath,
                fileSize = candidate.size.toLong(),
                data = candidate,
                offset = 0L,
            ).assertSucceeded()
            File(directory, ".folderspan-webrtc-$ownerToken.backup").writeText("conflict")

            val commitResult = writer.commit(finalFile.absolutePath, candidate.size.toLong())
            assertTrue(commitResult.isFailure)

            writer.cleanup(finalFile.absolutePath)

            assertEquals("stable-content", finalFile.readText())
            assertFalse(File(directory, ".folderspan-webrtc-$ownerToken.part").exists())
        }
    }

    private fun Result<Boolean>.assertSucceeded() {
        assertTrue(isSuccess, exceptionOrNull()?.stackTraceToString().orEmpty())
        assertTrue(getOrThrow())
    }

    private inline fun withTempDir(prefix: String, block: (File) -> Unit) {
        val directory = Files.createTempDirectory(prefix).toFile()
        try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}
