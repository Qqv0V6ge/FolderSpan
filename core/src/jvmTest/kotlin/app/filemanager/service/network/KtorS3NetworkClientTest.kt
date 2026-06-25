package app.filemanager.service.network

import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkDriveExtras
import app.filemanager.data.main.network.NetworkProtocol
import app.filemanager.data.main.network.S3DriveExtras
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createTempFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KtorS3NetworkClientTest {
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
                        content = ByteReadChannel.Empty,
                        status = HttpStatusCode.OK,
                        headers = headersOf()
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

    private fun buildNetwork(): Network {
        return Network(
            name = "S3",
            pathSeparator = "/",
            protocol = NetworkProtocol.S3.name,
            host = "https://example.com",
            username = "access-key",
            password = "secret-key",
            extras = NetworkDriveExtras(
                s3 = S3DriveExtras(
                    bucket = "demo-bucket",
                    region = "us-east-1",
                    endpoint = "https://example.com",
                    forcePathStyle = true
                )
            )
        )
    }

    private companion object {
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
