package com.folderspan.service.http.archive

import kotlin.test.*

class FolderSpanArchiveCodecTest {
    @Test
    fun archiveRoundTripPreservesDirectoriesAndFiles() {
        val payload = byteArrayOf(1, 2, 3, 4)
        val encoded = FolderSpanArchiveCodec.encodeForTests(
            listOf(
                FolderSpanArchiveEntry.directory("docs"),
                FolderSpanArchiveEntry.file("docs/readme.txt", payload),
            )
        )

        assertContentEquals(FolderSpanArchiveCodec.MAGIC, encoded.copyOf(FolderSpanArchiveCodec.MAGIC.size))

        val decoded = FolderSpanArchiveCodec.decodeForTests(encoded)

        assertEquals(2, decoded.size)
        assertEquals(FolderSpanArchiveEntryKind.Directory, decoded[0].header.kind)
        assertEquals("docs", decoded[0].header.relativePath)
        assertEquals(FolderSpanArchiveEntryKind.File, decoded[1].header.kind)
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
            "C:/drive.txt",
            "%2Fencoded-absolute.txt",
            "nested/%252e%252e/escape.txt",
            "control\u0000.txt",
        )

        unsafePaths.forEach { path ->
            assertFailsWith<IllegalArgumentException>("path=$path") {
                FolderSpanArchiveEntry.file(path, byteArrayOf(1))
            }
        }
    }

    @Test
    fun archiveRejectsDuplicateFileEntries() {
        val encoded = FolderSpanArchiveCodec.encodeForTests(
            listOf(
                FolderSpanArchiveEntry.file("dup.txt", byteArrayOf(1)),
                FolderSpanArchiveEntry.file("dup.txt", byteArrayOf(2)),
            ),
            validateBeforeEncode = false,
        )

        val failure = assertFailsWith<IllegalArgumentException> {
            FolderSpanArchiveCodec.decodeForTests(encoded)
        }

        assertTrue(failure.message.orEmpty().contains("重复"))
    }

    @Test
    fun archiveRejectsDeclaredSizeMismatch() {
        val encoded = FolderSpanArchiveCodec.encodeForTests(
            listOf(
                FolderSpanArchiveEntry.file(
                    relativePath = "bad-size.txt",
                    data = byteArrayOf(1, 2, 3),
                    declaredSize = 4L,
                )
            ),
            validateBeforeEncode = false,
        )

        val failure = assertFailsWith<IllegalArgumentException> {
            FolderSpanArchiveCodec.decodeForTests(encoded)
        }

        assertTrue(failure.message.orEmpty().contains("长度"))
    }

    @Test
    fun archiveRejectsTruncatedPayload() {
        val encoded = FolderSpanArchiveCodec.encodeForTests(
            listOf(FolderSpanArchiveEntry.file("short.txt", byteArrayOf(1, 2, 3, 4)))
        )
        val truncated = encoded.copyOf(encoded.size - 2)

        val failure = assertFailsWith<IllegalArgumentException> {
            FolderSpanArchiveCodec.decodeForTests(truncated)
        }

        assertTrue(failure.message.orEmpty().contains("提前结束"))
    }

    @Test
    fun archiveTargetPathPreservesRootDestination() {
        assertEquals(
            "/nested/small.bin",
            FolderSpanArchiveCodec.buildTargetPath("/", "nested/small.bin", "/")
        )
        assertEquals(
            "C:\\nested\\small.bin",
            FolderSpanArchiveCodec.buildTargetPath("C:\\", "nested/small.bin", "\\")
        )
    }
}
