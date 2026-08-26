package com.folderspan.service.http.client

import com.folderspan.createSettings
import com.folderspan.exception.DeviceCopyUnsupportedException
import com.folderspan.service.data.toSerializableResult
import com.folderspan.service.file.DeviceFileClient
import com.folderspan.service.http.archive.FOLDER_SPAN_ARCHIVE_UPLOAD_REQUEST_HEADER
import com.folderspan.service.http.archive.FolderSpanArchiveCodec
import com.folderspan.service.http.archive.FolderSpanArchiveEntry
import com.folderspan.service.http.archive.FolderSpanArchiveEntryRequest
import com.folderspan.service.operation.HttpTransferRuntimeMemoryStatus
import com.folderspan.service.operation.HttpTransferRuntimeTuning
import com.folderspan.service.operation.HttpTransferStatus
import com.folderspan.service.operation.HttpTransferStatusHeaders
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.utils.SettingsUtils
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.http.content.*
import io.ktor.utils.io.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class FileRouteClientTest {
    @Test
    fun copyPathMapsMissingEndpointToExplicitUnsupportedError() = runBlocking {
        var captured = null as HttpRequestData?
        val engine = MockEngine { request ->
            captured = request
            respond(
                content = ByteReadChannel(ByteArray(0)),
                status = HttpStatusCode.NotFound,
            )
        }
        val httpClient = HttpClient(engine) {
            defaultRequest {
                url("http://localhost")
            }
        }
        val client = FileRouteClient(httpClient, HttpRouteClientManager())

        val result = client.copyPath("/source.txt", "/target.txt")

        assertEquals("/api/files/copy", captured?.url?.encodedPath)
        assertTrue(result.exceptionOrNull() is DeviceCopyUnsupportedException)
    }

    @Test
    fun createFoldersUpdatesFileTransferStatusFromResponseHeaders() = runBlocking {
        val transferStatus = HttpTransferStatus(
            recommendedParallelRequests = 2,
            maxParallelRequests = 8,
            activeRequests = 7,
            busy = true,
            retryAfterMillis = 50L,
            sampledAtMillis = 42L,
        )
        var captured = null as HttpRequestData?
        val engine = MockEngine { request ->
            captured = request
            respond(
                content = ByteReadChannel(
                    ProtoBufCodec.encode(
                        Result.success(listOf(Result.success(true).toSerializableResult())).toSerializableResult()
                    )
                ),
                status = HttpStatusCode.OK,
                headers = Headers.build {
                    append(HttpHeaders.ContentType, "application/protobuf")
                    HttpTransferStatusHeaders.encode(transferStatus).forEach { (name, value) ->
                        append(name, value)
                    }
                },
            )
        }
        val httpClient = HttpClient(engine) {
            defaultRequest {
                url("http://localhost")
            }
        }
        val client = FileRouteClient(httpClient, HttpRouteClientManager())

        val result = client.createFolders(listOf("/target"))

        assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
        assertEquals("/api/files/create-folder", captured?.url?.encodedPath)
        assertNotNull(captured)
        val latestStatus = client.transferStatus()
        assertEquals(2, latestStatus.recommendedParallelRequests)
        assertEquals(7, latestStatus.activeRequests)
        assertTrue(latestStatus.busy)
    }

    @Test
    fun createFoldersRetriesTransientTlsEofOnce() = runBlocking {
        var attempts = 0
        val engine = MockEngine {
            attempts++
            if (attempts == 1) {
                throw java.io.EOFException("Not enough data available")
            }
            respond(
                content = ByteReadChannel(
                    ProtoBufCodec.encode(
                        Result.success(listOf(Result.success(true).toSerializableResult())).toSerializableResult()
                    )
                ),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/protobuf"),
            )
        }
        val httpClient = HttpClient(engine) {
            defaultRequest {
                url("http://localhost")
            }
        }
        val client = FileRouteClient(httpClient, HttpRouteClientManager())

        val result = client.createFolders(listOf("/target"))

        assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
        assertEquals(2, attempts)
    }

    @Test
    fun downloadBytesToFileWritesWholeRangeAsOneLocalBlock() = runBlocking {
        SettingsUtils.init(createSettings())
        withTempDir("file-route-client-download-") { tempDir ->
            val payload = ByteArray(HttpRouteClientManager.RAW_BYTE_READ_BUFFER_BYTES + 12_345) { index ->
                (index % 251).toByte()
            }
            val target = File(tempDir, "download.bin")
            val progressEvents = mutableListOf<Pair<Long, Int>>()
            var captured = null as HttpRequestData?
            val engine = MockEngine { request ->
                captured = request
                respond(
                    content = ByteReadChannel(payload),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, payload.size.toString())
                )
            }
            val httpClient = HttpClient(engine) {
                defaultRequest {
                    url("http://localhost")
                }
            }
            val client = FileRouteClient(httpClient, HttpRouteClientManager())

            val result = client.downloadBytesToFile(
                remotePath = "/remote.bin",
                startOffset = 0L,
                endOffset = payload.size.toLong(),
                localPath = target.absolutePath,
                fileSize = payload.size.toLong(),
                localOffset = 0L,
            ) { offset, bytesWritten ->
                progressEvents += offset to bytesWritten
            }

            assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
            assertTrue(result.getOrThrow())
            assertEquals("/api/files/read-bytes", captured?.url?.encodedPath)
            assertNotNull(captured)
            assertEquals(listOf(0L to payload.size), progressEvents)
            assertEquals(payload.size.toLong(), target.length())
            assertContentEquals(
                payload,
                FileUtils.readFileRange(
                    FileAccessPermission.Allowed,
                    target.absolutePath,
                    0L,
                    payload.size.toLong(),
                ).getOrThrow()
            )
        }
    }

    @Test
    fun streamFileRangeToFileUsesLongStreamEndpointAndReusableLocalBuffer() = runBlocking {
        SettingsUtils.init(createSettings())
        withTempDir("file-route-client-stream-") { tempDir ->
            val payload = ByteArray(HttpRouteClientManager.RAW_BYTE_READ_BUFFER_BYTES + 65_537) { index ->
                (index % 239).toByte()
            }
            val target = File(tempDir, "stream.bin")
            val localOffset = 4L
            val fileSize = payload.size.toLong() + localOffset
            val progressEvents = mutableListOf<Pair<Long, Int>>()
            var captured = null as HttpRequestData?
            val engine = MockEngine { request ->
                captured = request
                respond(
                    content = ByteReadChannel(payload),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, payload.size.toString())
                )
            }
            val httpClient = HttpClient(engine) {
                defaultRequest {
                    url("http://localhost")
                }
            }
            val client = FileRouteClient(httpClient, HttpRouteClientManager())

            val result = client.streamFileRangeToFile(
                remotePath = "/remote.bin",
                startOffset = 0L,
                endOffset = payload.size.toLong(),
                localPath = target.absolutePath,
                fileSize = fileSize,
                localOffset = localOffset,
            ) { offset, bytesWritten ->
                progressEvents += offset to bytesWritten
            }

            assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
            assertTrue(result.getOrThrow())
            assertEquals("/api/files/stream-file", captured?.url?.encodedPath)
            assertNotNull(captured)
            assertEquals(payload.size, progressEvents.sumOf { it.second })
            assertEquals(fileSize, target.length())
            assertContentEquals(
                payload,
                FileUtils.readFileRange(
                    FileAccessPermission.Allowed,
                    target.absolutePath,
                    localOffset,
                    localOffset + payload.size.toLong(),
                ).getOrThrow()
            )
        }
    }

    @Test
    fun downloadRangeToFileKeepsSmallRangesOnReadBytesRoute() = runBlocking {
        SettingsUtils.init(createSettings())
        withStableRuntimeMemory {
            withTempDir("file-route-client-range-small-") { tempDir ->
                val payload = ByteArray(1024) { index -> (index % 127).toByte() }
                val target = File(tempDir, "small.bin")
                var captured = null as HttpRequestData?
                val engine = MockEngine { request ->
                    captured = request
                    respond(
                        content = ByteReadChannel(payload),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentLength, payload.size.toString())
                    )
                }
                val httpClient = HttpClient(engine) {
                    defaultRequest {
                        url("http://localhost")
                    }
                }
                val client = FileRouteClient(httpClient, HttpRouteClientManager())

                val result = client.downloadRangeToFile(
                    remotePath = "/remote-small.bin",
                    startOffset = 0L,
                    endOffset = payload.size.toLong(),
                    localPath = target.absolutePath,
                    fileSize = payload.size.toLong(),
                ) { _, _ -> }

                assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
                assertEquals("/api/files/read-bytes", captured?.url?.encodedPath)
            }
        }
    }

    @Test
    fun downloadRangeToFilePrefersStreamFileForLargeRanges() = runBlocking {
        SettingsUtils.init(createSettings())
        withStableRuntimeMemory {
            withTempDir("file-route-client-range-large-") { tempDir ->
                val payload = ByteArray(4 * 1024 * 1024 + 1) { index -> (index % 193).toByte() }
                val target = File(tempDir, "large.bin")
                var captured = null as HttpRequestData?
                val engine = MockEngine { request ->
                    captured = request
                    respond(
                        content = ByteReadChannel(payload),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentLength, payload.size.toString())
                    )
                }
                val httpClient = HttpClient(engine) {
                    defaultRequest {
                        url("http://localhost")
                    }
                }
                val client = FileRouteClient(httpClient, HttpRouteClientManager())

                val result = client.downloadRangeToFile(
                    remotePath = "/remote-large.bin",
                    startOffset = 0L,
                    endOffset = payload.size.toLong(),
                    localPath = target.absolutePath,
                    fileSize = payload.size.toLong(),
                ) { _, _ -> }

                assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
                assertEquals("/api/files/stream-file", captured?.url?.encodedPath)
            }
        }
    }

    @Test
    fun downloadRangeToFileKeepsDeviceToLocalRangesOnStreamFileAfterPlannerGrowth() = runBlocking {
        SettingsUtils.init(createSettings())
        withStableRuntimeMemory {
            withTempDir("file-route-client-range-grown-") { tempDir ->
                val payload = ByteArray(4 * 1024 * 1024 + 1) { index -> (index % 197).toByte() }
                val target = File(tempDir, "grown.bin")
                val capturedPaths = mutableListOf<String>()
                val engine = MockEngine { request ->
                    capturedPaths += request.url.encodedPath
                    respond(
                        content = ByteReadChannel(payload),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentLength, payload.size.toString())
                    )
                }
                val httpClient = HttpClient(engine) {
                    defaultRequest {
                        url("http://localhost")
                    }
                }
                val client = FileRouteClient(httpClient, HttpRouteClientManager())
                repeat(4) {
                    client.adaptiveTransferPlan()
                    client.downloadRangeToFile(
                        remotePath = "/remote-grown.bin",
                        startOffset = 0L,
                        endOffset = payload.size.toLong(),
                        localPath = target.absolutePath,
                        fileSize = payload.size.toLong(),
                    ) { _, _ -> }
                }

                val result = client.downloadRangeToFile(
                    remotePath = "/remote-grown.bin",
                    startOffset = 0L,
                    endOffset = payload.size.toLong(),
                    localPath = target.absolutePath,
                    fileSize = payload.size.toLong(),
                ) { _, _ -> }

                assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
                assertTrue(capturedPaths.isNotEmpty())
                assertTrue(
                    capturedPaths.all { path -> path == "/api/files/stream-file" },
                    "Device->Local range downloads must stay on stream-file after planner growth: $capturedPaths"
                )
            }
        }
    }

    @Test
    fun deviceFileClientDownloadRangeToFilePrefersStreamFileForLargeRanges() = runBlocking {
        SettingsUtils.init(createSettings())
        withStableRuntimeMemory {
            withTempDir("file-route-client-interface-range-large-") { tempDir ->
                val payload = ByteArray(4 * 1024 * 1024 + 1) { index -> (index % 181).toByte() }
                val target = File(tempDir, "large-interface.bin")
                val progressEvents = mutableListOf<Pair<Long, Int>>()
                var captured = null as HttpRequestData?
                val engine = MockEngine { request ->
                    captured = request
                    respond(
                        content = ByteReadChannel(payload),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentLength, payload.size.toString())
                    )
                }
                val httpClient = HttpClient(engine) {
                    defaultRequest {
                        url("http://localhost")
                    }
                }
                val client: DeviceFileClient = FileRouteClient(httpClient, HttpRouteClientManager())

                val result = client.downloadRangeToFile(
                    remotePath = "/remote-large.bin",
                    startOffset = 0L,
                    endOffset = payload.size.toLong(),
                    localPath = target.absolutePath,
                    fileSize = payload.size.toLong(),
                ) { offset, bytesWritten ->
                    progressEvents += offset to bytesWritten
                }

                assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
                assertEquals("/api/files/stream-file", captured?.url?.encodedPath)
                assertEquals(payload.size, progressEvents.sumOf { it.second })
                assertContentEquals(
                    payload,
                    FileUtils.readFileRange(
                        FileAccessPermission.Allowed,
                        target.absolutePath,
                        0L,
                        payload.size.toLong(),
                    ).getOrThrow()
                )
            }
        }
    }

    @Test
    fun writeBytesKeepsConnectionReusableForByteRoute() = runBlocking {
        val payload = byteArrayOf(1, 2, 3, 4)
        var captured = null as HttpRequestData?
        val engine = MockEngine { request ->
            captured = request
            respond(
                content = ByteReadChannel(ProtoBufCodec.encode(Result.success(true).toSerializableResult())),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/protobuf")
            )
        }
        val httpClient = HttpClient(engine) {
            defaultRequest {
                url("http://localhost")
            }
        }
        val client = FileRouteClient(httpClient, HttpRouteClientManager())

        val result = client.writeBytes(
            fileSize = payload.size.toLong(),
            blockIndex = 0L,
            blockLength = payload.size.toLong(),
            path = "/remote.bin",
            byteArray = payload,
            startOffset = 0L,
        )

        assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
        val capturedRequest = assertNotNull(captured)
        assertEquals("/api/files/write-bytes", capturedRequest.url.encodedPath)
        assertNull(capturedRequest.headers[HttpHeaders.Connection])
    }

    @Test
    fun streamUploadRangeFromLocalUsesStreamUploadRouteAndStreamingBody() = runBlocking {
        SettingsUtils.init(createSettings())
        withTempDir("file-route-client-stream-upload-") { tempDir ->
            val payload = ByteArray(1024 * 1024 + 17) { index -> (index % 241).toByte() }
            val source = File(tempDir, "source.bin")
            source.writeBytes(payload)
            val progressEvents = mutableListOf<Pair<Long, Int>>()
            var captured = null as HttpRequestData?
            val engine = MockEngine { request ->
                captured = request
                respond(
                    content = ByteReadChannel(ProtoBufCodec.encode(Result.success(true).toSerializableResult())),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/protobuf")
                )
            }
            val httpClient = HttpClient(engine) {
                defaultRequest {
                    url("http://localhost")
                }
            }
            val client = FileRouteClient(httpClient, HttpRouteClientManager())

            val result = client.streamUploadRangeFromLocal(
                sourcePath = source.absolutePath,
                destinationPath = "/remote/target.bin",
                fileSize = payload.size.toLong(),
                sourceOffset = 0L,
                destinationOffset = 0L,
                expectedBytes = payload.size.toLong(),
            ) { offset, bytesWritten ->
                progressEvents += offset to bytesWritten
            }

            assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
            val capturedRequest = assertNotNull(captured)
            assertEquals("/api/files/stream-upload", capturedRequest.url.encodedPath)
            val body = assertIs<OutgoingContent.WriteChannelContent>(capturedRequest.body)
            assertEquals(payload.size.toLong(), body.contentLength)
        }
    }

    @Test
    fun downloadArchiveToLocalUsesArchiveDownloadRoute() = runBlocking {
        SettingsUtils.init(createSettings())
        withTempDir("file-route-client-archive-download-") { tempDir ->
            val payload = byteArrayOf(7, 8, 9)
            val archive = FolderSpanArchiveCodec.encodeForTests(
                listOf(
                    FolderSpanArchiveEntry.directory("nested"),
                    FolderSpanArchiveEntry.file("nested/small.bin", payload),
                )
            )
            var captured = null as HttpRequestData?
            val engine = MockEngine { request ->
                captured = request
                respond(
                    content = ByteReadChannel(archive),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, archive.size.toString())
                )
            }
            val httpClient = HttpClient(engine) {
                defaultRequest {
                    url("http://localhost")
                }
            }
            val client = FileRouteClient(httpClient, HttpRouteClientManager())

            val result = client.downloadArchiveToLocal(
                requestEntries = listOf(
                    FolderSpanArchiveEntryRequest(
                        sourcePath = "/remote/small.bin",
                        relativePath = "nested/small.bin",
                        size = payload.size.toLong(),
                    )
                ),
                destinationRootPath = tempDir.absolutePath,
            )

            assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
            assertEquals("/api/files/archive-download", captured?.url?.encodedPath)
            assertContentEquals(
                payload,
                FileUtils.readFileRange(
                    FileAccessPermission.Allowed,
                    File(tempDir, "nested/small.bin").absolutePath,
                    0L,
                    payload.size.toLong(),
                ).getOrThrow()
            )
            assertEquals(setOf("nested", "nested/small.bin"), result.getOrThrow())
        }
    }

    @Test
    fun downloadArchiveToLocalAcceptsOneMiBEntriesAndReportsEachCompletedEntry() = runBlocking {
        SettingsUtils.init(createSettings())
        withTempDir("file-route-client-archive-download-large-small-") { tempDir ->
            val payload = ByteArray(1024 * 1024) { index -> (index % 251).toByte() }
            val archive = FolderSpanArchiveCodec.encodeForTests(
                listOf(
                    FolderSpanArchiveEntry.file("one-mib.bin", payload),
                    FolderSpanArchiveEntry.file("tiny.bin", byteArrayOf(1, 2, 3)),
                )
            )
            val engine = MockEngine {
                respond(
                    content = ByteReadChannel(archive),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, archive.size.toString())
                )
            }
            val httpClient = HttpClient(engine) {
                defaultRequest {
                    url("http://localhost")
                }
            }
            val client = FileRouteClient(httpClient, HttpRouteClientManager())

            val result = client.downloadArchiveToLocal(
                requestEntries = listOf(
                    FolderSpanArchiveEntryRequest(
                        sourcePath = "/remote/one-mib.bin",
                        relativePath = "one-mib.bin",
                        size = payload.size.toLong(),
                    ),
                    FolderSpanArchiveEntryRequest(
                        sourcePath = "/remote/tiny.bin",
                        relativePath = "tiny.bin",
                        size = 3L,
                    )
                ),
                destinationRootPath = tempDir.absolutePath,
            )

            assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
            assertEquals(setOf("one-mib.bin", "tiny.bin"), result.getOrThrow())
            assertContentEquals(
                payload,
                FileUtils.readFileRange(
                    FileAccessPermission.Allowed,
                    File(tempDir, "one-mib.bin").absolutePath,
                    0L,
                    payload.size.toLong(),
                ).getOrThrow()
            )
        }
    }

    @Test
    fun downloadArchiveToLocalFailureCarriesCompletedEntriesForFallback() = runBlocking {
        SettingsUtils.init(createSettings())
        withTempDir("file-route-client-archive-partial-failure-") { tempDir ->
            val firstPayload = byteArrayOf(1, 2, 3)
            val archive = buildArchiveBytesForTest {
                addFile("done.bin", firstPayload)
                addFileHeader("truncated.bin", declaredSize = 4L)
                addBytes(byteArrayOf(9, 8))
            }
            val engine = MockEngine {
                respond(
                    content = ByteReadChannel(archive),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, archive.size.toString())
                )
            }
            val httpClient = HttpClient(engine) {
                defaultRequest {
                    url("http://localhost")
                }
            }
            val client = FileRouteClient(httpClient, HttpRouteClientManager())

            val result = client.downloadArchiveToLocal(
                requestEntries = listOf(
                    FolderSpanArchiveEntryRequest(
                        sourcePath = "/remote/done.bin",
                        relativePath = "done.bin",
                        size = firstPayload.size.toLong(),
                    ),
                    FolderSpanArchiveEntryRequest(
                        sourcePath = "/remote/truncated.bin",
                        relativePath = "truncated.bin",
                        size = 4L,
                    )
                ),
                destinationRootPath = tempDir.absolutePath,
            )

            assertTrue(result.isFailure)
            assertEquals(setOf("done.bin"), result.exceptionOrNull()?.completedArchiveRelativePaths().orEmpty())
            assertContentEquals(
                firstPayload,
                FileUtils.readFileRange(
                    FileAccessPermission.Allowed,
                    File(tempDir, "done.bin").absolutePath,
                    0L,
                    firstPayload.size.toLong(),
                ).getOrThrow()
            )
        }
    }

    @Test
    fun uploadArchiveFromLocalUsesArchiveUploadRoute() = runBlocking {
        SettingsUtils.init(createSettings())
        withTempDir("file-route-client-archive-upload-") { tempDir ->
            val payload = byteArrayOf(3, 2, 1)
            val source = File(tempDir, "small.bin")
            source.writeBytes(payload)
            var captured = null as HttpRequestData?
            val engine = MockEngine { request ->
                captured = request
                respond(
                    content = ByteReadChannel(ProtoBufCodec.encode(Result.success(true).toSerializableResult())),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/protobuf")
                )
            }
            val httpClient = HttpClient(engine) {
                defaultRequest {
                    url("http://localhost")
                }
            }
            val client = FileRouteClient(httpClient, HttpRouteClientManager())

            val result = client.uploadArchiveFromLocal(
                destinationRootPath = "/remote/target",
                requestEntries = listOf(
                    FolderSpanArchiveEntryRequest(
                        sourcePath = source.absolutePath,
                        relativePath = "small.bin",
                        size = payload.size.toLong(),
                    )
                ),
            )

            assertTrue(result.isSuccess, result.exceptionOrNull()?.stackTraceToString().orEmpty())
            val capturedRequest = assertNotNull(captured)
            assertEquals("/api/files/archive-upload", capturedRequest.url.encodedPath)
            assertNotNull(capturedRequest.headers[FOLDER_SPAN_ARCHIVE_UPLOAD_REQUEST_HEADER])
            assertIs<OutgoingContent.WriteChannelContent>(capturedRequest.body)
            assertEquals(setOf("small.bin"), result.getOrThrow())
        }
    }

    private inline fun withTempDir(prefix: String, block: (File) -> Unit) {
        val tempDir = Files.createTempDirectory(prefix).toFile()
        try {
            block(tempDir)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private class ArchiveBytesBuilderForTest {
        private val bytes = mutableListOf<Byte>()

        fun addFile(relativePath: String, data: ByteArray) {
            addFileHeader(relativePath, data.size.toLong())
            addBytes(data)
        }

        fun addFileHeader(relativePath: String, declaredSize: Long) {
            val headerBytes = FolderSpanArchiveCodec.encodeHeader(
                com.folderspan.service.http.archive.FolderSpanArchiveEntryHeader(
                    relativePath = relativePath,
                    kind = com.folderspan.service.http.archive.FolderSpanArchiveEntryKind.File,
                    size = declaredSize,
                )
            )
            addBytes(FolderSpanArchiveCodec.headerLengthBytes(headerBytes.size))
            addBytes(headerBytes)
        }

        fun addBytes(data: ByteArray) {
            data.forEach { item -> bytes += item }
        }

        fun build(): ByteArray = bytes.toByteArray()
    }

    private fun buildArchiveBytesForTest(block: ArchiveBytesBuilderForTest.() -> Unit): ByteArray {
        return ArchiveBytesBuilderForTest().apply {
            addBytes(FolderSpanArchiveCodec.MAGIC)
            block()
        }.build()
    }

    private inline fun withStableRuntimeMemory(block: () -> Unit) {
        try {
            HttpTransferRuntimeTuning.setMemoryStatusOverrideForTests(
                HttpTransferRuntimeMemoryStatus(
                    availableHeapBytes = 512L * 1024L * 1024L,
                    maxHeapBytes = 1024L * 1024L * 1024L,
                )
            )
            block()
        } finally {
            HttpTransferRuntimeTuning.setMemoryStatusOverrideForTests(null)
        }
    }
}
