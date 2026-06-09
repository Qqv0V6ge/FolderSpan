package app.filemanager.routes

import app.filemanager.service.data.DISCOVERY_PING_HEADER
import app.filemanager.service.data.WRITE_BYTES_STREAM_REQUEST_HEADER
import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.service.http.crypto.*
import app.filemanager.service.operation.HttpTransferStatusHeaders
import app.filemanager.test.createInMemorySettings
import app.filemanager.utils.SettingsUtils
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class RawHttpEncryptedPayloadTest {
    @Test
    fun requestDecryptsEncryptedBodyAndAuthorizationHeader() {
        SettingsUtils.init(createInMemorySettings(SettingsUtils.KEY_CRYPTO_KEY to "test-http-key"))
        val plain = byteArrayOf(7, 8, 9)
        val request = RawHttpRequest(
            method = "POST",
            path = "/api/devices/heartbeat",
            headers = mapOf(
                HTTP_ENCRYPTED_PAYLOAD_HEADER.lowercase() to HTTP_ENCRYPTED_PAYLOAD_VERSION,
                HTTP_ENCRYPTED_AUTHORIZATION_HEADER.lowercase() to encryptHttpHeaderValue("Bearer token-1"),
            ),
            body = encryptHttpBody(plain),
        )

        val decrypted = request.withDecryptedHttpPayload()

        assertContentEquals(plain, decrypted.body)
        assertEquals("token-1", decrypted.authToken())
    }

    @Test
    fun responseEncryptsByteBody() = runBlocking {
        SettingsUtils.init(createInMemorySettings(SettingsUtils.KEY_CRYPTO_KEY to "test-http-key"))
        val plain = "ok".encodeToByteArray()
        val response = RawHttpResponse.bytes(200, body = plain).withEncryptedHttpPayload()

        assertEquals(HTTP_ENCRYPTED_PAYLOAD_VERSION, response.headers[HTTP_ENCRYPTED_PAYLOAD_HEADER])
        val encrypted = (response.body as RawHttpBody.Bytes).bytes
        assertContentEquals(plain, decryptHttpBody(encrypted))
    }

    @Test
    fun plainHttpTransportMarkerIsDetected() {
        val request = RawHttpRequest(
            method = "POST",
            path = "/ping",
            headers = mapOf(HTTP_PLAINTEXT_TRANSPORT_HEADER.lowercase() to "true"),
        )

        assertTrue(request.isPlainHttpTransport())
    }

    @Test
    fun commonHeadersAllowBrowserDeviceApiCors() {
        val headers = commonHeaders()

        assertEquals("*", headers["Access-Control-Allow-Origin"])
        assertEquals("POST, OPTIONS", headers["Access-Control-Allow-Methods"])
        assertEquals("true", headers["Access-Control-Allow-Private-Network"])
        assertEquals("86400", headers["Access-Control-Max-Age"])

        val allowedHeaders = headers.getValue("Access-Control-Allow-Headers").splitHeaderList()
        assertContains(allowedHeaders, "Content-Type")
        assertContains(allowedHeaders, DISCOVERY_PING_HEADER)
        assertContains(allowedHeaders, WRITE_BYTES_STREAM_REQUEST_HEADER)
        assertContains(allowedHeaders, HTTP_ENCRYPTED_PAYLOAD_HEADER)
        assertContains(allowedHeaders, HTTP_ENCRYPTED_AUTHORIZATION_HEADER)
        assertContains(allowedHeaders, HTTP_ENCRYPTED_WRITE_BYTES_REQUEST_HEADER)

        val exposedHeaders = headers.getValue("Access-Control-Expose-Headers").splitHeaderList()
        assertContains(exposedHeaders, HTTP_ENCRYPTED_PAYLOAD_HEADER)
        assertContains(exposedHeaders, HttpTransferStatusHeaders.VERSION)
        assertContains(exposedHeaders, HttpTransferStatusHeaders.RECOMMENDED_CHUNK_BYTES)
        assertContains(exposedHeaders, HttpTransferStatusHeaders.RETRY_AFTER_MILLIS)
    }

    @Test
    fun fileBatchPreservesExtraTransferStatusHeaders() {
        val extraHeaders = mapOf(
            HttpTransferStatusHeaders.VERSION to "1",
            HttpTransferStatusHeaders.RECOMMENDED_PARALLEL_REQUESTS to "2",
        )

        val response = RawHttpApiDispatcher().fileBatch(
            Result.success(listOf(Result.success(true))),
            extraHeaders = extraHeaders,
        )

        assertEquals("1", response.headers[HttpTransferStatusHeaders.VERSION])
        assertEquals("2", response.headers[HttpTransferStatusHeaders.RECOMMENDED_PARALLEL_REQUESTS])
    }

    @Test
    fun deviceTransferStatusHeadersAdvertiseDeviceDirectParallelLimit() = runBlocking {
        val headers = deviceTransferStatusHeaders()

        assertEquals(
            HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS.toString(),
            headers[HttpTransferStatusHeaders.MAX_PARALLEL_REQUESTS],
        )
    }

    private fun String.splitHeaderList(): List<String> {
        return split(",").map { item -> item.trim() }
    }
}
