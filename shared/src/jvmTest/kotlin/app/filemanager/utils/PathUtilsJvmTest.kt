package app.filemanager.utils

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PathUtilsJvmTest {
    @Test
    fun getFileAndFolderReturnsEmptyListForEmptyDirectory() {
        val directory = Files.createTempDirectory("path-utils-empty").toFile()
        try {
            val result = PathUtils.getFileAndFolder(directory.absolutePath)

            assertTrue(result.isSuccess)
            assertEquals(emptyList(), result.getOrThrow())
        } finally {
            directory.deleteRecursively()
        }
    }
}
