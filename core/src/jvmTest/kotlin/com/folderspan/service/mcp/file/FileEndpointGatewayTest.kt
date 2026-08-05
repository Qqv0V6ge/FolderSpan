package com.folderspan.service.mcp.file

import com.folderspan.exception.AuthorityException
import com.folderspan.service.mcp.automation.toMcpAutomationException
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FileEndpointGatewayTest {
    @Test
    fun localAndStagingGatewaysDenyDirectLocalFileAccess() = runBlocking(Dispatchers.IO) {
        val directory = Files.createTempDirectory("mcp-file-default-denied-").toFile()
        try {
            val localGateway = LocalFileEndpointGateway()
            val target = File(directory, "blocked.bin")
            val localResult = localGateway.createFile(target.absolutePath)

            val network = RecordingNetwork()
            val networkGateway = NetworkFileEndpointGateway(network)
            val stagingResult = networkGateway.writeRange(
                path = "/target.bin",
                fileSize = 3L,
                offset = 0L,
                bytes = "abc".encodeToByteArray(),
            )
            val stagingReadResult = networkGateway.readRange("/target.bin", 0L, 3)
            val stagingAbortResult = networkGateway.abortWrite("/target.bin")

            assertIs<AuthorityException>(localResult.exceptionOrNull())
            assertIs<AuthorityException>(stagingResult.exceptionOrNull())
            assertIs<AuthorityException>(stagingReadResult.exceptionOrNull())
            assertIs<AuthorityException>(stagingAbortResult.exceptionOrNull())
            assertFalse(target.exists())
            assertEquals(0, network.downloadCalls)
            assertEquals(null, network.uploaded)
        } finally {
            directory.deleteRecursively()
        }
    }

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
    fun deniedUtilityFailureMapsToMcpPermissionDenied() {
        val mapped = AuthorityException("没有权限访问文件系统").toMcpAutomationException()

        assertEquals("permission_denied", mapped.code)
        assertFalse(mapped.message.orEmpty().contains("/"))
    }

    @Test
    fun localGatewayRejectsMetadataRangesAndMutations() = runBlocking(Dispatchers.IO) {
        val directory = Files.createTempDirectory("mcp-local-gateway-").toFile()
        try {
            val gateway = LocalFileEndpointGateway()
            val source = File(directory, "hello.txt").apply { writeText("hello world") }

            val results = listOf(
                gateway.list(directory.absolutePath),
                gateway.info(source.absolutePath),
                gateway.readRange(source.absolutePath, 6L, 32),
                gateway.rename(source.absolutePath, "renamed.txt"),
                gateway.createDirectory(File(directory, "nested").absolutePath),
                gateway.createFile(File(directory, "empty.bin").absolutePath),
                gateway.delete(source.absolutePath),
                gateway.writeRange(source.absolutePath, 11L, 0L, "blocked".encodeToByteArray()),
                gateway.abortWrite(source.absolutePath),
            )

            assertTrue(results.all { result -> result.exceptionOrNull() is AuthorityException })
            assertFailsWith<AuthorityException> { gateway.availableBytes(directory.absolutePath) }
            assertTrue(source.exists())
            assertFalse(File(directory, "renamed.txt").exists())
            assertFalse(File(directory, "nested").exists())
            assertFalse(File(directory, "empty.bin").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun contentReaderRejectsLocalContentButStillEnforcesBounds() = runBlocking(Dispatchers.IO) {
        val directory = Files.createTempDirectory("mcp-file-reader-").toFile()
        try {
            val gateway = LocalFileEndpointGateway()
            val resolver = FileEndpointResolver(mapOf(FileProtocol.Local to { gateway }))
            val reader = FileContentReader(resolver)
            val text = File(directory, "text.txt").apply { writeText("abcdef") }
            val denied = reader.read(
                FileLocator(gateway.endpoint, text.absolutePath),
                length = 3,
            )

            val oversized = reader.read(
                FileLocator(gateway.endpoint, text.absolutePath),
                length = MAX_FILE_RANGE_BYTES + 1,
            )
            assertIs<AuthorityException>(denied.exceptionOrNull())
            assertIs<FileEndpointException>(oversized.exceptionOrNull())
            Unit
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun networkGatewayRejectsLocalStagingBeforeUpload() = runBlocking(Dispatchers.IO) {
        val network = RecordingNetwork()
        val gateway = NetworkFileEndpointGateway(network)

        val first = gateway.writeRange("/target.bin", 6, 0, "abc".encodeToByteArray())
        val second = gateway.writeRange("/target.bin", 6, 3, "def".encodeToByteArray())

        assertIs<AuthorityException>(first.exceptionOrNull())
        assertIs<AuthorityException>(second.exceptionOrNull())
        assertEquals(0, network.downloadCalls)
        assertEquals(null, network.uploaded)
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
