package com.folderspan.service.http.server

import androidx.test.platform.app.InstrumentationRegistry
import com.folderspan.service.http.server.linkshare.LinkShareFileDelivery
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.ServerSocket
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class HttpShareFileServerRangeAndroidTest {
    @Test
    fun suffixRangeServesOnlyTheEndOfAnAndroidFile() = runBlocking(Dispatchers.IO) {
        withSharedFile(".mp4") { uri, content ->
            withRange(uri, "bytes=-4096") { connection ->
                assertEquals(206, connection.responseCode)
                assertEquals("bytes 1904-5999/6000", connection.getHeaderField("Content-Range"))
                assertEquals("4096", connection.getHeaderField("Content-Length"))
                assertContentEquals(content.copyOfRange(1_904, 6_000), connection.inputStream.use { it.readBytes() })
            }
        }
    }

    @Test
    fun rangeBeyondTheEndIsClippedOrRejectedForNonVideoFiles() = runBlocking(Dispatchers.IO) {
        withSharedFile(".txt") { uri, content ->
            withRange(uri, "bytes=5996-6200") { connection ->
                assertEquals(206, connection.responseCode)
                assertEquals("bytes 5996-5999/6000", connection.getHeaderField("Content-Range"))
                assertEquals("4", connection.getHeaderField("Content-Length"))
                assertContentEquals(content.copyOfRange(5_996, 6_000), connection.inputStream.use { it.readBytes() })
            }
            for (range in listOf("bytes=6000-", "bytes=6001-6200")) {
                withRange(uri, range) { connection ->
                    assertEquals(416, connection.responseCode)
                    assertEquals("bytes */6000", connection.getHeaderField("Content-Range"))
                    assertEquals("0", connection.getHeaderField("Content-Length"))
                    assertContentEquals(byteArrayOf(), connection.errorStream?.use { it.readBytes() } ?: byteArrayOf())
                }
            }
        }
    }

    private suspend fun withSharedFile(suffix: String, block: (URI, ByteArray) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("link-share-range-", suffix, context.cacheDir)
        val content = ByteArray(6_000) { (it % 251).toByte() }
        val responder = HttpShareFileServer(PlatformHttpCallbacks(handle = { LinkShareHttpResponse.bytes(404) }))
        val server = LinkShareRawHttpServer("http") { request ->
            responder.downloadLocalFile(file.path, null, request, LinkShareFileDelivery.Preview)
        }

        try {
            file.writeBytes(content)
            val port = ServerSocket(0).use { it.localPort }
            server.start(port, host = "127.0.0.1")
            block(URI("http://127.0.0.1:$port/${file.name}?preview=1"), content)
        } finally {
            server.stop()
            file.delete()
        }
    }

    private fun withRange(uri: URI, range: String, block: (HttpURLConnection) -> Unit) {
        val connection = uri.toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.setRequestProperty("Range", range)
            block(connection)
        } finally {
            connection.disconnect()
        }
    }
}
