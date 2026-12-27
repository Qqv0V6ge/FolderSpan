package com.folderspan.service.http.server

import strings.AppStrings

import com.folderspan.service.http.server.linkshare.LinkShareFileDelivery
import com.folderspan.service.http.server.linkshare.LinkShareHttpHeader
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpRequestBody
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBody
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBodyWriter
import com.folderspan.service.http.server.linkshare.resolveFileDelivery
import com.folderspan.service.http.server.mp4.sampleMp4
import com.folderspan.ui.state.file.FileShareState
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.BindException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.X509TrustManager
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class HttpShareFileServerEngineJvmTest {
    @Test
    fun mp4PreviewAndAttachmentServeDifferentRangesWithoutChangingSource() = runBlocking {
        val target = Files.createTempFile("link-share-preview", ".mp4")
        val original = sampleMp4()
        val port = allocateLocalPort()
        lateinit var server: HttpShareFileServer
        server = HttpShareFileServer(PlatformHttpCallbacks(handle = { request ->
            server.downloadLocalFile(target.toString(), null, request, request.resolveFileDelivery())
        }))
        try {
            Files.write(target, original)
            server.start(port)
            fun get(query: String, start: Int): FileResponse = Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5_000
                val request = "GET /video.mp4$query HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
                    "Range: bytes=$start-${start + 3}\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().write(request.encodeToByteArray())
                socket.getInputStream().buffered().readFileResponse()
            }
            val download = get("", 28)
            val preview = get("?preview=1", 28)
            assertEquals(206, preview.code)
            assertEquals("mdat", download.bytes.decodeToString())
            assertEquals("moov", preview.bytes.decodeToString())
            download.headers["etag"]?.let { assertTrue(it != preview.headers["etag"]) }
            val boundary = original.size - 524288 - 32
            assertContentEquals(byteArrayOf(1, 1, 3, 3), get("?preview=1", boundary - 2).bytes)
            assertContentEquals(original, Files.readAllBytes(target))
        } finally {
            server.stop()
            Files.deleteIfExists(target)
        }
    }

    @Test
    fun nonVideoFilesKeepRangeResponsesFramedOnOneConnection() = runBlocking {
        val directory = Files.createTempDirectory("link-share-test")
        val fixtures = listOf("guide.pdf", "archive.zip", "payload")
            .mapIndexed { i, name -> name to ByteArray(8_199) { byte -> (byte * 31 + i).toByte() } }
        val port = allocateLocalPort()
        lateinit var server: HttpShareFileServer
        server = HttpShareFileServer(
            PlatformHttpCallbacks(handle = { request ->
                server.downloadLocalFile(
                    filePath = directory.resolve(request.path.removePrefix("/")).toString(),
                    file = null,
                    request = request,
                    delivery = LinkShareFileDelivery.Attachment,
                )
            }),
        )

        try {
            fixtures.forEach { (name, bytes) -> Files.write(directory.resolve(name), bytes) }
            server.start(port)
            assertTrue(server.isRunning())
            Socket().use { client ->
                client.soTimeout = 5_000
                client.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                val input = client.getInputStream().buffered()
                val output = client.getOutputStream()

                fun get(name: String, range: String? = null, ifRange: String? = null): FileResponse {
                    val request = buildString {
                        append("GET /$name HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n")
                        range?.let { append("Range: $it\r\n") }
                        ifRange?.let { append("If-Range: $it\r\n") }
                        append("\r\n")
                    }
                    output.write(request.encodeToByteArray())
                    output.flush()
                    return input.readFileResponse()
                }

                fixtures.forEach { (name, bytes) ->
                    val first = get(name, "bytes=0-15")
                    assertEquals(206, first.code, name)
                    assertEquals("bytes 0-15/${bytes.size}", first.headers["content-range"])
                    assertContentEquals(bytes.copyOfRange(0, 16), first.bytes)

                    val tag = first.headers["etag"]
                    val tail = get(name, "bytes=8190-", ifRange = tag)
                    assertEquals(206, tail.code, name)
                    assertEquals(tag, tail.headers["etag"], name)
                    assertEquals("bytes 8190-8198/${bytes.size}", tail.headers["content-range"])
                    assertContentEquals(bytes.copyOfRange(8190, bytes.size), tail.bytes)

                    val rejected = get(name, "bytes=${bytes.size}-")
                    assertEquals(416, rejected.code, name)
                    assertEquals("bytes */${bytes.size}", rejected.headers["content-range"])
                    assertEquals("0", rejected.headers["content-length"])
                    assertContentEquals(byteArrayOf(), rejected.bytes)

                    val complete = get(name)
                    assertEquals(200, complete.code, name)
                    assertContentEquals(bytes, complete.bytes)
                }
            }
        } finally {
            server.stop()
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun streamingFailureClosesResponseWithoutAppendingAnError() = runBlocking {
        val port = allocateLocalPort()
        val server = LinkShareRawHttpServer("http") { request ->
            when (request.path) {
                "/health" -> LinkShareHttpResponse.text(text = "ok")
                "/partial" -> LinkShareHttpResponse.stream(
                    statusCode = 206,
                    contentLength = 10L,
                    headers = listOf(LinkShareHttpHeader("Content-Range", "bytes 0-9/10")),
                ) {
                    write("part".encodeToByteArray())
                    flush()
                    error("Test stream failed after writing a prefix")
                }
                else -> error("Test handler failed before writing headers")
            }
        }

        try {
            server.start(port, host = "127.0.0.1")
            Socket("127.0.0.1", port).use { client ->
                client.soTimeout = 5_000
                val request = "GET /partial HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nRange: bytes=0-9\r\n\r\n"
                client.getOutputStream().apply {
                    write(request.encodeToByteArray())
                    flush()
                }

                val (head, body) = client.getInputStream().readBytes().decodeToString().split("\r\n\r\n", limit = 2)
                assertTrue(head.startsWith("HTTP/1.1 206 "))
                assertTrue(head.lineSequence().any { it.equals("Content-Length: 10", ignoreCase = true) })
                assertEquals("part", body)
            }

            Socket("127.0.0.1", port).use { client ->
                client.soTimeout = 5_000
                val requests = "GET /health HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n" +
                    "GET /fail HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n"
                client.getOutputStream().apply {
                    write(requests.encodeToByteArray())
                    flush()
                }

                val input = client.getInputStream().buffered()
                assertEquals(200, input.readFileResponse().code)
                assertEquals(500, input.readFileResponse().code)
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun proxyPreservesFragmentedPrefixAndPipelinedRangeRequest() = runBlocking {
        val port = allocateLocalPort()
        val upstreamPort = allocateLocalPort(port)
        val payload = byteArrayOf(12, -89, 0, 23, 100)
        val postBody = byteArrayOf(0, -1, 13, 10, 13, 10, 0)
        val target = Files.createTempFile("link-share-pipelined", ".zip")
        val fileServer = HttpShareFileServer(PlatformHttpCallbacks(handle = { LinkShareHttpResponse.bytes(404) }))
        val server = LinkShareRawHttpServer("http") { request ->
            when (request.path) {
                "/body" -> LinkShareHttpResponse.bytes(bytes = (request.body as LinkShareHttpRequestBody.Bytes).copyBytes())
                else -> fileServer.downloadLocalFile(target.toString(), null, request, LinkShareFileDelivery.Attachment)
            }
        }
        val proxy = HttpPortSchemeSwitchingProxy()
        try {
            Files.write(target, payload)
            server.start(upstreamPort, host = "127.0.0.1")
            proxy.start(port, upstreamPort, upstreamPort)
            Socket("127.0.0.1", port).use { client ->
                client.soTimeout = 5_000
                client.tcpNoDelay = true
                val input = client.getInputStream().buffered()
                val postHead = "POST /body HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
                    "Content-Type: application/octet-stream\r\nContent-Length: ${postBody.size}\r\n\r\n"
                val get = "GET /payload.zip HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
                    "Range: bytes=1-3\r\nConnection: close\r\n\r\n"
                val requests = postHead.encodeToByteArray() + postBody + get.encodeToByteArray()
                val output = client.getOutputStream()
                output.write(requests, 0, 3)
                delay(20.milliseconds)
                output.write(requests, 3, requests.size - 3)

                val echoed = input.readFileResponse()
                assertEquals(200, echoed.code)
                assertContentEquals(postBody, echoed.bytes)

                val partial = input.readFileResponse()
                assertEquals(206, partial.code)
                assertEquals("bytes 1-3/${payload.size}", partial.headers["content-range"])
                assertContentEquals(payload.copyOfRange(1, 4), partial.bytes)
            }
        } finally {
            proxy.stop()
            server.stop()
            Files.deleteIfExists(target)
        }
    }

    @Test
    fun localFileResumesOnlyTheSameVersion() = runBlocking {
        if ("unix" !in FileSystems.getDefault().supportedFileAttributeViews()) return@runBlocking
        val target = Files.createTempFile("link-share-resume", ".bin")
        val server = HttpShareFileServer(PlatformHttpCallbacks(handle = { LinkShareHttpResponse.text(text = "ok") }))

        suspend fun download(vararg headers: Pair<String, List<String>>): LinkShareHttpResponse =
            server.downloadLocalFile(
                filePath = target.toString(),
                file = null,
                request = LinkShareHttpRequest.from("GET", "/download", headers.toMap()),
                delivery = LinkShareFileDelivery.Attachment,
            )

        suspend fun LinkShareHttpResponse.readBody(): String {
            val stream = body as LinkShareHttpResponseBody.Stream
            val output = ByteArrayOutputStream()
            stream.writer(object : LinkShareHttpResponseBodyWriter {
                override suspend fun write(bytes: ByteArray, offset: Int, length: Int) =
                    output.write(bytes, offset, length)

                override suspend fun flush() = Unit
            })
            return output.toByteArray().decodeToString()
        }

        try {
            Files.writeString(target, "01234567")
            val originalTime = Files.getLastModifiedTime(target)
            val original = download()
            assertEquals(200, original.statusCode)
            assertEquals("01234567", original.readBody())
            val etag = assertNotNull(original.header("ETag"))
            val range = "Range" to listOf("bytes=4-")
            val condition = "If-Range" to listOf(etag)

            val resumed = download(range, condition)
            assertEquals(206, resumed.statusCode)
            assertEquals(etag, resumed.header("ETag"))
            assertEquals("bytes 4-7/8", resumed.header("Content-Range"))
            assertEquals("4567", resumed.readBody())

            delay(25.milliseconds)
            Files.writeString(target, "abcdefgh")
            Files.setLastModifiedTime(target, originalTime)
            val replaced = download(range, condition)
            assertEquals(200, replaced.statusCode)
            assertNotEquals(etag, replaced.header("ETag"))
            assertEquals("abcdefgh", replaced.readBody())
        } finally {
            Files.deleteIfExists(target)
        }
    }

    @Test
    fun linkShareServerAcceptsLanTcpNotOnlyLoopback() = runBlocking {
        val lanHost = getAllIPAddresses(SocketClientIPEnum.ALL)
            .firstOrNull { address ->
                ':' !in address && address != "0.0.0.0" && !address.startsWith("127.")
            }
            ?: return@runBlocking
        val port = allocateLocalPort()
        val server = HttpShareFileServer(PlatformHttpCallbacks(handle = { LinkShareHttpResponse.text(text = "ok") }))

        try {
            server.start(port)
            assertTrue(server.isRunning())
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                assertTrue(socket.isConnected)
            }
            Socket().use { socket ->
                socket.connect(InetSocketAddress(lanHost, port), 2_000)
                assertTrue(socket.isConnected, "link share must listen on LAN, host=$lanHost port=$port")
            }
        } catch (error: ConnectException) {
            throw AssertionError("link share LAN bind failed: $lanHost:$port", error)
        } finally {
            server.stop()
        }
    }

    @Test
    fun rawServerStartsWithHttpAndHttpsListeners() {
        val httpPort = allocateLocalPort()
        val httpsPort = allocateLocalPort(httpPort)
        val http = healthServer("http")
        val https = healthServer("https")

        try {
            http.start(httpPort)
            https.start(httpsPort, tls = true)

            assertEquals("ok:http", URI("http://127.0.0.1:$httpPort/health").toURL().readText())
            val connection = URI("https://127.0.0.1:$httpsPort/health")
                .toURL()
                .openConnection() as HttpsURLConnection
            connection.sslSocketFactory = trustAllSslContext.socketFactory
            connection.hostnameVerifier = { _, _ -> true }

            assertEquals("ok:https", connection.inputStream.bufferedReader().use { reader -> reader.readText() })
        } finally {
            runBlocking {
                http.stop()
                https.stop()
            }
        }
    }

    @Test
    fun rawServerStopClosesIdleClientWithoutWaitingForSocketTimeout() = runBlocking {
        val server = healthServer("http")
        val client = Socket()

        try {
            val port = allocateLocalPort()
            server.start(port)
            client.connect(java.net.InetSocketAddress("127.0.0.1", port))
            delay(100.milliseconds)

            withTimeout(1_000.milliseconds) {
                server.stop()
            }
        } finally {
            runCatching { client.close() }
            server.stop()
        }
    }

    @Test
    fun rawServerTreatsSocketReadTimeoutAsExpectedIdleDisconnect() {
        assertTrue(SocketTimeoutException("Read timed out").isExpectedLinkShareClientDisconnect())
    }

    @Test
    fun rawServerTreatsCertificateUnknownAsExpectedIdleDisconnect() {
        assertTrue(
            SSLHandshakeException("(certificate_unknown) Received fatal alert: certificate_unknown")
                .isExpectedLinkShareClientDisconnect()
        )
    }

    @Test
    fun httpPortSchemeSwitchingProxyStopClosesIdleClient() = runBlocking {
        val publicHttpPort = allocateLocalPort()
        val internalHttpPort = allocateLocalPort(publicHttpPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val client = Socket()

        try {
            proxy.start(
                publicHttpPort = publicHttpPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalHttpsPort
            )
            client.connect(java.net.InetSocketAddress("127.0.0.1", publicHttpPort))
            delay(100.milliseconds)

            withTimeout(1_000.milliseconds) {
                proxy.stop()
            }
        } finally {
            runCatching { client.close() }
            proxy.stop()
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyForwardsPlainHttpToInternalHttpPort() {
        val publicHttpPort = allocateLocalPort()
        val internalHttpPort = allocateLocalPort(publicHttpPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val internal = healthServer("http")

        try {
            internal.start(internalHttpPort, host = "127.0.0.1")
            proxy.start(
                publicHttpPort = publicHttpPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalHttpsPort
            )

            assertEquals("ok:http", URI("http://127.0.0.1:$publicHttpPort/health").toURL().readText())
        } finally {
            runBlocking {
                proxy.stop()
                internal.stop()
            }
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyKeepsRunningWhenInternalHttpPortIsUnavailable() = runBlocking {
        val publicHttpPort = allocateLocalPort()
        val internalHttpPort = allocateLocalPort(publicHttpPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val internal = healthServer("http")

        try {
            proxy.start(
                publicHttpPort = publicHttpPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalHttpsPort
            )

            Socket("127.0.0.1", publicHttpPort).use { client ->
                client.soTimeout = 1_000
                client.getOutputStream().write(
                    "GET /health HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n".toByteArray()
                )
                client.getOutputStream().flush()
                runCatching { client.getInputStream().read() }
            }
            delay(100.milliseconds)

            internal.start(internalHttpPort, host = "127.0.0.1")

            val connection = URI("http://127.0.0.1:$publicHttpPort/health").toURL().openConnection()
            connection.connectTimeout = 1_000
            connection.readTimeout = 1_000

            assertEquals("ok:http", connection.getInputStream().bufferedReader().use { reader -> reader.readText() })
        } finally {
            proxy.stop()
            internal.stop()
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyForwardsTlsToInternalHttpsPortOnSamePublicPort() {
        val publicHttpPort = allocateLocalPort()
        val internalHttpPort = allocateLocalPort(publicHttpPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val internal = LinkShareRawHttpServer("https") { request ->
            if (request.path == "/health") {
                LinkShareHttpResponse.text(text = "ok:${request.scheme}:${request.port}")
            } else {
                LinkShareHttpResponse.bytes(statusCode = 404)
            }
        }

        try {
            internal.start(internalHttpsPort, host = "127.0.0.1", tls = true)
            proxy.start(
                publicHttpPort = publicHttpPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalHttpsPort
            )
            val connection = URI("https://127.0.0.1:$publicHttpPort/health")
                .toURL()
                .openConnection() as HttpsURLConnection
            connection.sslSocketFactory = trustAllSslContext.socketFactory
            connection.hostnameVerifier = { _, _ -> true }
            connection.setRequestProperty("Connection", "close")

            assertEquals(
                "ok:https:$publicHttpPort",
                connection.inputStream.bufferedReader().use { reader -> reader.readText() }
            )
        } finally {
            runBlocking {
                proxy.stop()
                internal.stop()
            }
        }
    }

    @Test
    fun parseRequestRejectsContentLengthAboveBufferedLimitOnNonUploadPath() {
        val port = allocateLocalPort()
        val server = healthServer("http")
        try {
            server.start(port, host = "127.0.0.1")
            val overLimit = (8L * 1024L * 1024L) + 1L
            val status = sendRawHttp(
                port,
                "POST / HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: $overLimit\r\nConnection: close\r\n\r\n",
            )
            assertEquals(413, status)
        } finally {
            runBlocking { server.stop() }
        }
    }

    @Test
    fun getWithContentLengthIsRejectedWithoutBuffering() {
        val port = allocateLocalPort()
        val server = healthServer("http")
        try {
            server.start(port, host = "127.0.0.1")
            val status = sendRawHttp(
                port,
                "GET /health HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 1048576\r\nConnection: close\r\n\r\n",
            )
            assertEquals(413, status)
        } finally {
            runBlocking { server.stop() }
        }
    }

    private data class FileResponse(val code: Int, val headers: Map<String, String>, val bytes: ByteArray)

    private fun InputStream.readFileResponse(): FileResponse {
        fun readLine(): String {
            val line = ByteArrayOutputStream()
            while (true) {
                val next = read()
                check(next >= 0) { "Connection closed before the response head was complete" }
                if (next == '\n'.code) return line.toString(Charsets.UTF_8).removeSuffix("\r")
                line.write(next)
            }
        }

        val code = readLine().split(' ', limit = 3)[1].toInt()
        val headers = buildMap {
            while (true) {
                val line = readLine()
                if (line.isEmpty()) break
                put(line.substringBefore(':').lowercase(), line.substringAfter(':').trim())
            }
        }
        val length = headers.getValue("content-length").toInt()
        val bytes = readNBytes(length)
        assertEquals(length, bytes.size)
        return FileResponse(code, headers, bytes)
    }

    private fun sendRawHttp(port: Int, request: String): Int {
        Socket("127.0.0.1", port).use { client ->
            client.soTimeout = 2_000
            client.getOutputStream().write(request.encodeToByteArray())
            client.getOutputStream().flush()
            val statusLine = client.getInputStream().bufferedReader().readLine().orEmpty()
            val code = statusLine.split(" ").getOrNull(1)?.toIntOrNull()
            checkNotNull(code) {
                AppStrings.ui_test_http_share_file_server_engine_jvm_invalid_http_status_line_arg0.format(arg0 = statusLine)
            }
            return code
        }
    }

    private fun healthServer(scheme: String): LinkShareRawHttpServer {
        return LinkShareRawHttpServer(scheme) { request ->
            if (request.path == "/health") {
                LinkShareHttpResponse.text(text = "ok:$scheme")
            } else {
                LinkShareHttpResponse.bytes(statusCode = 404)
            }
        }
    }

    private fun allocateLocalPort(vararg except: Int): Int {
        // 避开临时出站端口，防止并行网络请求在探测后、监听前占用测试端口。
        for (port in 18_240..18_367) {
            if (port in except) continue
            try {
                ServerSocket(port).use { return port }
            } catch (_: BindException) {
                // 已占用的候选不用于本次测试；实际 server.start 不重试。
            }
        }
        error("Unable to allocate HTTP server test port")
    }

    private val trustAllSslContext: SSLContext by lazy {
        val trustManager = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        }
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), SecureRandom())
        }
    }
}
