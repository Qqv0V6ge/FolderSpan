package com.folderspan.utils

import com.folderspan.test.runSuspendTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WebInMemoryFileStoreTest {
    @Test
    fun exclusivePublicationCopiesCompleteContentAndPreservesExistingSiblings() {
        val root = "/web-exclusive-test"
        WebInMemoryFileStore.ensureDirectory(root).getOrThrow()
        try {
            val data = byteArrayOf(1, 2, 3)
            val path = "$root/complete"
            assertTrue(WebInMemoryFileStore.createFileExclusive(path, data))
            data[0] = 9
            val revision = assertNotNull(WebInMemoryFileStore.fileRevision(path))
            assertFalse(WebInMemoryFileStore.createFileExclusive(path, data))
            assertContentEquals(byteArrayOf(1, 2, 3), WebInMemoryFileStore.readFile(path).getOrThrow())
            assertEquals(revision, WebInMemoryFileStore.fileRevision(path))
            WebInMemoryFileStore.writeBytes(path, data.size.toLong(), data, 0).getOrThrow()
            assertEquals(revision + 1, WebInMemoryFileStore.fileRevision(path))
            assertFalse(WebInMemoryFileStore.createFileExclusive(root, data))
            assertFalse(WebInMemoryFileStore.createFileExclusive("$root/missing/a", data))
            assertFalse(WebInMemoryFileStore.createFileExclusive("$root/../escape", data))
            assertEquals(1, WebInMemoryFileStore.list(root).getOrThrow().size)
        } finally {
            WebInMemoryFileStore.delete(root)
        }
    }

    @Test
    fun directoryIdentitySurvivesEditsButNotReplacement() {
        val root = "/web-directory-identity-test"
        WebInMemoryFileStore.ensureDirectory(root).getOrThrow()
        val identity = assertNotNull(WebInMemoryFileStore.objectIdentity(root))
        try {
            WebInMemoryFileStore.writeBytes("$root/note.txt", 3, "abc".encodeToByteArray(), 0).getOrThrow()
            assertEquals(identity, WebInMemoryFileStore.objectIdentity(root))
            WebInMemoryFileStore.rename("/", root.removePrefix("/"), "web-directory-identity-renamed").getOrThrow()
            assertEquals(identity, WebInMemoryFileStore.objectIdentity("/web-directory-identity-renamed"))
            WebInMemoryFileStore.delete("/web-directory-identity-renamed").getOrThrow()
            WebInMemoryFileStore.createDirectory(root).getOrThrow()
            assertNotEquals(identity, WebInMemoryFileStore.objectIdentity(root))
        } finally {
            WebInMemoryFileStore.delete(root)
            WebInMemoryFileStore.delete("/web-directory-identity-renamed")
        }
    }

    @Test
    fun putFileWithExternalSourceReadsRangeWithoutStoringContent() = runSuspendTest {
        val basePath = "/web-drop-source-test"
        val relativePath = "payload.bin"
        val content = byteArrayOf(0, 1, 2, 3, 4)
        val source = RecordingWebExternalFileSource(content)

        WebInMemoryFileStore.ensureDirectory(basePath).getOrThrow()
        WebInMemoryFileStore.putFile(
            basePath = basePath,
            relativePath = relativePath,
            size = content.size.toLong(),
            lastModified = 1234L,
            source = source,
        )

        val path = "$basePath/$relativePath"
        assertTrue(WebInMemoryFileStore.readFile(path).isFailure)
        assertContentEquals(byteArrayOf(1, 2, 3), WebInMemoryFileStore.readExternalFileRange(path, 1L, 4L).getOrThrow())
        assertEquals(content.size.toLong(), WebInMemoryFileStore.get(path).getOrThrow().size)
        assertEquals(listOf(1L to 4L), source.requests)
    }

    @Test
    fun writtenMemoryFileDoesNotUseExternalSourcePath() {
        val path = "/web-memory-file-test/payload.txt"
        val content = "hello".encodeToByteArray()

        WebInMemoryFileStore.ensureDirectory("/web-memory-file-test").getOrThrow()
        WebInMemoryFileStore.writeBytes(path, content.size.toLong(), content, 0L).getOrThrow()

        assertTrue(!WebInMemoryFileStore.hasExternalFileSource(path))
        assertContentEquals(content, WebInMemoryFileStore.readFile(path).getOrThrow())
    }

    private class RecordingWebExternalFileSource(
        private val content: ByteArray,
    ) : WebExternalFileSource {
        val requests = mutableListOf<Pair<Long, Long>>()

        override suspend fun readRange(start: Long, endExclusive: Long): Result<ByteArray> {
            requests += start to endExclusive
            return Result.success(content.copyOfRange(start.toInt(), endExclusive.toInt()))
        }
    }
}
