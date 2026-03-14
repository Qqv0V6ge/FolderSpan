package app.filemanager.service.http.client

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShareNetworkRouteClientTest {
    @Test
    fun getListAddsApiHeaderAndPassword() = runBlocking {
        var captured = null as HttpRequestData?
        val engine = MockEngine { request ->
            captured = request
            respond(
                content = ByteReadChannel("[]"),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val httpClient = HttpClient(engine)
        val client = ShareNetworkRouteClient(
            baseUrl = "http://localhost:8080",
            password = "secret",
            userAgent = "TestAgent",
            httpClient = httpClient
        )

        val result = client.getList("/")
        assertTrue(result.isSuccess)
        val request = captured
        assertNotNull(request)
        assertEquals("true", request.headers["X-API-Request"])
        assertEquals("TestAgent", request.headers[HttpHeaders.UserAgent])
        assertEquals("secret", request.url.parameters["pwd"])
        assertEquals("/", request.url.encodedPath)
    }

    @Test
    fun writeBytesAddsApiHeaderAndPassword() = runBlocking {
        var captured = null as HttpRequestData?
        val engine = MockEngine { request ->
            captured = request
            respond(
                content = ByteReadChannel("data"),
                status = HttpStatusCode.OK
            )
        }
        val httpClient = HttpClient(engine)
        val client = ShareNetworkRouteClient(
            baseUrl = "http://localhost:8080",
            password = "secret",
            userAgent = "TestAgent",
            httpClient = httpClient
        )

        val output = StringBuilder()
        val result = client.writeBytes("/file.txt") { chunk, _, _ ->
            output.append(chunk.decodeToString())
            Result.success(Unit)
        }
        assertTrue(result.isSuccess)
        assertEquals("data", output.toString())
        val request = captured
        assertNotNull(request)
        assertEquals("true", request.headers["X-API-Request"])
        assertEquals("TestAgent", request.headers[HttpHeaders.UserAgent])
        assertEquals("secret", request.url.parameters["pwd"])
        assertEquals("/file.txt", request.url.encodedPath)
    }

    @Test
    fun calculateCompletedBlocksUsesTransferredBytesInsteadOfReadCount() {
        val totalBytes = 1024L * 1024L * 1024L
        val totalBlocks = 1024L

        assertEquals(
            1L,
            calculateCompletedBlocks(98_722L, totalBytes, HttpRouteClientManager.MAX_LENGTH, totalBlocks)
        )
        assertEquals(
            2L,
            calculateCompletedBlocks((2L * 1024L * 1024L) - 1L, totalBytes, HttpRouteClientManager.MAX_LENGTH, totalBlocks)
        )
    }

    @Test
    fun calculateCompletedBlocksClampsToTotalBlocks() {
        val totalBytes = 3L * 1024L * 1024L
        val totalBlocks = 3L

        assertEquals(
            0L,
            calculateCompletedBlocks(0L, totalBytes, HttpRouteClientManager.MAX_LENGTH, totalBlocks)
        )
        assertEquals(
            3L,
            calculateCompletedBlocks(totalBytes, totalBytes, HttpRouteClientManager.MAX_LENGTH, totalBlocks)
        )
        assertEquals(
            3L,
            calculateCompletedBlocks(totalBytes + 2048L, totalBytes, HttpRouteClientManager.MAX_LENGTH, totalBlocks)
        )
    }

}
