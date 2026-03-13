package app.filemanager.utils

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileUtilsJvmTest {
    @Test
    fun writeBytesDoesNotPreallocateWholeTargetBeforeDataArrives() = runBlocking {
        val tempDir = Files.createTempDirectory("fileutils-jvm-").toFile()
        try {
            val target = File(tempDir, "large.bin")
            val path = target.absolutePath
            val fileSize = 128L * 1024 * 1024 + 1_024L
            val head = byteArrayOf(1, 2, 3)
            val tail = byteArrayOf(4, 5, 6)
            val tailOffset = fileSize - tail.size

            val firstWrite = FileUtils.writeBytes(path, fileSize, head, 0L)
            assertTrue(firstWrite.isSuccess, firstWrite.exceptionOrNull()?.stackTraceToString().orEmpty())
            assertTrue(firstWrite.getOrThrow())
            assertEquals(head.size.toLong(), target.length(), "首块写入后不应把最终文件大小提前铺满")

            val secondWrite = FileUtils.writeBytes(path, fileSize, tail, tailOffset)
            assertTrue(secondWrite.isSuccess, secondWrite.exceptionOrNull()?.stackTraceToString().orEmpty())
            assertTrue(secondWrite.getOrThrow())

            assertEquals(fileSize, target.length())
            assertContentEquals(head, FileUtils.readFileRange(path, 0L, head.size.toLong()).getOrThrow())
            assertContentEquals(tail, FileUtils.readFileRange(path, tailOffset, fileSize).getOrThrow())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun readFileRejectsLargeFilesInsteadOfLoadingWholeFileIntoMemory() {
        val tempDir = Files.createTempDirectory("fileutils-jvm-large-read-").toFile()
        try {
            val target = File(tempDir, "huge.bin")
            RandomAccessFile(target, "rw").use { raf ->
                raf.setLength(64L * 1024 * 1024 + 1L)
            }

            val result = FileUtils.readFile(target.absolutePath)
            assertTrue(result.isFailure)
            assertEquals(
                "文件过大，无法一次性读入内存：${target.length()} bytes，请改用分块读取",
                result.exceptionOrNull()?.message
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
