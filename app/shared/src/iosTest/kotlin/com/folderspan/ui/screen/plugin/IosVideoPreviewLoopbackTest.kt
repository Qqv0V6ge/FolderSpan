package com.folderspan.ui.screen.plugin

import com.folderspan.service.mcp.file.FileRangeResult
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import platform.posix.AF_INET
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_NOSIGPIPE
import platform.posix.SO_RCVTIMEO
import platform.posix.close
import platform.posix.connect
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.timeval
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class IosVideoPreviewLoopbackTest {
    @Test
    fun onlySessionRouteServesHeadAndBoundedRanges() {
        val size = 524_301L
        val reads = MutableStateFlow<List<Pair<Long, Int>>>(emptyList())
        val source = assertNotNull(IosVideoPreviewLoopback.open(size) { offset, length ->
            reads.update { it + (offset to length) }
            FileRangeResult(ByteArray(length) { index -> ('A'.code + (offset + index).rem(26).toInt()).toByte() }, size, offset)
        })
        source.use {
            val endpoint = source.address.removePrefix("http://")
            assertEquals("127.0.0.1", endpoint.substringBefore(':'))
            val route = "/" + endpoint.substringAfter('/')
            assertTrue(Regex("/[a-f0-9]{64}/video\\.mp4").matches(route))
            assertTrue(request(source.address, route = "/other/video.mp4").startsWith("HTTP/1.1 404 "))
            assertTrue(request(source.address, host = "other.invalid").startsWith("HTTP/1.1 404 "))
            assertTrue(request(source.address, method = "OPTIONS").startsWith("HTTP/1.1 405 "))

            val head = request(source.address, method = "HEAD")
            assertTrue(head.startsWith("HTTP/1.1 200 "))
            assertTrue("Content-Length: $size\r\n" in head)
            assertTrue("Accept-Ranges: bytes\r\n" in head)
            assertTrue("Cache-Control: no-store\r\n" in head)
            assertTrue("Cross-Origin-Resource-Policy: same-origin\r\n" in head)
            assertTrue("Access-Control-" !in head)
            assertEquals("", body(head))
            assertTrue(reads.value.isEmpty())

            val seek = request(source.address, header = "Range: bytes=524290-524294\r\n")
            assertTrue(seek.startsWith("HTTP/1.1 206 "))
            assertTrue("Content-Range: bytes 524290-524294/$size\r\n" in seek)
            assertEquals("ABCDE", body(seek))
            assertEquals(listOf(524290L to 5), reads.value)

            val rangedHead = request(source.address, method = "HEAD", header = "Range: bytes=-5\r\n")
            assertTrue(rangedHead.startsWith("HTTP/1.1 206 "))
            assertTrue("Content-Range: bytes 524296-524300/$size\r\n" in rangedHead)
            assertEquals("", body(rangedHead))
            val invalid = request(source.address, header = "Range: bytes=$size-\r\n")
            assertTrue(invalid.startsWith("HTTP/1.1 416 "))
            assertTrue("Content-Range: bytes */$size\r\n" in invalid)
            assertEquals("", body(invalid))
            assertTrue(request(source.address, header = "Range: bytes=0-1\r\nRange: bytes=2-3\r\n")
                .startsWith("HTTP/1.1 416 "))
            assertEquals(listOf(524290L to 5), reads.value)

            val full = request(source.address)
            assertTrue(full.startsWith("HTTP/1.1 200 "))
            assertEquals(size.toInt(), body(full).length)
            val readChunks = reads.value.drop(1)
            assertTrue(readChunks.size > 1)
            assertEquals(size, readChunks.sumOf { it.second.toLong() })
            assertTrue(readChunks.zipWithNext().all { (a, b) -> a.first + a.second == b.first })
        }
        assertEquals("", request(source.address))
    }

    @Test
    fun closeCancelsInFlightRangeAndRejectsReuse() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val source = assertNotNull(IosVideoPreviewLoopback.open(42) { _, _ ->
            started.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        })
        source.use {
            val response = async(Dispatchers.IO) { request(source.address, header = "Range: bytes=0-41\r\n") }
            withTimeout(5_000) {
                started.await()
                source.close()
                stopped.await()
                assertEquals("", body(response.await()))
            }
        }
        assertEquals("", request(source.address))
        val replacement = assertNotNull(IosVideoPreviewLoopback.open(0) { _, _ -> error("empty source") })
        replacement.use {
            val staleRoute = "/" + source.address.substringAfter("http://").substringAfter('/')
            assertTrue(request(replacement.address, route = staleRoute).startsWith("HTTP/1.1 404 "))
        }
    }

    private fun body(response: String) = response.substringAfter("\r\n\r\n", "")

    private fun request(
        address: String,
        method: String = "GET",
        route: String = "/" + address.substringAfter("http://").substringAfter('/'),
        host: String = address.substringAfter("http://").substringBefore('/'),
        header: String = "",
    ): String = memScoped {
        val port = address.substringAfter("http://127.0.0.1:").substringBefore('/').toInt()
        val fd = socket(AF_INET, SOCK_STREAM, 0)
        check(fd >= 0)
        try {
            val endpoint = alloc<sockaddr_in>().apply {
                sin_len = sizeOf<sockaddr_in>().convert()
                sin_family = AF_INET.convert()
                sin_port = (((port and 0xFF) shl 8) or (port shr 8)).toUShort()
                sin_addr.s_addr = 0x0100007Fu
            }
            if (connect(fd, endpoint.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) != 0) return ""
            val enabled = alloc<IntVar>().apply { value = 1 }
            val timeout = alloc<timeval>().apply { tv_sec = 3; tv_usec = 0 }
            check(setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, enabled.ptr, sizeOf<IntVar>().convert()) == 0)
            check(setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, timeout.ptr, sizeOf<timeval>().convert()) == 0)
            val data = "$method $route HTTP/1.1\r\nHost: $host\r\n$header\r\n".encodeToByteArray()
            var offset = 0
            while (offset < data.size) {
                val written = data.usePinned { send(fd, it.addressOf(offset), (data.size - offset).convert(), 0) }.toInt()
                if (written <= 0) return ""
                offset += written
            }
            val bytes = ByteArray(4096)
            buildString {
                while (true) {
                    val count = bytes.usePinned { recv(fd, it.addressOf(0), bytes.size.convert(), 0) }.toInt()
                    if (count <= 0) break
                    append(bytes.decodeToString(endIndex = count))
                }
            }
        } finally {
            close(fd)
        }
    }
}
