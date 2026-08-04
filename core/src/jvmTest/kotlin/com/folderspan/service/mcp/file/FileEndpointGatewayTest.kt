package com.folderspan.service.mcp.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileEndpointGatewayTest {
    @Test
    fun endpointIdentityAndPathValidationAreStrict() {
        assertFailsWith<IllegalArgumentException> { FileEndpointRef(FileProtocol.Local, "device") }
        assertFailsWith<IllegalArgumentException> { FileEndpointRef(FileProtocol.Device, "") }
        assertFailsWith<FileEndpointException> { normalizeEndpointPath("../secret", "/") }
        assertFailsWith<FileEndpointException> { normalizeEndpointPath("relative/file", "/") }

        val local = LocalFileEndpointGateway()
        val resolver = FileEndpointResolver(
            mapOf(FileProtocol.Local to { sourceId -> local.takeIf { sourceId.isBlank() } })
        )
        assertEquals(local, resolver.resolve(FileEndpointRef(FileProtocol.Local)))
        assertFailsWith<FileEndpointException> {
            resolver.resolve(FileEndpointRef(FileProtocol.Device, "offline-device"))
        }
    }

    @Test
    fun localGatewaySupportsMetadataRangesAndMutations() = runBlocking(Dispatchers.IO) {
        val directory = Files.createTempDirectory("mcp-local-gateway-").toFile()
        try {
            val gateway = LocalFileEndpointGateway()
            val source = File(directory, "hello.txt").apply { writeText("hello world") }

            val listed = gateway.list(directory.absolutePath).getOrThrow()
            assertEquals(listOf("hello.txt"), listed.map { it.name })
            assertEquals(11L, gateway.info(source.absolutePath).getOrThrow().size)
            assertContentEquals(
                "world".encodeToByteArray(),
                gateway.readRange(source.absolutePath, 6L, 32).getOrThrow().bytes,
            )

            val renamed = gateway.rename(source.absolutePath, "renamed.txt").getOrThrow()
            assertEquals("renamed.txt", renamed.name)
            val folder = gateway.createDirectory(File(directory, "nested").absolutePath).getOrThrow()
            assertTrue(folder.isDirectory)
            val created = gateway.createFile(File(directory, "empty.bin").absolutePath).getOrThrow()
            assertFalse(created.isDirectory)
            assertTrue(gateway.delete(created.path).getOrThrow())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun contentReaderEnforcesBoundsAndStrictEncoding() = runBlocking(Dispatchers.IO) {
        val directory = Files.createTempDirectory("mcp-file-reader-").toFile()
        try {
            val gateway = LocalFileEndpointGateway()
            val resolver = FileEndpointResolver(mapOf(FileProtocol.Local to { gateway }))
            val reader = FileContentReader(resolver)
            val text = File(directory, "text.txt").apply { writeText("abcdef") }
            val binary = File(directory, "binary.bin").apply { writeBytes(byteArrayOf(0xC3.toByte(), 0x28)) }

            val chunk = reader.read(
                FileLocator(gateway.endpoint, text.absolutePath),
                length = 3,
            ).getOrThrow()
            assertEquals("abc", chunk.data)
            assertTrue(chunk.hasMore)

            val utf8Failure = reader.read(FileLocator(gateway.endpoint, binary.absolutePath)).exceptionOrNull()
            assertTrue(utf8Failure is FileEndpointException)
            assertTrue(utf8Failure.message.orEmpty().contains("base64"))

            val base64 = reader.read(
                FileLocator(gateway.endpoint, binary.absolutePath),
                encoding = FileReadEncoding.Base64,
            ).getOrThrow()
            assertEquals("wyg=", base64.data)

            val oversized = reader.read(
                FileLocator(gateway.endpoint, text.absolutePath),
                length = MAX_FILE_RANGE_BYTES + 1,
            )
            assertTrue(oversized.isFailure)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun networkGatewayKeepsMultiChunkStagingUntilFinalUpload() = runBlocking(Dispatchers.IO) {
        val network = RecordingNetwork()
        val gateway = NetworkFileEndpointGateway(network)

        assertTrue(gateway.writeRange("/target.bin", 6, 0, "abc".encodeToByteArray()).getOrThrow())
        assertTrue(gateway.writeRange("/target.bin", 6, 3, "def".encodeToByteArray()).getOrThrow())

        assertEquals(0, network.downloadCalls)
        assertEquals("abcdef", network.uploaded?.decodeToString())
    }
}

private class RecordingNetwork : Network(
    name = "recording",
    pathSeparator = "/",
    protocol = NetworkProtocol.SFTP.name,
    host = "example.test",
    username = "user",
    password = "password",
) {
    var downloadCalls = 0
    var uploaded: ByteArray? = null

    override suspend fun downloadFileToLocal(
        file: FileSimpleInfo,
        localPath: String,
        onProgress: (completedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<Boolean> {
        downloadCalls++
        return Result.success(true)
    }

    override suspend fun uploadFileFromLocal(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (completedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<Boolean> = runCatching {
        uploaded = File(localPath).readBytes()
        true
    }
}
