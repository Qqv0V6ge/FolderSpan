package com.folderspan.service.http.server

import android.os.Build
import android.system.Os
import androidx.test.platform.app.InstrumentationRegistry
import com.folderspan.service.http.server.linkshare.LinkShareFileDelivery
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.server.mp4.sampleMp4
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.PathUtils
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
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HttpShareFileServerRangeAndroidTest {
    @Test
    fun sharedDirectoryCheckDoesNotFollowSymbolicLinks() = runBlocking(Dispatchers.IO) {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val directory = File.createTempFile("link-share-path-", "", cache)
        val outside = File.createTempFile("link-share-outside-", ".txt", cache)
        try {
            assertTrue(directory.delete() && directory.mkdir())
            val inside = directory.resolve("inside.txt").apply { writeText("inside") }
            val link = directory.resolve("link.txt")
            Os.symlink(outside.absolutePath, link.absolutePath)
            assertTrue(PathUtils.isPathWithinRoot(FileAccessPermission.Allowed, directory.path, inside.path))
            assertFalse(PathUtils.isPathWithinRoot(FileAccessPermission.Allowed, directory.path, link.path))
        } finally {
            directory.deleteRecursively()
            outside.delete()
        }
    }

    @Test
    fun previewRangesMoveIndexAndInterleaveAudioWithoutRewritingAndroidFile() = runBlocking(Dispatchers.IO) {
        withSharedFile(".mp4") { uri, file, _ ->
            val source = sampleMp4()
            file.writeBytes(source)
            withRange(uri, "bytes=28-31") { connection ->
                assertEquals(206, connection.responseCode)
                assertEquals("moov", connection.inputStream.use { it.readBytes() }.decodeToString())
            }
            val boundary = source.size - 524288 - 32
            withRange(uri, "bytes=${boundary - 1}-${boundary + 1}") { connection ->
                assertEquals(206, connection.responseCode)
                assertContentEquals(byteArrayOf(1, 3, 3), connection.inputStream.use { it.readBytes() })
            }
            assertContentEquals(source, file.readBytes())
        }
    }

    @Test
    fun suffixRangeServesOnlyTheEndOfAnAndroidFile() = runBlocking(Dispatchers.IO) {
        withSharedFile(".mp4") { uri, _, content ->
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
        withSharedFile(".txt") { uri, _, content ->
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

    @Test
    fun reconnectResumesOnlyTheSameVersionOfAnAndroidFile() = runBlocking(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return@runBlocking
        withSharedFile(".bin") { uri, file, content ->
            val originalTimestamp = 1_700_000_000_000L
            assertTrue(file.setLastModified(originalTimestamp))
            val initialTag = withRange(uri) { connection ->
                assertEquals(200, connection.responseCode)
                val tag = assertNotNull(connection.getHeaderField("ETag"))
                assertTrue(tag.startsWith('"') && tag.endsWith('"'))
                connection.inputStream.use { assertEquals(content[0].toInt(), it.read()) }
                tag
            }
            withRange(uri, "bytes=4096-", ifRange = initialTag) { connection ->
                assertEquals(206, connection.responseCode)
                assertEquals(initialTag, connection.getHeaderField("ETag"))
                assertEquals("bytes 4096-5999/6000", connection.getHeaderField("Content-Range"))
                assertContentEquals(content.copyOfRange(4_096, 6_000), connection.inputStream.use { it.readBytes() })
            }

            val updated = content.reversedArray()
            file.writeBytes(updated)
            assertTrue(file.setLastModified(originalTimestamp))
            assertEquals(originalTimestamp, file.lastModified())
            withRange(uri, "bytes=4096-", ifRange = initialTag) { connection ->
                assertEquals(200, connection.responseCode)
                assertNotEquals(initialTag, assertNotNull(connection.getHeaderField("ETag")))
                assertContentEquals(updated, connection.inputStream.use { it.readBytes() })
            }
            withRange(uri, "bytes=4096-", ifMatch = initialTag) { connection ->
                assertEquals(412, connection.responseCode)
                assertContentEquals(byteArrayOf(), connection.errorStream?.use { it.readBytes() } ?: byteArrayOf())
            }
        }
    }

    private suspend fun withSharedFile(suffix: String, block: (URI, File, ByteArray) -> Unit) {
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
            block(URI("http://127.0.0.1:$port/${file.name}?preview=1"), file, content)
        } finally {
            server.stop()
            file.delete()
        }
    }

    private inline fun <T> withRange(
        uri: URI,
        range: String? = null,
        ifRange: String? = null,
        ifMatch: String? = null,
        block: (HttpURLConnection) -> T,
    ): T {
        val connection = uri.toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            range?.let { connection.setRequestProperty("Range", it) }
            ifRange?.let { connection.setRequestProperty("If-Range", it) }
            ifMatch?.let { connection.setRequestProperty("If-Match", it) }
            return block(connection)
        } finally {
            connection.disconnect()
        }
    }
}
