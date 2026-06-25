package app.filemanager.clipboard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClipboardParserTest {

    @Test
    fun parseClipboardContent_detectsUrls() {
        val content = ClipboardContent(texts = listOf("https://example.com"))

        val result = parseClipboardContent(content)

        assertEquals(listOf("https://example.com"), result.urls)
        assertTrue(result.paths.isEmpty())
    }

    @Test
    fun parseClipboardContent_convertsFileUrlToPath() {
        val content = ClipboardContent(texts = listOf("file:///Users/test/report.txt"))

        val result = parseClipboardContent(content)

        assertEquals(listOf("/Users/test/report.txt"), result.paths)
        assertTrue(result.urls.isEmpty())
    }

    @Test
    fun parseClipboardContent_keepsWindowsPaths() {
        val content = ClipboardContent(texts = listOf("C:\\Users\\me\\file.txt"))

        val result = parseClipboardContent(content)

        assertEquals(listOf("C:\\Users\\me\\file.txt"), result.paths)
        assertTrue(result.urls.isEmpty())
    }

    @Test
    fun parseClipboardContent_handlesMixedEntries() {
        val content = ClipboardContent(
            texts = listOf("/tmp/data\nhttps://example.com"),
            filePaths = listOf("/var/log")
        )

        val result = parseClipboardContent(content)

        assertEquals(listOf("/var/log", "/tmp/data"), result.paths)
        assertEquals(listOf("https://example.com"), result.urls)
    }
}
