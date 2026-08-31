package com.folderspan.routes

import com.folderspan.exception.ParameterErrorException
import com.folderspan.service.http.archive.FolderSpanArchiveCompressionCodec
import com.folderspan.service.http.archive.FolderSpanArchiveDownloadRequest
import com.folderspan.service.http.archive.FolderSpanArchiveVersion
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RawHttpArchiveRoutesTest {
    @Test
    fun shareArchiveNegotiationKeepsOldClientOnFsar1AndPrefersZstdForNewClient() {
        val legacy = selectShareArchiveStreamOptions(FolderSpanArchiveDownloadRequest(emptyList()))
        val explicitV1 = selectShareArchiveStreamOptions(
            FolderSpanArchiveDownloadRequest(
                entries = emptyList(),
                acceptedVersions = listOf(FolderSpanArchiveVersion.V1),
                acceptedCodecs = listOf(
                    FolderSpanArchiveCompressionCodec.ZSTD,
                    FolderSpanArchiveCompressionCodec.NONE,
                ),
            )
        )
        val current = selectShareArchiveStreamOptions(
            FolderSpanArchiveDownloadRequest(
                entries = emptyList(),
                acceptedVersions = listOf(FolderSpanArchiveVersion.V2, FolderSpanArchiveVersion.V1),
                acceptedCodecs = listOf(
                    FolderSpanArchiveCompressionCodec.ZSTD,
                    FolderSpanArchiveCompressionCodec.NONE,
                ),
            )
        )

        assertEquals(FolderSpanArchiveVersion.V1, legacy.version)
        assertEquals(FolderSpanArchiveCompressionCodec.NONE, legacy.codec)
        assertEquals(FolderSpanArchiveVersion.V1, explicitV1.version)
        assertEquals(FolderSpanArchiveCompressionCodec.NONE, explicitV1.codec)
        assertEquals(FolderSpanArchiveVersion.V2, current.version)
        assertEquals(FolderSpanArchiveCompressionCodec.ZSTD, current.codec)
        assertFailsWith<ParameterErrorException> {
            selectShareArchiveStreamOptions(
                FolderSpanArchiveDownloadRequest(
                    entries = emptyList(),
                    acceptedVersions = listOf(FolderSpanArchiveVersion.V1),
                    acceptedCodecs = listOf(FolderSpanArchiveCompressionCodec.ZSTD),
                )
            )
        }
    }

    @Test
    fun archiveUploadPayloadReaderStreamsToFileInChunks() = runBlocking {
        val payload = ByteArray(1024 * 1024) { index -> (index % 251).toByte() }
        val reader = ChunkedBodyReader(payload, maxChunkSize = 8192)
        val tempDir = Files.createTempDirectory("raw-http-archive-upload-stream-").toFile()
        val target = File(tempDir, "uploaded.bin")

        try {
            val result = reader.writeArchivePayloadToFile(
                path = target.absolutePath,
                fileSize = payload.size.toLong(),
                startOffset = 0L,
                expectedBytes = payload.size.toLong(),
                bufferSize = 64 * 1024,
            )

            assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
            assertEquals(0L, reader.remainingBytes)
            assertTrue(reader.readCalls > 1, "expected streaming reads instead of one whole-payload read")
            assertContentEquals(
                payload,
                FileUtils.readFileRange(FileAccessPermission.Allowed, target.absolutePath, 0L, payload.size.toLong()).getOrThrow()
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private class ChunkedBodyReader(
        private val payload: ByteArray,
        private val maxChunkSize: Int,
    ) : RawHttpRequestBodyReader {
        private var offset: Int = 0
        var readCalls: Int = 0
            private set

        override val contentLength: Long = payload.size.toLong()

        override val remainingBytes: Long
            get() = (payload.size - offset).toLong()

        override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (this.offset >= payload.size) return -1
            val count = minOf(length, maxChunkSize, payload.size - this.offset)
            payload.copyInto(buffer, offset, this.offset, this.offset + count)
            this.offset += count
            readCalls++
            return count
        }

        override suspend fun discard() {
            offset = payload.size
        }
    }
}
