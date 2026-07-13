package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.absolutePathString
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileEditorContentAccessJvmTest {
    @Test
    fun localSourceReadsRangeAndReplacesContentFromChunks() = withTempFile(
        initialContent = "0123456789".encodeToByteArray(),
    ) { path ->
        runBlocking {
            val source = createFileEditorContentSource(
                file = localFile(path, size = 10L),
                requestedCanWrite = true,
            ).getOrThrow()

            assertContentEquals(
                "2345".encodeToByteArray(),
                source.readRange(2L, 6L).getOrThrow(),
            )

            val progress = mutableListOf<Pair<Long, Long>>()
            val replacement = listOf("hello", "-", "world")
                .map(String::encodeToByteArray)
            val result = source.replaceContent(
                newSize = 11L,
                content = flowOf(*replacement.toTypedArray()),
            ) { completed, total ->
                progress += completed to total
            }

            assertTrue(result.isSuccess)
            assertEquals(11L, source.size)
            assertContentEquals("hello-world".encodeToByteArray(), path.readBytes())
            assertEquals(11L to 11L, progress.last())
            source.close()
        }
    }

    @Test
    fun failedStreamingReplacementKeepsOriginalFile() = withTempFile(
        initialContent = "original".encodeToByteArray(),
    ) { path ->
        runBlocking {
            val source = createFileEditorContentSource(
                file = localFile(path, size = 8L),
                requestedCanWrite = true,
            ).getOrThrow()

            val result = source.replaceContent(
                newSize = 8L,
                content = flow {
                    emit("changed".encodeToByteArray())
                    throw IllegalStateException("模拟流式写入中断")
                },
            )

            assertTrue(result.isFailure)
            assertEquals(8L, source.size)
            assertContentEquals("original".encodeToByteArray(), path.readBytes())
            source.close()
        }
    }

    @Test
    fun readOnlySourceRejectsWritesAndWritableSourceSupportsEmptyFile() = withTempFile(
        initialContent = "keep".encodeToByteArray(),
    ) { path ->
        runBlocking {
            val readOnlySource = createFileEditorContentSource(
                file = localFile(path, size = 4L),
                requestedCanWrite = false,
            ).getOrThrow()

            val denied = readOnlySource.replaceContent(
                newSize = 0L,
                content = emptyFlow(),
            )
            assertTrue(denied.isFailure)
            assertContentEquals("keep".encodeToByteArray(), path.readBytes())

            val writableSource = createFileEditorContentSource(
                file = localFile(path, size = 4L),
                requestedCanWrite = true,
            ).getOrThrow()
            val emptied = writableSource.replaceContent(
                newSize = 0L,
                content = emptyFlow(),
            )

            assertTrue(emptied.isSuccess)
            assertEquals(0L, writableSource.size)
            assertContentEquals(byteArrayOf(), writableSource.readRange(0L, 0L).getOrThrow())
            assertEquals(0L, Files.size(path))
            readOnlySource.close()
            writableSource.close()
        }
    }

    @Test
    fun sourceRejectsAnUnboundedSingleRange() {
        val directory = Files.createTempDirectory("folderspan-editor-range-")
        val path = directory.resolve("large.bin")
        try {
            RandomAccessFile(path.toFile(), "rw").use { file ->
                file.setLength(5L * 1024 * 1024)
            }
            runBlocking {
                val source = createFileEditorContentSource(
                    file = localFile(path, size = Files.size(path)),
                    requestedCanWrite = false,
                ).getOrThrow()

                assertTrue(source.readRange(0L, 4L * 1024 * 1024 + 1L).isFailure)
                source.close()
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    private fun localFile(path: Path, size: Long): FileSimpleInfo = FileSimpleInfo(
        name = path.fileName.toString(),
        isDirectory = false,
        isHidden = false,
        path = path.absolutePathString(),
        mineType = "application/octet-stream",
        size = size,
        createdDate = 0L,
        updatedDate = 0L,
        protocol = FileProtocol.Local,
        protocolId = "",
    )

    private inline fun withTempFile(
        initialContent: ByteArray,
        block: (Path) -> Unit,
    ) {
        val directory = Files.createTempDirectory("folderspan-editor-content-")
        val path = directory.resolve("sample.bin")
        try {
            path.writeBytes(initialContent)
            block(path)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
