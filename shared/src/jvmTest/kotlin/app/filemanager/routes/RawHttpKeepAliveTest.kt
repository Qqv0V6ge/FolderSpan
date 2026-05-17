package app.filemanager.routes

import kotlinx.coroutines.runBlocking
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

    @Test
    fun discardUnreadBodyDelegatesToStreamingReader() = runBlocking {
        val reader = TestBodyReader(contentLength = 16L)
        val request = RawHttpRequest(
            method = "POST",
            path = "/api/files/write-bytes",
            protocolVersion = "HTTP/1.1",
            bodyReader = reader,
        )

        assertTrue(request.discardUnreadBody())
        assertTrue(reader.discarded)
    }

    @Test
    fun discardUnreadBodyReturnsFalseWhenReaderFails() = runBlocking {
        val request = RawHttpRequest(
            method = "POST",
            path = "/api/files/write-bytes",
            protocolVersion = "HTTP/1.1",
            bodyReader = TestBodyReader(contentLength = 16L, failDiscard = true),
        )

        assertFalse(request.discardUnreadBody())
    }

    private class TestBodyReader(
        override val contentLength: Long,
        private val failDiscard: Boolean = false,
    ) : RawHttpRequestBodyReader {
        override var remainingBytes: Long = contentLength
            private set
        var discarded: Boolean = false
            private set

        override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remainingBytes <= 0L) return -1
            val read = minOf(length.toLong(), remainingBytes).toInt()
            remainingBytes -= read.toLong()
            return read
        }

        override suspend fun discard() {
            if (failDiscard) throw IllegalStateException("discard failed")
            remainingBytes = 0L
            discarded = true
        }
    }
}
