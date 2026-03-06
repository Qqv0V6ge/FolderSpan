package app.filemanager.utils

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileUtilsJvmTest {
    @Test
    fun writeBytesSupportsFilesLargerThanIntMaxValue() = runBlocking {
        val tempDir = Files.createTempDirectory("fileutils-jvm-").toFile()
        try {
            val target = File(tempDir, "large.bin")
            val path = target.absolutePath
            val fileSize = Int.MAX_VALUE.toLong() + 1_024L
            val head = byteArrayOf(1, 2, 3)
            val tail = byteArrayOf(4, 5, 6)
            val tailOffset = fileSize - tail.size

            val firstWrite = FileUtils.writeBytes(path, fileSize, head, 0L)
            assertTrue(firstWrite.isSuccess, firstWrite.exceptionOrNull()?.stackTraceToString().orEmpty())
            assertTrue(firstWrite.getOrThrow())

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
}
