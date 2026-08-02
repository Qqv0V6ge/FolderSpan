package com.folderspan.service.network

import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkDriveExtras
import com.folderspan.data.main.network.NetworkProtocol
import com.folderspan.data.main.network.S3DriveExtras
import com.folderspan.exception.NetworkUnsupportedException
import com.folderspan.security.SecurityBoundaryException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createTempFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KtorS3NetworkClientTest {
    @Test
    fun plaintextEndpointIsRejectedBeforeCreatingSignedRequests() {
        val insecureNetwork = buildNetwork(endpoint = "http://example.com")

        assertFailsWith<IllegalArgumentException> {
            KtorS3NetworkClient(insecureNetwork)
        }
    }

    @Test
    fun downloadSizeBudgetAcceptsExactLimitAndRejectsOneOverBeforeCreatingFile() = runBlocking {
        val acceptedTarget = createTempFile(prefix = "s3-download-exact-", suffix = ".bin")
            .toFile()
            .apply { delete() }
        val rejectedTarget = createTempFile(prefix = "s3-download-over-", suffix = ".bin")
            .toFile()
            .apply { delete() }
        try {
            val acceptedEngine = MockEngine {
                respond(
                    content = ByteReadChannel(byteArrayOf(1, 2, 3, 4)),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, "4"),
                )
            }
            val acceptedClient = KtorS3NetworkClient(
                network = buildNetwork(),
                overrideClient = HttpClient(acceptedEngine),
                maxDownloadBytes = 4L,
            )

            val accepted = acceptedClient.download(
                remotePath = "/accepted.bin",
                localPath = acceptedTarget.absolutePath,
                size = 4L,
                onProgress = { _, _ -> },
            )

            assertTrue(accepted.isSuccess)
            assertContentEquals(byteArrayOf(1, 2, 3, 4), acceptedTarget.readBytes())

            val rejectedEngine = MockEngine {
                respond(
                    content = ByteReadChannel(byteArrayOf(9)),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, "5"),
                )
            }
            val rejectedClient = KtorS3NetworkClient(
                network = buildNetwork(),
                overrideClient = HttpClient(rejectedEngine),
                maxDownloadBytes = 4L,
            )

            val rejected = rejectedClient.download(
                remotePath = "/rejected.bin",
                localPath = rejectedTarget.absolutePath,
                size = 0L,
                onProgress = { _, _ -> },
            )

            assertTrue(rejected.isFailure)
            assertTrue(rejected.exceptionOrNull() is SecurityBoundaryException)
            assertFalse(rejectedTarget.exists())
        } finally {
            acceptedTarget.delete()
            rejectedTarget.delete()
        }
    }

    @Test
    fun copyFileUsesS3ServerSideCopyWithoutDownloadUploadOrDeleteFallback() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond(
                content = ByteReadChannel(COPY_OBJECT_SUCCESS_RESPONSE),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))

        val result = client.copyFile("/source/file.txt", "/target/file.txt")

        assertTrue(result.isSuccess)
        assertEquals(1, requests.size)
        val request = requests.single()
        assertEquals(HttpMethod.Put, request.method)
        assertEquals("/demo-bucket/target/file.txt", request.url.encodedPath)
        assertEquals("demo-bucket/source/file.txt", request.headers["x-amz-copy-source"])
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            request.headers["x-amz-content-sha256"],
        )
    }

    @Test
    fun copyFileTreatsEmbeddedS3ErrorInSuccessfulHttpResponseAsFailure() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond(
                content = ByteReadChannel(
                    """<Error><Code>AccessDenied</Code><Message>copy denied</Message></Error>"""
                ),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))

        val result = client.copyFile("/source/file.txt", "/target/file.txt")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("AccessDenied"))
        assertEquals(1, requests.size)
    }

    @Test
    fun copyFileFailsWhenSuccessfulHttpResponseBodyCannotBeRead() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            val brokenBody = ByteChannel().apply {
                cancel(IllegalStateException("broken copy response"))
            }
            respond(
                content = brokenBody,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))

        val result = client.copyFile("/source/file.txt", "/target/file.txt")

        assertTrue(result.isFailure)
        assertEquals(1, requests.size)
    }

    @Test
    fun copyFileRejectsEmptySuccessfulHttpResponse() = runBlocking {
        val engine = MockEngine {
            respond(
                content = ByteReadChannel.Empty,
                status = HttpStatusCode.OK,
                headers = headersOf(),
            )
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))

        val result = client.copyFile("/source/file.txt", "/target/file.txt")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("CopyObjectResult"))
    }

    @Test
    fun copyFileReportsUnsupportedWhenServerDoesNotImplementCopyObject() = runBlocking {
        val engine = MockEngine {
            respond(
                content = ByteReadChannel.Empty,
                status = HttpStatusCode.NotImplemented,
                headers = headersOf(),
            )
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))

        val result = client.copyFile("/source/file.txt", "/target/file.txt")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is NetworkUnsupportedException)
    }

    @Test
    fun createFolderPreservesTrailingSlashInRequestPath() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            when (request.method) {
                HttpMethod.Head -> respond(
                    content = ByteReadChannel.Empty,
                    status = HttpStatusCode.NotFound,
                    headers = headersOf()
                )

                HttpMethod.Put -> respond(
                    content = ByteReadChannel.Empty,
                    status = HttpStatusCode.OK,
                    headers = headersOf()
                )

                else -> error("Unexpected request: ${request.method.value} ${request.url}")
            }
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))

        val result = client.createFolder("/parent/new-folder")

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(
                HttpMethod.Head to "/demo-bucket/parent/",
                HttpMethod.Put to "/demo-bucket/parent/",
                HttpMethod.Head to "/demo-bucket/parent/new-folder/",
                HttpMethod.Put to "/demo-bucket/parent/new-folder/",
            ),
            requests.map { it.method to it.url.encodedPath }
        )
    }

    @Test
    fun uploadCreatesParentDirectoryMarkersBeforeUploadingObject() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            when (request.method) {
                HttpMethod.Head -> respond(
                    content = ByteReadChannel.Empty,
                    status = HttpStatusCode.NotFound,
                    headers = headersOf()
                )

                HttpMethod.Put -> respond(
                    content = ByteReadChannel.Empty,
                    status = HttpStatusCode.OK,
                    headers = headersOf()
                )

                else -> error("Unexpected request: ${request.method.value} ${request.url}")
            }
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))
        val localFile = createTempFile(prefix = "s3-parent-", suffix = ".txt").toFile()
        localFile.writeText("hello")

        try {
            val result = client.upload(
                localPath = localFile.absolutePath,
                remotePath = "/parent/new-folder/file.txt",
                size = localFile.length(),
                onProgress = { _, _ -> }
            )

            assertTrue(result.isSuccess)
            assertEquals(
                listOf(
                    HttpMethod.Head to "/demo-bucket/parent/new-folder/file.txt",
                    HttpMethod.Head to "/demo-bucket/parent/",
                    HttpMethod.Put to "/demo-bucket/parent/",
                    HttpMethod.Head to "/demo-bucket/parent/new-folder/",
                    HttpMethod.Put to "/demo-bucket/parent/new-folder/",
                    HttpMethod.Put to "/demo-bucket/parent/new-folder/file.txt",
                ),
                requests.map { it.method to it.url.encodedPath }
            )
        } finally {
            localFile.delete()
        }
    }

    @Test
    fun createFolderSkipsExistingParentMarker() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            when (request.method) {
                HttpMethod.Head -> {
                    val status = if (request.url.encodedPath == "/demo-bucket/parent/") {
                        HttpStatusCode.OK
                    } else {
                        HttpStatusCode.NotFound
                    }
                    respond(
                        content = ByteReadChannel.Empty,
                        status = status,
                        headers = headersOf()
                    )
                }

                HttpMethod.Put -> respond(
                    content = ByteReadChannel.Empty,
                    status = HttpStatusCode.OK,
                    headers = headersOf()
                )

                else -> error("Unexpected request: ${request.method.value} ${request.url}")
            }
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))

        val result = client.createFolder("/parent/new-folder")

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(
                HttpMethod.Head to "/demo-bucket/parent/",
                HttpMethod.Head to "/demo-bucket/parent/new-folder/",
                HttpMethod.Put to "/demo-bucket/parent/new-folder/",
            ),
            requests.map { it.method to it.url.encodedPath }
        )
    }

    @Test
    fun createFolderPreservesTrailingSlashInRequestPathForLeafMarker() = runBlocking {
        var captured: HttpRequestData? = null
        val engine = MockEngine { request ->
            if (request.method == HttpMethod.Put && request.url.encodedPath == "/demo-bucket/parent/new-folder/") {
                captured = request
            }
            respond(
                content = ByteReadChannel.Empty,
                status = if (request.method == HttpMethod.Head) HttpStatusCode.NotFound else HttpStatusCode.OK,
                headers = headersOf()
            )
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))

        val result = client.createFolder("/parent/new-folder")

        assertTrue(result.isSuccess)
        val request = assertNotNull(captured)
        assertEquals("/demo-bucket/parent/new-folder/", request.url.encodedPath)
    }

    @Test
    fun renameEmptyDirectoryPreservesMarkerObjectSlash() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            when (request.method) {
                HttpMethod.Head -> respond(
                    content = ByteReadChannel.Empty,
                    status = HttpStatusCode.NotFound,
                    headers = headersOf()
                )

                HttpMethod.Get -> {
                    assertEquals("2", request.url.parameters["list-type"])
                    assertEquals("source/", request.url.parameters["prefix"])
                    respond(
                        content = ByteReadChannel(LIST_SOURCE_DIRECTORY_RESPONSE),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/xml")
                    )
                }

                HttpMethod.Put -> {
                    assertEquals("/demo-bucket/target/", request.url.encodedPath)
                    assertEquals("demo-bucket/source/", request.headers["x-amz-copy-source"])
                    assertEquals(listOf("demo-bucket/source/"), request.headers.getAll("x-amz-copy-source"))
                    assertEquals(
                        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                        request.headers["x-amz-content-sha256"]
                    )
                    respond(
                        content = ByteReadChannel(COPY_OBJECT_SUCCESS_RESPONSE),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/xml"),
                    )
                }

                HttpMethod.Delete -> {
                    assertEquals("/demo-bucket/source/", request.url.encodedPath)
                    respond(
                        content = ByteReadChannel.Empty,
                        status = HttpStatusCode.NoContent,
                        headers = headersOf()
                    )
                }

                else -> error("Unexpected request: ${request.method.value} ${request.url}")
            }
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))

        val result = client.rename("/source", "/target")

        assertTrue(result.isSuccess)
        assertTrue(requests.any { it.method == HttpMethod.Get && it.url.parameters["prefix"] == "source/" })
        assertTrue(requests.any { it.method == HttpMethod.Put && it.url.encodedPath == "/demo-bucket/target/" })
        assertTrue(requests.any { it.method == HttpMethod.Delete && it.url.encodedPath == "/demo-bucket/source/" })
    }

    @Test
    fun uploadEncodesPlusAndAtInObjectKey() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            when (request.method) {
                HttpMethod.Head -> respond(
                    content = ByteReadChannel.Empty,
                    status = HttpStatusCode.NotFound,
                    headers = headersOf()
                )

                HttpMethod.Put -> respond(
                    content = ByteReadChannel.Empty,
                    status = HttpStatusCode.OK,
                    headers = headersOf()
                )

                else -> error("Unexpected request: ${request.method.value} ${request.url}")
            }
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))
        val localFile = createTempFile(prefix = "s3-upload-", suffix = ".txt").toFile()
        localFile.writeText("hello")

        try {
            val remotePath =
                "/node_modules/.pnpm/@inquirer+select@4.4.2/node_modules/@inquirer/core/file.d.ts"

            val result = client.upload(
                localFile.absolutePath,
                remotePath,
                localFile.length(),
                onProgress = { _, _ -> }
            )

            assertTrue(result.isSuccess)
            val expectedPath =
                "/demo-bucket/node_modules/.pnpm/%40inquirer%2Bselect%404.4.2/node_modules/%40inquirer/core/file.d.ts"
            val headRequest = requests.firstOrNull { it.method == HttpMethod.Head && !it.url.encodedPath.endsWith('/') }
            val putRequest = requests.lastOrNull { it.method == HttpMethod.Put && !it.url.encodedPath.endsWith('/') }
            assertNotNull(headRequest)
            assertNotNull(putRequest)
            assertEquals(expectedPath, headRequest.url.encodedPath)
            assertEquals(expectedPath, putRequest.url.encodedPath)
        } finally {
            localFile.delete()
        }
    }

    @Test
    fun listRejectsRepeatedContinuationTokens() = runBlocking {
        var requestCount = 0
        val engine = MockEngine {
            requestCount++
            respond(
                content = ByteReadChannel(
                    """
                    <ListBucketResult>
                      <IsTruncated>true</IsTruncated>
                      <NextContinuationToken>repeated-token</NextContinuationToken>
                    </ListBucketResult>
                    """.trimIndent(),
                ),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }
        val client = KtorS3NetworkClient(buildNetwork(), HttpClient(engine))

        val result = client.list("/")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("repeated", ignoreCase = true))
        assertEquals(2, requestCount)
    }

    @Test
    fun listRejectsMissingContinuationTokenAndOversizedDeclaredResponses() = runBlocking {
        val missingTokenEngine = MockEngine {
            respond(
                content = ByteReadChannel(
                    "<ListBucketResult><IsTruncated>true</IsTruncated></ListBucketResult>",
                ),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }
        val missingTokenResult = KtorS3NetworkClient(
            buildNetwork(),
            HttpClient(missingTokenEngine),
        ).list("/")
        assertTrue(missingTokenResult.isFailure)
        assertTrue(
            missingTokenResult.exceptionOrNull()?.message.orEmpty()
                .contains("missing", ignoreCase = true),
        )

        val oversizedEngine = MockEngine {
            respond(
                content = ByteReadChannel("<ListBucketResult/>"),
                status = HttpStatusCode.OK,
                headers = headersOf(
                    HttpHeaders.ContentLength,
                    (8L * 1024L * 1024L + 1L).toString(),
                ),
            )
        }
        val oversizedResult = KtorS3NetworkClient(
            buildNetwork(),
            HttpClient(oversizedEngine),
        ).list("/")
        assertTrue(oversizedResult.isFailure)
        assertTrue(
            oversizedResult.exceptionOrNull()?.message.orEmpty().let { message ->
                message.contains("byte", ignoreCase = true) ||
                    message.contains("length", ignoreCase = true)
            },
        )
    }

    @Test
    fun listDeduplicatesRepeatedDirectoriesAndBoundsEntryNames() = runBlocking {
        val boundaryName = "a".repeat(MAX_REMOTE_ENTRY_NAME_BYTES)
        val acceptedEngine = MockEngine {
            respond(
                content = ByteReadChannel(
                    """
                    <ListBucketResult>
                      <IsTruncated>false</IsTruncated>
                      <CommonPrefixes><Prefix>repeat/</Prefix></CommonPrefixes>
                      <CommonPrefixes><Prefix>repeat/</Prefix></CommonPrefixes>
                      <Contents><Key>$boundaryName</Key><Size>1</Size></Contents>
                    </ListBucketResult>
                    """.trimIndent(),
                ),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }
        val accepted = KtorS3NetworkClient(
            buildNetwork(),
            HttpClient(acceptedEngine),
        ).list("/")

        assertTrue(accepted.isSuccess)
        assertEquals(2, accepted.getOrThrow().size)
        assertEquals(1, accepted.getOrThrow().count { item -> item.name == "repeat" })

        listOf("%2e%2e", "a".repeat(MAX_REMOTE_ENTRY_NAME_BYTES + 1)).forEach { maliciousName ->
            val rejectedEngine = MockEngine {
                respond(
                    content = ByteReadChannel(
                        "<ListBucketResult><Contents><Key>$maliciousName</Key><Size>1</Size></Contents></ListBucketResult>",
                    ),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/xml"),
                )
            }
            val rejected = KtorS3NetworkClient(
                buildNetwork(),
                HttpClient(rejectedEngine),
            ).list("/")

            assertTrue(rejected.isFailure, "nameLength=${maliciousName.length}")
        }
    }

    @Test
    fun listRejectsOversizedUndeclaredResponseBody() = runBlocking {
        val oversizedXml = "<ListBucketResult>" +
            " ".repeat(8 * 1024 * 1024 + 1) +
            "</ListBucketResult>"
        val engine = MockEngine {
            respond(
                content = ByteReadChannel(oversizedXml),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }

        val result = KtorS3NetworkClient(buildNetwork(), HttpClient(engine)).list("/")

        assertTrue(result.isFailure)
    }

    private fun buildNetwork(endpoint: String = "https://example.com"): Network {
        return Network(
            name = "S3",
            pathSeparator = "/",
            protocol = NetworkProtocol.S3.name,
            host = endpoint,
            username = "access-key",
            password = "secret-key",
            extras = NetworkDriveExtras(
                s3 = S3DriveExtras(
                    bucket = "demo-bucket",
                    region = "us-east-1",
                    endpoint = endpoint,
                    forcePathStyle = true
                )
            )
        )
    }

    private companion object {
        private const val COPY_OBJECT_SUCCESS_RESPONSE = """
<CopyObjectResult>
  <ETag>&quot;copy-etag&quot;</ETag>
  <LastModified>2026-07-18T00:00:00.000Z</LastModified>
</CopyObjectResult>
"""

        private const val LIST_SOURCE_DIRECTORY_RESPONSE = """
<ListBucketResult>
  <Contents>
    <Key>source/</Key>
    <LastModified>2026-03-18T00:00:00.000Z</LastModified>
    <Size>0</Size>
  </Contents>
</ListBucketResult>
"""
    }
}
