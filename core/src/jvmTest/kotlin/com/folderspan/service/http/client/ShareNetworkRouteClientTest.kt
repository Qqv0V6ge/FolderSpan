package com.folderspan.service.http.client

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
            baseUrl = "https://localhost:8080",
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
        assertEquals("secret", request.headers["X-FolderSpan-Link-Password"])
        assertEquals(null, request.url.parameters["pwd"])
        assertEquals("/", request.url.encodedPath)
    }

    @Test
    fun getListRejectsDeclaredOversizedResponseBeforeMaterialization() = runBlocking {
        val declaredLength = NetworkSecurityDefaults.networkWork.maxResponseBytes + 1L
        val engine = MockEngine {
            respond(
                content = ByteReadChannel(ByteArray(declaredLength.toInt())),
                status = HttpStatusCode.OK,
                headers = headersOf(
                    HttpHeaders.ContentType to listOf("application/json"),
                    HttpHeaders.ContentLength to listOf(declaredLength.toString()),
                ),
            )
        }
        val client = ShareNetworkRouteClient(
            baseUrl = "https://localhost:8080",
            password = "",
            userAgent = "TestAgent",
            httpClient = HttpClient(engine),
        )

        val result = client.getList("/")

        assertTrue(result.isFailure)
        assertEquals("RESPONSE_BYTES", (result.exceptionOrNull() as SecurityBoundaryException).code)
    }

    @Test
    fun linkShareListItemCountUsesFiniteParserBudget() {
        val error = assertFailsWith<SecurityBoundaryException> {
            validateShareNetworkListItemCount(itemCount = 3, maxItems = 2)
        }

        assertEquals("RESPONSE_ITEMS", error.code)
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
            baseUrl = "https://localhost:8080",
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
        assertEquals("secret", request.headers["X-FolderSpan-Link-Password"])
        assertEquals(null, request.url.parameters["pwd"])
        assertEquals("/file.txt", request.url.encodedPath)
    }

    @Test
    fun calculateCompletedBlocksUsesTransferredBytesInsteadOfReadCount() {
        val totalBytes = HttpRouteClientManager.MAX_LENGTH.toLong() * 1024L
        val totalBlocks = 1024L

        assertEquals(
            1L,
            calculateCompletedBlocks(98_722L, totalBytes, HttpRouteClientManager.MAX_LENGTH, totalBlocks)
        )
        assertEquals(
            2L,
            calculateCompletedBlocks(
                (2L * HttpRouteClientManager.MAX_LENGTH.toLong()) - 1L,
                totalBytes,
                HttpRouteClientManager.MAX_LENGTH,
                totalBlocks
            )
        )
    }

    @Test
    fun calculateCompletedBlocksClampsToTotalBlocks() {
        val totalBytes = 3L * HttpRouteClientManager.MAX_LENGTH.toLong()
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
