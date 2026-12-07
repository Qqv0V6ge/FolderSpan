package com.folderspan.service.http.clipboard

import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBodyWriter
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import com.folderspan.test.runSuspendTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipboardUrlShareInspectorTest {
    @AfterTest
    fun tearDown() {
        ClipboardUrlShareSourceRegistry.releaseAll()
    }

    @Test
    fun inspectionRequestsOnlyAProbeAndBuildsAFileSimpleInfo()= runSuspendTest {
        val ranges = mutableListOf<String?>()
        val inspector = DefaultClipboardUrlShareInspector(
            clientProvider = {
                mockClient { request ->
                    ranges += request.headers[HttpHeaders.Range]
                    respond(
                        content = ByteReadChannel(byteArrayOf(7)),
                        status = HttpStatusCode.PartialContent,
                        headers = headersOf(
                            HttpHeaders.ContentLength to listOf("1"),
                            HttpHeaders.ContentRange to listOf("bytes 0-0/4096"),
                            HttpHeaders.ContentType to listOf("application/pdf"),
                            HttpHeaders.ContentDisposition to listOf("attachment; filename=report.pdf"),
                        ),
                    )
                }
            },
            capabilities = NATIVE,
        )

        val success = assertIs<ClipboardUrlShareInspectionResult.Success>(
            inspector.inspect("https://example.test/report.pdf?token=secret#fragment")
        )

        assertEquals(listOf<String?>("bytes=0-0"), ranges)
        assertEquals("report.pdf", success.file.name)
        assertEquals(4096L, success.file.size)
        assertEquals("application/pdf", success.file.mineType)
        assertFalse(success.file.isDirectory)
        assertFalse(success.file.path.contains("example.test"))
        assertFalse(success.file.path.contains("secret"))
        assertNotNull(ClipboardUrlShareSourceRegistry.find(success.file.path))

        success.release()
        assertNull(ClipboardUrlShareSourceRegistry.find(success.file.path))
    }

    @Test
    fun registeredSourceStreamsOnlyTheRequestedRange()= runSuspendTest {
        val ranges = mutableListOf<String?>()
        val inspector = DefaultClipboardUrlShareInspector(
            clientProvider = {
                mockClient { request ->
                    val range = request.headers[HttpHeaders.Range]
                    ranges += range
                    when (range) {
                        "bytes=0-0" -> respond(
                            content = ByteReadChannel("A".encodeToByteArray()),
                            status = HttpStatusCode.PartialContent,
                            headers = headersOf(
                                HttpHeaders.ContentLength to listOf("1"),
                                HttpHeaders.ContentRange to listOf("bytes 0-0/8"),
                                HttpHeaders.ContentType to listOf("application/octet-stream"),
                                HttpHeaders.ContentDisposition to listOf("attachment; filename=data.bin"),
                            ),
                        )

                        "bytes=2-4" -> respond(
                            content = ByteReadChannel("CDE".encodeToByteArray()),
                            status = HttpStatusCode.PartialContent,
                            headers = headersOf(
                                HttpHeaders.ContentLength to listOf("3"),
                                HttpHeaders.ContentRange to listOf("bytes 2-4/8"),
                                HttpHeaders.ContentType to listOf("application/octet-stream"),
                            ),
                        )

                        else -> error("unexpected range: $range")
                    }
                }
            },
            capabilities = NATIVE,
        )
        val success = assertIs<ClipboardUrlShareInspectionResult.Success>(
            inspector.inspect("https://example.test/data.bin")
        )
        val source = assertNotNull(ClipboardUrlShareSourceRegistry.find(success.file.path))
        val writer = RecordingWriter()

        source.streamRange(startOffset = 2L, endOffsetExclusive = 5L, writer = writer)

        assertEquals(listOf<String?>("bytes=0-0", "bytes=2-4"), ranges)
        assertContentEquals("CDE".encodeToByteArray(), writer.bytes())
        assertTrue(writer.flushed)
    }

    @Test
    fun strongEtagReusesDistantBlocksAndClampsTheTailBlock() = runSuspendTest {
        val origin = RangeOrigin(size = 3 * BLOCK_BYTES + 7)
        val share = origin.inspect()
        val source = assertNotNull(ClipboardUrlShareSourceRegistry.find(share.file.path))
        val requested = listOf(
            31..36,
            (2 * BLOCK_BYTES + 31)..(2 * BLOCK_BYTES + 36),
            43..48,
            (BLOCK_BYTES - 2)..(BLOCK_BYTES + 2),
            (origin.bytes.size - 4)..(origin.bytes.size - 1),
        )

        for (range in requested) {
            val writer = RecordingWriter()
            source.streamRange(range.first.toLong(), range.last + 1L, writer)
            assertContentEquals(origin.bytes.copyOfRange(range.first, range.last + 1), writer.bytes())
            assertTrue(writer.flushed)
        }

        assertEquals(
            listOf(
                "bytes=0-0" to null,
                "bytes=0-${BLOCK_BYTES - 1}" to ETAG,
                "bytes=${2 * BLOCK_BYTES}-${3 * BLOCK_BYTES - 1}" to ETAG,
                "bytes=0-0" to ETAG,
                "bytes=0-0" to ETAG,
                "bytes=$BLOCK_BYTES-${BLOCK_BYTES + 2}" to ETAG,
                "bytes=${3 * BLOCK_BYTES}-${origin.bytes.size - 1}" to ETAG,
            ),
            origin.requests,
        )

        share.release()
        val afterRelease = RecordingWriter()
        assertFails { source.streamRange(31L, 37L, afterRelease) }
        assertContentEquals(byteArrayOf(), afterRelease.bytes())
    }

    @Test
    fun cachedBlockIsNotServedWhenTheUpstreamChangesOrDeniesAccess() = runSuspendTest {
        for (denied in listOf(false, true)) {
            val origin = RangeOrigin(size = BLOCK_BYTES + 9)
            val share = origin.inspect()
            try {
                val source = assertNotNull(ClipboardUrlShareSourceRegistry.find(share.file.path))
                val first = RecordingWriter()
                source.streamRange(11L, 17L, first)
                assertContentEquals(origin.bytes.copyOfRange(11, 17), first.bytes())

                if (denied) {
                    origin.forbidden = true
                } else {
                    origin.etag = "\"other-version\""
                }
                val rejected = RecordingWriter()
                assertFails { source.streamRange(13L, 17L, rejected) }
                assertEquals("bytes=0-0" to ETAG, origin.requests.last())
                assertContentEquals(byteArrayOf(), rejected.bytes())
                assertFalse(rejected.flushed)
            } finally {
                share.release()
            }
        }
    }

    @Test
    fun weakEtagDoesNotFetchOrReuseAlignedBlocks() = runSuspendTest {
        val origin = RangeOrigin(size = BLOCK_BYTES + 9, etag = "W/$ETAG")
        val share = origin.inspect()
        val source = assertNotNull(ClipboardUrlShareSourceRegistry.find(share.file.path))

        repeat(2) {
            val writer = RecordingWriter()
            source.streamRange(31L, 37L, writer)
            assertContentEquals(origin.bytes.copyOfRange(31, 37), writer.bytes())
        }

        assertEquals(
            listOf<Pair<String, String?>>("bytes=0-0" to null, "bytes=31-36" to null, "bytes=31-36" to null),
            origin.requests,
        )
    }

    @Test
    fun interruptedConsumerDoesNotEvictValidBlock() = runSuspendTest {
        val origin = RangeOrigin(size = BLOCK_BYTES + 9)
        val share = origin.inspect()
        val source = assertNotNull(ClipboardUrlShareSourceRegistry.find(share.file.path))
        val interrupted = object : LinkShareHttpResponseBodyWriter {
            override suspend fun write(bytes: ByteArray, offset: Int, length: Int) = error("consumer closed")
            override suspend fun flush() = Unit
        }

        assertFails { source.streamRange(31L, 37L, interrupted) }
        val writer = RecordingWriter()
        source.streamRange(45L, 51L, writer)

        assertContentEquals(origin.bytes.copyOfRange(45, 51), writer.bytes())
        assertEquals("bytes=0-0" to ETAG, origin.requests.last())
        assertEquals(3, origin.requests.size)
    }

    @Test
    fun streamingTailLargerThanIntMaxStillWritesFirstChunk() = runSuspendTest {
        val total = 5_593_538_471L
        val offset = 2_409_005_056L
        val sample = byteArrayOf(6, 12, 24, 48)
        val inspector = DefaultClipboardUrlShareInspector(
            clientProvider = {
                mockClient { request ->
                    val probe = request.headers[HttpHeaders.Range] == "bytes=0-0"
                    respond(
                        content = ByteReadChannel(if (probe) sample.copyOf(1) else sample),
                        status = HttpStatusCode.PartialContent,
                        headers = headersOf(
                            HttpHeaders.ContentRange to listOf(
                                if (probe) "bytes 0-0/$total" else "bytes $offset-${total - 1}/$total",
                            ),
                            HttpHeaders.ContentLength to listOf(if (probe) "1" else "${total - offset}"),
                            HttpHeaders.ContentType to listOf("application/octet-stream"),
                        ),
                    )
                }
            },
            capabilities = NATIVE,
        )
        val share = assertIs<ClipboardUrlShareInspectionResult.Success>(inspector.inspect("https://example.test/large.bin"))
        val source = assertNotNull(ClipboardUrlShareSourceRegistry.find(share.file.path))
        val output = RecordingWriter()
        // The fixture ends after the first chunk instead of materializing the multi-gigabyte range.
        assertFails { source.streamRange(offset, total, output) }
        assertContentEquals(sample, output.bytes())
    }

    @Test
    fun invalidOrCredentialedUrlIsRejectedBeforeCreatingAClient()= runSuspendTest {
        var clients = 0
        val inspector = DefaultClipboardUrlShareInspector(
            clientProvider = {
                clients++
                error("client should not be created")
            },
            capabilities = NATIVE,
        )

        val result = inspector.inspect("https://user:secret@example.test/file.bin")

        assertEquals(
            ClipboardUrlDownloadError.InvalidUrl,
            assertIs<ClipboardUrlShareInspectionResult.Failure>(result).error,
        )
        assertEquals(0, clients)
    }

    private fun mockClient(handler: io.ktor.client.engine.mock.MockRequestHandler): HttpClient =
        HttpClient(MockEngine(handler)) {
            expectSuccess = false
            followRedirects = false
        }

    private inner class RangeOrigin(size: Int, var etag: String = ETAG) {
        val bytes = ByteArray(size) { index -> (index xor (index shr 20)).toByte() }
        val requests = mutableListOf<Pair<String, String?>>()
        var forbidden = false

        suspend fun inspect(): ClipboardUrlShareInspectionResult.Success {
            val inspector = DefaultClipboardUrlShareInspector(
                clientProvider = {
                    mockClient { request ->
                        val range = assertNotNull(request.headers[HttpHeaders.Range])
                        requests += range to request.headers[HttpHeaders.IfRange]
                        if (forbidden) {
                            return@mockClient respond(ByteReadChannel(byteArrayOf()), HttpStatusCode.Forbidden)
                        }
                        val (start, end) = range.removePrefix("bytes=").split('-').map(String::toInt)
                        val body = bytes.copyOfRange(start, end + 1)
                        respond(
                            content = ByteReadChannel(body),
                            status = HttpStatusCode.PartialContent,
                            headers = headersOf(
                                HttpHeaders.ContentLength to listOf(body.size.toString()),
                                HttpHeaders.ContentRange to listOf("bytes $start-$end/${bytes.size}"),
                                HttpHeaders.ContentType to listOf("application/octet-stream"),
                                HttpHeaders.ContentDisposition to listOf("attachment; filename=data.bin"),
                                HttpHeaders.CacheControl to listOf("no-cache, no-store, must-revalidate"),
                                HttpHeaders.ETag to listOf(etag),
                            ),
                        )
                    }
                },
                capabilities = NATIVE,
            )
            return assertIs<ClipboardUrlShareInspectionResult.Success>(
                inspector.inspect("https://example.test/data.bin")
            )
        }
    }

    private class RecordingWriter : LinkShareHttpResponseBodyWriter {
        private val chunks = mutableListOf<ByteArray>()
        var flushed = false
            private set

        override suspend fun write(bytes: ByteArray, offset: Int, length: Int) {
            chunks += bytes.copyOfRange(offset, offset + length)
        }

        override suspend fun flush() {
            flushed = true
        }

        fun bytes(): ByteArray = chunks.fold(byteArrayOf()) { result, chunk -> result + chunk }
    }

    private companion object {
        const val BLOCK_BYTES = 1024 * 1024
        const val ETAG = "\"first-version\""
        val NATIVE = ClipboardUrlDownloadPlatformCapabilities(
            platformName = "Desktop",
            canSetCookie = true,
            canSetUserAgent = true,
            canControlAutomaticHeaders = true,
            browserCredentialsOmitted = false,
        )
    }
}
