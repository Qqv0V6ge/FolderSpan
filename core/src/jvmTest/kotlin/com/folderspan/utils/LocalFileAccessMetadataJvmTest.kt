package com.folderspan.utils

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalFileAccessMetadataJvmTest {
    @Test
    fun stagedReplacementInheritsRestrictedPosixPermissions() {
        val directory = createTempDirectory("folderspan-editor-metadata")
        val source = directory.resolve("source.txt")
        val target = directory.resolve("target.txt")
        source.writeText("source")
        target.writeText("target")
        val restricted = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
        Files.setPosixFilePermissions(source, restricted)

        val result = copyLocalFileAccessMetadata(source.toString(), target.toString())

        assertTrue(result.isSuccess)
        assertEquals(restricted, Files.getPosixFilePermissions(target))
        directory.toFile().deleteRecursively()
    }
}
