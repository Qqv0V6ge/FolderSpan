package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PluginVideoPreviewFormat
import com.folderspan.service.mcp.file.FileRangeResult
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginVideoPreviewLoopbackTest {
    @Test
    fun windowsAndMacUseOnlyKnownNativeMediaHints() {
        for (format in PluginVideoPreviewFormat.entries) {
            assertEquals(format, jvmPreviewFormatHint(format, "Windows 11"))
            assertEquals(format, jvmPreviewFormatHint(format, "Mac OS X"))
            assertNull(jvmPreviewFormatHint(format, "Linux"))
        }
        assertNull(jvmPreviewFormatHint(null, "Windows 10"))
    }

    @Test
    fun nativeMediaHintIsFixedAndAdvertisedForHeadAndRanges(): Unit = runBlocking {
        for (format in PluginVideoPreviewFormat.entries) {
            val bytes = byteArrayOf(10, 20, 30)
            val source = assertNotNull(openJvmPreviewLoopback(3, { offset, length ->
                FileRangeResult(bytes.copyOfRange(offset.toInt(), offset.toInt() + length), 3, offset)
            }, { awaitCancellation() }, format))
            source.use {
                val uri = URI(source.address)
                assertTrue(Regex("/[a-f0-9-]{36}/video\\.${format.suffix}").matches(uri.path))
                assertEquals(format.mimeType, exchange(uri, "HEAD").headers["content-type"])
                val response = exchange(uri, "GET", "Range: bytes=1-1", "getcontentFeatures.dlna.org: 1")
                assertEquals(206, response.status)
                assertEquals(format.mimeType, response.headers["content-type"])
                assertEquals("bytes 1-1/3", response.headers["content-range"])
                assertContentEquals(byteArrayOf(20), response.body)
            }
        }
    }

    @Test
    fun headAndGetUseOnlyTheBoundSource(): Unit = runBlocking {
        val bytes = "video bytes".encodeToByteArray()
        val reads = ConcurrentLinkedQueue<Pair<Long, Int>>()
        val source = assertNotNull(openJvmPreviewLoopback(bytes.size.toLong(), { offset, length ->
            reads += offset to length
            FileRangeResult(bytes.copyOfRange(offset.toInt(), offset.toInt() + length), bytes.size.toLong(), offset)
        }, { awaitCancellation() }))
        source.use {
            val uri = URI(source.address)
            assertEquals("127.0.0.1", uri.host)
            assertTrue(uri.port > 0)
            val head = exchange(uri, "HEAD")
            assertEquals(200, head.status)
            assertEquals(bytes.size.toString(), head.headers["content-length"])
            assertEquals("bytes", head.headers["accept-ranges"])
            assertEquals("application/octet-stream", head.headers["content-type"])
            assertEquals("no-store", head.headers["cache-control"])
            assertTrue(head.body.isEmpty())
            assertTrue(reads.isEmpty())
            val headRange = exchange(uri, "HEAD", "Range: bytes=1-3")
            assertEquals(206, headRange.status)
            assertEquals("bytes 1-3/${bytes.size}", headRange.headers["content-range"])
            assertTrue(headRange.body.isEmpty())
            assertTrue(reads.isEmpty())
            val full = exchange(uri)
            assertEquals(200, full.status)
            assertContentEquals(bytes, full.body)
            assertEquals(listOf(0L to bytes.size), reads.toList())
        }
    }

    @Test
    fun readsAnUncachedLargeOffsetInBoundedChunks(): Unit = runBlocking {
        val size = 8L * 1024 * 1024 * 1024
        val chunk = 1024 * 1024
        val bytesRequested = chunk + 11
        val start = size - bytesRequested
        val reads = ConcurrentLinkedQueue<Pair<Long, Int>>()
        val source = assertNotNull(openJvmPreviewLoopback(size, { offset, length ->
            reads += offset to length
            val value = if (offset == start) 17 else 42
            FileRangeResult(ByteArray(length) { value.toByte() }, size, offset)
        }, { awaitCancellation() }))
        source.use {
            val uri = URI(source.address)
            val invalid = exchange(uri, "GET", "Range: bytes=$size-")
            assertEquals(416, invalid.status)
            assertEquals("bytes */$size", invalid.headers["content-range"])
            assertTrue(invalid.body.isEmpty())
            assertTrue(reads.isEmpty())
            val range = exchange(uri, "GET", "Range: bytes=$start-")
            assertEquals(206, range.status)
            assertEquals("bytes $start-${size - 1}/$size", range.headers["content-range"])
            assertEquals(bytesRequested.toString(), range.headers["content-length"])
            assertEquals(bytesRequested, range.body.size)
            assertEquals(17.toByte(), range.body[chunk - 1])
            assertEquals(42.toByte(), range.body[chunk])
            assertEquals(listOf(start to chunk, start + chunk to 11), reads.toList())
        }
    }

    @Test
    fun exactOriginAndReferenceAreRequiredAndPortIsNotOpenOnLan(): Unit = runBlocking {
        val reads = AtomicInteger()
        val read: suspend (Long, Int) -> FileRangeResult = { offset, _ ->
            reads.incrementAndGet()
            FileRangeResult(byteArrayOf(17), 1L, offset)
        }
        val first = assertNotNull(openJvmPreviewLoopback(1L, read, { awaitCancellation() }))
        first.use {
            val second = assertNotNull(openJvmPreviewLoopback(1L, read, { awaitCancellation() }))
            second.use {
                val one = URI(first.address)
                val two = URI(second.address)
                assertFalse(one.path == two.path)
                assertEquals(404, exchange(two, path = one.path).status)
                assertEquals(404, exchange(one, path = one.path + "?file=movie.mp4").status)
                assertEquals(404, exchange(one, path = first.address).status)
                assertEquals(403, exchange(one, host = "not-loopback.invalid:${one.port}").status)
                assertEquals(403, exchange(one, "GET", "Origin: https://external.invalid").status)
                assertEquals(403, exchange(one, "GET", "Sec-Fetch-Site: cross-site").status)
                assertEquals(403, exchange(one, "GET", "Referer: https://external.invalid/").status)
                val method = exchange(one, "POST")
                assertEquals(405, method.status)
                assertEquals("GET, HEAD", method.headers["allow"])
                assertEquals(400, exchange(one, "GET", "Transfer-Encoding: chunked").status)
                for (header in listOf("Bad/name: 1", "Host: ${one.authority}")) {
                    assertTrue(exchangeBytes(one, "GET", arrayOf(header)).isEmpty())
                }
                val lan = NetworkInterface.getNetworkInterfaces().toList().asSequence()
                    .flatMap { it.inetAddresses.toList() }
                    .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                if (lan != null) assertFailsWith<IOException> {
                    Socket().use { it.connect(InetSocketAddress(lan, one.port), 1_000) }
                }
                assertEquals(0, reads.get())
            }
        }
    }

    @Test
    fun lateGatewayBytesCannotReachAClosedSource(): Unit = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        val source = assertNotNull(openJvmPreviewLoopback(1L, { offset, _ ->
            entered.complete(Unit)
            try {
                awaitCancellation()
            } catch (_: CancellationException) {
                cancelled.complete(Unit)
                withContext(NonCancellable) { release.await() }
                returned.complete(Unit)
                FileRangeResult(byteArrayOf(17), 1L, offset)
            }
        }, { awaitCancellation() }))
        source.use {
            val current = async { exchange(URI(source.address)) }
            try {
                withTimeout(5_000) { entered.await() }
                source.close()
                withTimeout(5_000) { cancelled.await() }
                assertTrue(withTimeout(5_000) { current.await() }.body.isEmpty())
            } finally {
                release.complete(Unit)
            }
            withTimeout(5_000) { returned.await() }
        }
    }

    @Test
    fun revocationInterruptsPendingReadsAndClosesTheListener(): Unit = runBlocking {
        val closed = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val exited = CompletableDeferred<Unit>()
        val source = assertNotNull(openJvmPreviewLoopback(16L, { offset, length ->
            entered.complete(Unit)
            try {
                release.await()
                FileRangeResult(ByteArray(length), 16L, offset)
            } finally {
                exited.complete(Unit)
            }
        }, closed::await))
        source.use {
            val uri = URI(source.address)
            val current = async { exchange(uri) }
            withTimeout(5_000) { entered.await() }
            closed.complete(Unit)
            withTimeout(5_000) { exited.await() }
            release.complete(Unit)
            assertTrue(withTimeout(5_000) { current.await() }.body.isEmpty())
            assertFailsWith<IOException> { exchange(uri) }
            assertNull(openJvmPreviewLoopback(1L, { _, _ -> error("closed") }, closed::await))
        }
    }

    @Test
    fun idleHeaderDoesNotBlockMediaAndCloseWakesItsSocket(): Unit = runBlocking {
        val source = assertNotNull(openJvmPreviewLoopback(1L, { offset, _ ->
            FileRangeResult(byteArrayOf(17), 1L, offset)
        }, { awaitCancellation() }))
        source.use {
            val uri = URI(source.address)
            Socket(uri.host, uri.port).use { idle ->
                idle.soTimeout = 5_000
                idle.getOutputStream().write("GET ".encodeToByteArray())
                assertContentEquals(byteArrayOf(17), exchange(uri).body)
                withContext(Dispatchers.IO) { assertEquals(-1, idle.getInputStream().read()) }
            }
            Socket(uri.host, uri.port).use { idle ->
                idle.soTimeout = 2_000
                idle.getOutputStream().write("GET ".encodeToByteArray())
                source.close()
                withContext(Dispatchers.IO) {
                    val value = try { idle.getInputStream().read() } catch (_: java.net.SocketException) { -1 }
                    assertEquals(-1, value)
                }
            }
            assertFailsWith<IOException> { exchange(uri) }
        }
    }

    @Test
    fun gatewayFailureSendsNoBytesOrSensitiveDiagnostics(): Unit = runBlocking {
        val privatePath = "/private/preview-test-file.mp4"
        val captured = ByteArrayOutputStream()
        val originalOut = System.out
        val originalErr = System.err
        PrintStream(captured).use { output ->
            System.setOut(output)
            System.setErr(output)
            try {
                val source = assertNotNull(openJvmPreviewLoopback(1L, { _, _ -> error(privatePath) }, { awaitCancellation() }))
                source.use {
                    val response = exchange(URI(source.address))
                    assertTrue(response.body.isEmpty())
                    assertFalse(response.headers.values.any { privatePath in it || source.address in it })
                    val logs = captured.toString()
                    assertFalse(privatePath in logs || source.address in logs || URI(source.address).path in logs)
                }
            } finally {
                System.setOut(originalOut)
                System.setErr(originalErr)
            }
        }
    }

    private data class Response(val status: Int, val headers: Map<String, String>, val body: ByteArray)

    private suspend fun exchange(
        uri: URI,
        method: String = "GET",
        vararg extra: String,
        path: String = uri.rawPath,
        host: String = uri.authority,
    ): Response {
        val response = exchangeBytes(uri, method, extra, path, host)
        val raw = response.toString(Charsets.ISO_8859_1)
        val end = raw.indexOf("\r\n\r\n")
        assertTrue(end > 0, "received no complete HTTP response head")
        val lines = raw.substring(0, end).split("\r\n")
        val headers = lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        return Response(lines.first().split(' ')[1].toInt(), headers, response.copyOfRange(end + 4, response.size))
    }

    private suspend fun exchangeBytes(
        uri: URI,
        method: String,
        extra: Array<out String>,
        path: String = uri.rawPath,
        host: String = uri.authority,
    ): ByteArray = withContext(Dispatchers.IO) {
        Socket(uri.host, uri.port).use { socket ->
            socket.soTimeout = 5_000
            val header = (listOf("$method $path HTTP/1.1", "Host: $host") + extra)
                .joinToString("\r\n", postfix = "\r\n\r\n")
            socket.getOutputStream().write(header.encodeToByteArray())
            socket.getInputStream().readBytes()
        }
    }
}
