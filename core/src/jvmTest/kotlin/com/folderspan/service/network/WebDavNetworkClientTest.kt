package com.folderspan.service.network

import com.folderspan.data.main.network.*
import com.folderspan.exception.NetworkUnsupportedException
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WebDavNetworkClientTest {
    @Test
    fun copyFileUsesWebDavCopyWithoutDownloadOrUploadFallback() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond(
                content = ByteReadChannel.Empty,
                status = HttpStatusCode.Created,
                headers = headersOf()
            )
        }
        val client = WebDavNetworkClient(
            buildNetwork(WebDavDriveExtras()),
            HttpClient(engine),
        )

        val result = client.copyFile("/source/file.txt", "/target/file.txt")

        assertTrue(result.isSuccess)
        assertEquals(1, requests.size)
        val request = requests.single()
        assertEquals(HttpMethod("COPY"), request.method)
        assertEquals("/webdav/source/file.txt", request.url.encodedPath)
        assertEquals(
            "https://example.com/webdav/target/file.txt",
            request.headers[HttpHeaders.Destination],
        )
        assertEquals("T", request.headers["Overwrite"])
    }

    @Test
    fun copyFileReportsUnsupportedWhenServerRejectsCopyMethod() = runBlocking {
        val engine = MockEngine {
            respond(
                content = ByteReadChannel.Empty,
                status = HttpStatusCode.MethodNotAllowed,
                headers = headersOf(),
            )
        }
        val client = WebDavNetworkClient(
            buildNetwork(WebDavDriveExtras()),
            HttpClient(engine),
        )

        val result = client.copyFile("/source/file.txt", "/target/file.txt")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is NetworkUnsupportedException)
    }

    @Test
    fun downloadRejectsOversizedErrorResponseBeforeBuffering() = runBlocking {
        val engine = MockEngine {
            respond(
                content = ByteReadChannel("error"),
                status = HttpStatusCode.BadGateway,
                headers = headersOf(
                    HttpHeaders.ContentLength,
                    (NetworkSecurityDefaults.networkWork.maxResponseBytes + 1L).toString(),
                ),
            )
        }
        val client = WebDavNetworkClient(
            buildNetwork(WebDavDriveExtras()),
            HttpClient(engine),
        )

        val result = client.download(
            remotePath = "/source/file.txt",
            localPath = "/unused",
            size = 0L,
            onProgress = { _, _ -> },
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityBoundaryException)
    }

    @Test
    fun downloadSizeBudgetAcceptsExactLimitAndRejectsOneOverBeforeCreatingFile() = runBlocking {
        val tempDirectory = Files.createTempDirectory("webdav-download-budget-").toFile()
        try {
            val acceptedTarget = tempDirectory.resolve("accepted.bin")
            val acceptedEngine = MockEngine {
                respond(
                    content = ByteReadChannel(byteArrayOf(1, 2, 3, 4)),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, "4"),
                )
            }
            val acceptedClient = WebDavNetworkClient(
                network = buildNetwork(WebDavDriveExtras()),
                overrideClient = HttpClient(acceptedEngine),
                maxDownloadBytes = 4L,
            )

            val accepted = acceptedClient.download(
                remotePath = "/source/accepted.bin",
                localPath = acceptedTarget.absolutePath,
                size = 4L,
                onProgress = { _, _ -> },
            )

            assertTrue(accepted.isSuccess)
            assertContentEquals(byteArrayOf(1, 2, 3, 4), acceptedTarget.readBytes())

            val rejectedTarget = tempDirectory.resolve("rejected.bin")
            val rejectedEngine = MockEngine {
                respond(
                    content = ByteReadChannel(byteArrayOf(9)),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, "5"),
                )
            }
            val rejectedClient = WebDavNetworkClient(
                network = buildNetwork(WebDavDriveExtras()),
                overrideClient = HttpClient(rejectedEngine),
                maxDownloadBytes = 4L,
            )

            val rejected = rejectedClient.download(
                remotePath = "/source/rejected.bin",
                localPath = rejectedTarget.absolutePath,
                size = 0L,
                onProgress = { _, _ -> },
            )

            assertTrue(rejected.isFailure)
            assertTrue(rejected.exceptionOrNull() is SecurityBoundaryException)
            assertFalse(rejectedTarget.exists())
        } finally {
            tempDirectory.deleteRecursively()
        }
    }

    @Test
    fun listAddsTokenAndCustomHeadersAndParsesEntries() = runBlocking {
        var captured: HttpRequestData? = null
        val engine = MockEngine { request ->
            captured = request
            respond(
                content = ByteReadChannel(PROPFIND_RESPONSE),
                status = HttpStatusCode.MultiStatus,
                headers = headersOf(HttpHeaders.ContentType, "application/xml")
            )
        }
        val httpClient = HttpClient(engine)
        val network = buildNetwork(
            WebDavDriveExtras(
                authType = WebDavAuthType.Token,
                token = "secret-token",
                tokenHeaderName = "Authorization",
                tokenPrefix = "Bearer",
                headers = mapOf(
                    "Authorization" to "Override",
                    "X-Custom" to "Value"
                )
            )
        )
        val client = WebDavNetworkClient(network, httpClient)

        val result = client.list("/")
        assertTrue(result.isSuccess)
        val entries = result.getOrDefault(emptyList())
        assertEquals(1, entries.size)
        assertEquals("file.txt", entries.first().name)
        assertEquals("/file.txt", entries.first().path)

        val request = captured
        assertNotNull(request)
        assertEquals("Override", request.headers[HttpHeaders.Authorization])
        assertEquals("Value", request.headers["X-Custom"])
    }

    @Test
    fun listRejectsOversizedPropfindResponseBeforeParsing() = runBlocking {
        val engine = MockEngine {
            respond(
                content = ByteReadChannel("<d:multistatus xmlns:d=\"DAV:\"/>"),
                status = HttpStatusCode.MultiStatus,
                headers = headersOf(
                    HttpHeaders.ContentLength,
                    (8L * 1024L * 1024L + 1L).toString(),
                ),
            )
        }
        val client = WebDavNetworkClient(
            buildNetwork(WebDavDriveExtras()),
            HttpClient(engine),
        )

        val result = client.list("/")

        assertTrue(result.isFailure)
        assertTrue(
            result.exceptionOrNull()?.message.orEmpty().let { message ->
                message.contains("byte", ignoreCase = true) ||
                    message.contains("length", ignoreCase = true)
            },
        )
    }

    @Test
    fun listRejectsRepeatedPathsAndMalformedOrOversizedNames() = runBlocking {
        val repeatedBlock = """
          <d:response>
            <d:href>/webdav/repeat.txt</d:href>
            <d:propstat><d:prop><d:displayname>repeat.txt</d:displayname></d:prop></d:propstat>
          </d:response>
        """.trimIndent()
        val repeatedEngine = MockEngine {
            respond(
                content = ByteReadChannel(
                    "<d:multistatus xmlns:d=\"DAV:\">$repeatedBlock$repeatedBlock</d:multistatus>",
                ),
                status = HttpStatusCode.MultiStatus,
                headers = headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }
        val repeated = WebDavNetworkClient(
            buildNetwork(WebDavDriveExtras()),
            HttpClient(repeatedEngine),
        ).list("/")
        assertTrue(repeated.isFailure)

        listOf("../escape", "a".repeat(MAX_REMOTE_ENTRY_NAME_BYTES + 1)).forEach { maliciousName ->
            val encodedPathName = "safe.txt"
            val maliciousEngine = MockEngine {
                respond(
                    content = ByteReadChannel(
                        """
                        <d:multistatus xmlns:d="DAV:">
                          <d:response>
                            <d:href>/webdav/$encodedPathName</d:href>
                            <d:propstat><d:prop><d:displayname>$maliciousName</d:displayname></d:prop></d:propstat>
                          </d:response>
                        </d:multistatus>
                        """.trimIndent(),
                    ),
                    status = HttpStatusCode.MultiStatus,
                    headers = headersOf(HttpHeaders.ContentType, "application/xml"),
                )
            }
            val rejected = WebDavNetworkClient(
                buildNetwork(WebDavDriveExtras()),
                HttpClient(maliciousEngine),
            ).list("/")
            assertTrue(rejected.isFailure, "nameLength=${maliciousName.length}")
        }
    }

    @Test
    fun listHonorsOutboundTimeoutForSlowProtocolServer() = runBlocking {
        val engine = MockEngine {
            delay(100)
            respond(
                content = ByteReadChannel(PROPFIND_RESPONSE),
                status = HttpStatusCode.MultiStatus,
                headers = headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }
        val httpClient = HttpClient(engine) {
            install(HttpTimeout) {
                requestTimeoutMillis = 10
            }
        }
        val client = WebDavNetworkClient(buildNetwork(WebDavDriveExtras()), httpClient)

        val result = client.list("/")

        assertTrue(result.isFailure)
    }

    private fun buildNetwork(webdav: WebDavDriveExtras): Network {
        return Network(
            name = "WebDav",
            pathSeparator = "/",
            protocol = NetworkProtocol.WebDav.name,
            host = "https://example.com/webdav",
            username = "user",
            password = "pass",
            extras = NetworkDriveExtras(webdav = webdav)
        )
    }

    private companion object {
        private const val PROPFIND_RESPONSE = """
<?xml version=\"1.0\" encoding=\"utf-8\"?>
<d:multistatus xmlns:d=\"DAV:\">
  <d:response>
    <d:href>/webdav/</d:href>
    <d:propstat>
      <d:prop>
        <d:resourcetype><d:collection/></d:resourcetype>
      </d:prop>
    </d:propstat>
  </d:response>
  <d:response>
    <d:href>/webdav/file.txt</d:href>
    <d:propstat>
      <d:prop>
        <d:displayname>file.txt</d:displayname>
        <d:getcontentlength>12</d:getcontentlength>
      </d:prop>
    </d:propstat>
  </d:response>
</d:multistatus>
"""
    }
}
