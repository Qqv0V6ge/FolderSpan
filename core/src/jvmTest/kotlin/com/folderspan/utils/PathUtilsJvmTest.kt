package com.folderspan.utils

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PathUtilsJvmTest {
    @Test
    fun cachePathUsesApplicationPrivateDirectory() {
        val cachePath = Path.of(PathUtils.getCachePath()).toAbsolutePath().normalize()
        val sharedTempPath = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize()

        assertTrue(Files.isDirectory(cachePath))
        assertFalse(cachePath == sharedTempPath)
        if (Files.getFileStore(cachePath).supportsFileAttributeView("posix")) {
            val permissions = Files.getPosixFilePermissions(cachePath)
            assertFalse(PosixFilePermission.GROUP_READ in permissions)
            assertFalse(PosixFilePermission.GROUP_WRITE in permissions)
            assertFalse(PosixFilePermission.GROUP_EXECUTE in permissions)
            assertFalse(PosixFilePermission.OTHERS_READ in permissions)
            assertFalse(PosixFilePermission.OTHERS_WRITE in permissions)
            assertFalse(PosixFilePermission.OTHERS_EXECUTE in permissions)
        }
    }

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

    @Test
    fun traversalDoesNotFollowDirectorySymlinksOutsideRoot() = runBlocking {
        val root = Files.createTempDirectory("path-utils-root")
        val outside = Files.createTempDirectory("path-utils-outside")
        try {
            Files.writeString(outside.resolve("outside-secret.txt"), "secret")
            Files.createSymbolicLink(root.resolve("outside-link"), outside)

            val results = PathUtils.traverse(root.toString()).toList()
            val emittedPaths = results
                .flatMap { result -> result.getOrThrow() }
                .map { file -> file.path }

            assertTrue(emittedPaths.any { path -> path.endsWith("outside-link") })
            assertFalse(emittedPaths.any { path -> path.endsWith("outside-secret.txt") })
        } finally {
            root.toFile().deleteRecursively()
            outside.toFile().deleteRecursively()
        }
    }
}
