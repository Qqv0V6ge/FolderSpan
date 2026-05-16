package app.filemanager.routes

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RawHttpKeepAliveTest {
    @Test
    fun http11KeepsConnectionByDefault() {
        val request = RawHttpRequest(
            method = "POST",
            path = "/api/files/read-bytes",
            protocolVersion = "HTTP/1.1",
        )

        assertTrue(request.shouldKeepAliveConnection())
    }

    @Test
    fun connectionCloseDisablesKeepAlive() {
        val request = RawHttpRequest(
            method = "POST",
            path = "/api/files/read-bytes",
            protocolVersion = "HTTP/1.1",
            headers = mapOf("connection" to "keep-alive, close"),
        )

        assertFalse(request.shouldKeepAliveConnection())
    }

    @Test
    fun http10RequiresExplicitKeepAlive() {
        val defaultRequest = RawHttpRequest(
            method = "POST",
            path = "/api/files/read-bytes",
            protocolVersion = "HTTP/1.0",
        )
        val keepAliveRequest = defaultRequest.copy(
            headers = mapOf("connection" to "Keep-Alive"),
        )

        assertFalse(defaultRequest.shouldKeepAliveConnection())
        assertTrue(keepAliveRequest.shouldKeepAliveConnection())
    }
}
