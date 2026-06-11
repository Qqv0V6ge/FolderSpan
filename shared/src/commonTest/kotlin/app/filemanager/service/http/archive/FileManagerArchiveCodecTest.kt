package app.filemanager.service.http.archive

import kotlin.test.*

class FileManagerArchiveCodecTest {
    @Test
    fun archiveRoundTripPreservesDirectoriesAndFiles() {
        val payload = byteArrayOf(1, 2, 3, 4)
        val encoded = FileManagerArchiveCodec.encodeForTests(
            listOf(
                FileManagerArchiveEntry.directory("docs"),
                FileManagerArchiveEntry.file("docs/readme.txt", payload),
            )
        )

        assertContentEquals(FileManagerArchiveCodec.MAGIC, encoded.copyOf(FileManagerArchiveCodec.MAGIC.size))

        val decoded = FileManagerArchiveCodec.decodeForTests(encoded)

        assertEquals(2, decoded.size)
        assertEquals(FileManagerArchiveEntryKind.Directory, decoded[0].header.kind)
        assertEquals("docs", decoded[0].header.relativePath)
        assertEquals(FileManagerArchiveEntryKind.File, decoded[1].header.kind)
        assertEquals("docs/readme.txt", decoded[1].header.relativePath)
        assertContentEquals(payload, decoded[1].data)
    }

    @Test
    fun archiveRejectsUnsafeRelativePaths() {
        val unsafePaths = listOf(
            "",
            "/absolute.txt",
            "../escape.txt",
            "nested/../../escape.txt",
            "dir\\windows.txt",
        )

        unsafePaths.forEach { path ->
            assertFailsWith<IllegalArgumentException>("path=$path") {
                FileManagerArchiveEntry.file(path, byteArrayOf(1))
            }
        }
    }

    @Test
    fun archiveRejectsDuplicateFileEntries() {
        val encoded = FileManagerArchiveCodec.encodeForTests(
            listOf(
                FileManagerArchiveEntry.file("dup.txt", byteArrayOf(1)),
                FileManagerArchiveEntry.file("dup.txt", byteArrayOf(2)),
            ),
            validateBeforeEncode = false,
        )

        val failure = assertFailsWith<IllegalArgumentException> {
            FileManagerArchiveCodec.decodeForTests(encoded)
        }

        assertTrue(failure.message.orEmpty().contains("重复"))
    }

    @Test
    fun archiveRejectsDeclaredSizeMismatch() {
        val encoded = FileManagerArchiveCodec.encodeForTests(
            listOf(
                FileManagerArchiveEntry.file(
                    relativePath = "bad-size.txt",
                    data = byteArrayOf(1, 2, 3),
                    declaredSize = 4L,
                )
            ),
            validateBeforeEncode = false,
        )

        val failure = assertFailsWith<IllegalArgumentException> {
            FileManagerArchiveCodec.decodeForTests(encoded)
        }

        assertTrue(failure.message.orEmpty().contains("长度"))
    }

    @Test
    fun archiveRejectsTruncatedPayload() {
        val encoded = FileManagerArchiveCodec.encodeForTests(
            listOf(FileManagerArchiveEntry.file("short.txt", byteArrayOf(1, 2, 3, 4)))
        )
        val truncated = encoded.copyOf(encoded.size - 2)

        val failure = assertFailsWith<IllegalArgumentException> {
            FileManagerArchiveCodec.decodeForTests(truncated)
        }

        assertTrue(failure.message.orEmpty().contains("提前结束"))
    }

    @Test
    fun archiveTargetPathPreservesRootDestination() {
        assertEquals(
            "/nested/small.bin",
            FileManagerArchiveCodec.buildTargetPath("/", "nested/small.bin", "/")
        )
        assertEquals(
            "C:\\nested\\small.bin",
            FileManagerArchiveCodec.buildTargetPath("C:\\", "nested/small.bin", "\\")
        )
    }
}
