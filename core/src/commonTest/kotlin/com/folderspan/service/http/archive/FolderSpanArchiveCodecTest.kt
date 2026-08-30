package com.folderspan.service.http.archive

import kotlin.test.*
import strings.AppStrings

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

        assertEquals(
            AppStrings.ui_archive_file_path_duplication_arg0.format(arg0 = "dup.txt"),
            failure.message,
        )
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

        assertEquals(AppStrings.ui_archive_entry_length_does_not_match_or_ends_prematurely, failure.message)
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

        assertEquals(AppStrings.ui_archive_entry_length_does_not_match_or_ends_prematurely, failure.message)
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
