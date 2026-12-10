package com.folderspan.service.http.server

import androidx.test.platform.app.InstrumentationRegistry
import com.folderspan.AndroidContextHolder
import com.folderspan.service.http.server.linkshare.LinkShareFileDelivery
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.tls.DeviceTlsIdentity
import java.io.DataInputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LinkShareDirectHttpAndroidTest {
    @Test
    fun shareServiceStillServesPinnedHttpsOnThePublicPort() = runBlocking(Dispatchers.IO) {
        AndroidContextHolder.initialize(InstrumentationRegistry.getInstrumentation().targetContext)
        val port = ServerSocket(0).use { it.localPort }
        val server = HttpShareFileServer(PlatformHttpCallbacks(handle = { request ->
            assertEquals("127.0.0.1", request.remoteHost)
            assertEquals(port, request.port)
            LinkShareHttpResponse.text(text = request.scheme)
        }))
        try {
            server.start(port)
            assertTrue(server.isRunning())
            val certificate = CertificateFactory.getInstance("X.509").generateCertificate(
                assertNotNull(DeviceTlsIdentity.certificatePem()).encodeToByteArray().inputStream(),
            )
            val trusted = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("link-share-test", certificate)
            }
            val tls = SSLContext.getInstance("TLS").apply {
                val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                managers.init(trusted)
                init(null, managers.trustManagers, null)
            }
            val request = "GET / HTTP/1.1\r\nHost: localhost:$port\r\nConnection: close\r\n\r\n".encodeToByteArray()
            for (scheme in listOf("http", "https")) {
                val socket = if (scheme == "https") {
                    tls.socketFactory.createSocket("127.0.0.1", port)
                } else {
                    Socket("127.0.0.1", port)
                }
                socket.use { client ->
                    client.soTimeout = 5_000
                    client.getOutputStream().write(request)
                    val input = DataInputStream(client.getInputStream().buffered())
                    assertEquals(scheme, input.readResponse(200, scheme.length).decodeToString())
                }
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun directHttpKeepsFragmentedUploadAndPipelinedRangeOnTheSameSocket() = runBlocking(Dispatchers.IO) {
        val port = ServerSocket(0).use { it.localPort }
        val fallbackPort = generateSequence { ServerSocket(0).use { it.localPort } }.first { it != port }
        val upload = byteArrayOf(0, -1, 13, 10, 13, 10, 0)
        val content = byteArrayOf(12, -89, 0, 23, 100)
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val target = File.createTempFile("direct-http-range-", ".zip", cache)
        val responder = HttpShareFileServer(PlatformHttpCallbacks(handle = { LinkShareHttpResponse.bytes(404) }))
        val raw = LinkShareRawHttpServer("http") { request ->
            assertEquals("127.0.0.1", request.remoteHost)
            assertEquals("localhost", request.host)
            if (request.method == "POST") {
                assertEquals(port, request.port)
                val echoed = ByteArray(upload.size)
                var offset = 0
                while (offset < echoed.size) {
                    val count = request.body.read(echoed, offset, echoed.size - offset)
                    check(count > 0) { "Incomplete upload body" }
                    offset += count
                }
                LinkShareHttpResponse.bytes(bytes = echoed)
            } else {
                assertEquals(fallbackPort, request.port)
                responder.downloadLocalFile(target.path, null, request, LinkShareFileDelivery.Attachment)
            }
        }
        val proxy = HttpPortSchemeSwitchingProxy()
        try {
            target.writeBytes(content)
            proxy.start(
                publicHttpPort = port,
                internalHttpPort = fallbackPort,
                internalTlsPort = fallbackPort,
                directHttpHandler = { socket, input -> raw.handleProxiedPlainClient(socket, input, fallbackPort) },
            )
            Socket("127.0.0.1", port).use { client ->
                client.tcpNoDelay = true
                client.soTimeout = 5_000
                val input = DataInputStream(client.getInputStream().buffered())
                val output = client.getOutputStream()
                output.write("PO".encodeToByteArray())
                delay(20)
                val post = "ST /api/share/upload HTTP/1.1\r\nHost: localhost:$port\r\n" +
                    "Content-Length: ${upload.size}\r\n\r\n"
                val range = "GET /download HTTP/1.1\r\nHost: localhost\r\nRange: bytes=1-3\r\n\r\n"
                output.write(post.encodeToByteArray() + upload + range.encodeToByteArray())

                assertContentEquals(upload, input.readResponse(200, upload.size))
                assertContentEquals(content.copyOfRange(1, 4), input.readResponse(206, 3, "bytes 1-3/5"))

                val stopping = async { withTimeout(5_000) { proxy.stop() } }
                assertEquals(-1, input.read(), "Stopping the listener must close the idle direct HTTP connection")
                stopping.await()
            }
        } finally {
            try {
                proxy.stop()
            } finally {
                raw.stop()
                target.delete()
            }
        }
    }

    private fun DataInputStream.readResponse(status: Int, length: Int, contentRange: String? = null): ByteArray {
        val statusLine = readHeaderLine()
        assertTrue(statusLine.startsWith("HTTP/1.1 $status "), statusLine)
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readHeaderLine()
            if (line.isEmpty()) break
            headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
        }
        assertEquals(length.toString(), headers["content-length"])
        assertEquals(contentRange, headers["content-range"])
        return ByteArray(length).also { readFully(it) }
    }

    private fun DataInputStream.readHeaderLine(): String = buildString {
        while (true) {
            val byte = readUnsignedByte()
            if (byte == '\n'.code) break
            if (byte != '\r'.code) append(byte.toChar())
        }
    }
}
