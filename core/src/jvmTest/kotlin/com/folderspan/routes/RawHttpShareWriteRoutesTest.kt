package com.folderspan.routes

import com.folderspan.utils.FileAccessPermission
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.exception.AuthorityException
import com.folderspan.service.data.ShareCapabilities
import com.folderspan.service.data.WriteBytesStreamRequest
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.ShareDeviceToken
import com.folderspan.ui.state.file.ShareTokenFingerprint
import com.folderspan.utils.FileUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RawHttpShareWriteRoutesTest {
    @Test
    fun streamUploadPublishesOnlyAfterFinalBlock() = runBlocking(Dispatchers.IO) {
        withTarget { target ->
            val first = byteArrayOf(1, 2, 3)
            val second = byteArrayOf(4, 5)
            val tempPath = target.uploadTempPath(TOKEN)

            assertTrue(
                writeSharedUploadBlock(
                    target = target,
                    token = TOKEN,
                    metadata = uploadMetadata(fileSize = 5L, blockLength = 3L, startOffset = 0L),
                    body = first,
                ).getOrThrow()
            )
            assertFalse(File(target.absolutePath).exists())
            assertTrue(File(tempPath).exists())

            assertTrue(
                writeSharedUploadBlock(
                    target = target,
                    token = TOKEN,
                    metadata = uploadMetadata(fileSize = 5L, blockLength = 2L, startOffset = 3L),
                    body = second,
                ).getOrThrow()
            )
            assertContentEquals(first + second, File(target.absolutePath).readBytes())
            assertFalse(File(tempPath).exists())
        }
    }

    @Test
    fun streamUploadFailureRemovesTemporaryTarget() = runBlocking(Dispatchers.IO) {
        withTarget { target ->
            val tempPath = target.uploadTempPath(TOKEN)
            val failedReader = object : RawHttpRequestBodyReader {
                override val contentLength: Long = 3L
                override val remainingBytes: Long = 3L
                override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
                override suspend fun discard() = Unit
            }

            val result = writeSharedUploadBlock(
                target = target,
                token = TOKEN,
                metadata = uploadMetadata(fileSize = 5L, blockLength = 3L, startOffset = 0L),
                bodyReader = failedReader,
            )

            assertTrue(result.isFailure)
            assertFalse(File(target.absolutePath).exists())
            assertFalse(File(tempPath).exists())
        }
    }

    @Test
    fun authorizationUsesLatestRootsAndIndependentCapabilities() = runBlocking(Dispatchers.IO) {
        val rootDirectory = Files.createTempDirectory("raw-share-write-auth-").toFile()
        try {
            val existing = File(rootDirectory, "existing.txt").apply { writeText("data") }
            val root = FileUtils.getFile(FileAccessPermission.Allowed, rootDirectory.absolutePath).getOrThrow()
            val state = FileShareState()
            val fingerprint = ShareTokenFingerprint("192.168.1.30", "FolderSpan Test")
            state.shareToDevices[DEVICE_ID] = false to listOf(root)
            state.deviceToken[TOKEN] = ShareDeviceToken(DEVICE_ID, fingerprint)
            state.updateDeviceShareCapabilities(
                DEVICE_ID,
                ShareCapabilities(version = 1, read = true, upload = true, rename = false, delete = false),
            )

            val upload = state.resolveAuthorizedShareCreateTarget(
                TOKEN,
                "/${root.name}/new.txt",
                fingerprint,
                ShareWriteOperation.Upload,
            )
            assertTrue(upload.absolutePath.endsWith("new.txt"))

            assertFailsWith<AuthorityException> {
                state.resolveAuthorizedShareExistingTarget(
                    TOKEN,
                    "/${root.name}/${existing.name}",
                    fingerprint,
                    ShareWriteOperation.Delete,
                )
            }

            state.shareToDevices.remove(DEVICE_ID)
            assertFailsWith<AuthorityException> {
                state.resolveAuthorizedShareCreateTarget(
                    TOKEN,
                    "/${root.name}/revoked.txt",
                    fingerprint,
                    ShareWriteOperation.Upload,
                )
            }
        } finally {
            rootDirectory.deleteRecursively()
        }
        Unit
    }

    private suspend fun withTarget(block: suspend (AuthorizedShareTarget) -> Unit) {
        val directory = Files.createTempDirectory("raw-share-stream-upload-").toFile()
        try {
            block(
                AuthorizedShareTarget(
                    absolutePath = File(directory, "uploaded.bin").absolutePath,
                    rootPath = directory.absolutePath,
                    relativeSegments = listOf("uploaded.bin"),
                    allowHidden = false,
                    capabilities = ShareCapabilities(version = 1, upload = true),
                )
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun uploadMetadata(
        fileSize: Long,
        blockLength: Long,
        startOffset: Long,
    ): WriteBytesStreamRequest = WriteBytesStreamRequest(
        fileSize = fileSize,
        actualFileSizeText = fileSize.toString(),
        blockIndex = 0L,
        blockStartOffset = startOffset,
        blockLength = blockLength,
        path = "/unused",
    )

    private companion object {
        const val DEVICE_ID = "device-a"
        const val TOKEN = "share-token"
    }
}
