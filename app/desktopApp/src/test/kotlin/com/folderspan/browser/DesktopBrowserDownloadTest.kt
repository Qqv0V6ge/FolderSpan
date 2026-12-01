package com.folderspan.browser

import com.folderspan.ui.screen.main.parseDownloadShareLink
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopBrowserDownloadTest {
    private val id = UUID.fromString("05b7ae42-8616-4db5-aa98-f5460127167e")
    private val url = "https://example.test/archive.zip?token=sample"

    @Test
    fun nativeMessageAcceptsOnlyTheSelectedLink() {
        val message = """{"id":"$id","url":"$url"}"""
        assertEquals(BrowserDownloadRequest(id, url), readBrowserDownloadRequest(frame(message)))
        assertNull(readBrowserDownloadRequest(frame(message.replace("https:", "ftp:"))))
        assertNull(readBrowserDownloadRequest(frame(message.dropLast(1) + ""","cookie":"sample"}""")))
        assertNull(readBrowserDownloadRequest(frame(message.replace(url, "https://example.test/" + "x".repeat(8192)))))
        assertTrue(isDesktopBrowserDownloadHost(arrayOf(CHROME_EXTENSION_ORIGIN)))
        assertTrue(isDesktopBrowserDownloadHost(arrayOf("/manifest.json", FIREFOX_EXTENSION_ID)))
        assertFalse(isDesktopBrowserDownloadHost(arrayOf("chrome-extension://other/")))
    }

    @Test
    fun authenticatedInboxQueuesEachRequestOnceWithoutWritingItsLink() {
        val directory = Files.createTempDirectory("folderspan-browser-download-test")
        try {
            assertNotNull(DesktopBrowserDownloadInbox.start(directory, ::parseDownloadShareLink)).use { inbox ->
                val request = BrowserDownloadRequest(id, url)
                assertTrue(DesktopBrowserDownloadInbox.send(directory, request))
                assertTrue(DesktopBrowserDownloadInbox.send(directory, request))
                assertEquals(url, runBlocking { withTimeout(1_000) { inbox.requests.receive() } })
                assertTrue(inbox.requests.tryReceive().isFailure)
                assertTrue(DesktopBrowserDownloadInbox.send(directory, request.copy(id = UUID.randomUUID())))
                assertEquals(url, runBlocking { withTimeout(1_000) { inbox.requests.receive() } })
                val endpoint = directory.resolve("browser-download-endpoint")
                assertFalse(Files.readString(endpoint).contains(url))
                if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
                    assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(endpoint))
                    Files.setPosixFilePermissions(endpoint, PosixFilePermissions.fromString("rw-r--r--"))
                    assertFalse(DesktopBrowserDownloadInbox.send(directory, request))
                }
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private fun frame(message: String): DataInputStream {
        val bytes = message.toByteArray()
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use {
            it.writeInt(Integer.reverseBytes(bytes.size))
            it.write(bytes)
        }
        return DataInputStream(ByteArrayInputStream(buffer.toByteArray()))
    }
}
