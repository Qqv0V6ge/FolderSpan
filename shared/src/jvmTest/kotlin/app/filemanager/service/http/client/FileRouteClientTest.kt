package app.filemanager.service.http.client

import app.filemanager.createSettings
import app.filemanager.service.data.toSerializableResult
import app.filemanager.service.operation.HttpTransferRuntimeMemoryStatus
import app.filemanager.service.operation.HttpTransferRuntimeTuning
import app.filemanager.service.operation.HttpTransferStatus
import app.filemanager.service.operation.HttpTransferStatusHeaders
import app.filemanager.utils.FileUtils
import app.filemanager.utils.ProtoBufCodec
import app.filemanager.utils.SettingsUtils
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class FileRouteClientTest {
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
                FileUtils.readFileRange(target.absolutePath, 0L, payload.size.toLong()).getOrThrow()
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

    private inline fun withTempDir(prefix: String, block: (File) -> Unit) {
        val tempDir = Files.createTempDirectory(prefix).toFile()
        try {
            block(tempDir)
        } finally {
            tempDir.deleteRecursively()
        }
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
