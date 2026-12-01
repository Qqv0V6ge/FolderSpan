package com.folderspan.ui.state.file

import android.os.Environment
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path.Companion.toPath

class UrlDownloadPublicationAndroidTest {
    @Test
    fun revokedDirectoryWritePermissionPreservesExistingFilesAndCanRecover() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "publication-permissions-${System.nanoTime()}").apply { mkdirs() }.canonicalFile
        val source = File(context.cacheDir, "permission-source-${System.nanoTime()}").apply { writeText("verified payload") }
        val existing = File(directory, "existing.bin").apply { writeText("original") }
        try {
            Files.setPosixFilePermissions(directory.toPath(), PosixFilePermissions.fromString("r-x------"))
            assertFailsWith<IOException> {
                UrlDownloadLocalPublication.prepare(source.path.toPath(), source.length(),
                    source.readBytes().toByteString().sha256(), directory.path.toPath(), "result.bin")
            }
            assertEquals("original", existing.readText())
            Files.setPosixFilePermissions(directory.toPath(), PosixFilePermissions.fromString("rwx------"))
            val staged = UrlDownloadLocalPublication.prepare(source.path.toPath(), source.length(),
                source.readBytes().toByteString().sha256(), directory.path.toPath(), "result.bin")
            assertTrue(staged.publish())
            assertTrue(staged.hasCommitted())
            assertEquals("original", existing.readText())
        } finally {
            Files.setPosixFilePermissions(directory.toPath(), PosixFilePermissions.fromString("rwx------"))
            directory.deleteRecursively()
            source.delete()
        }
    }

    @Test
    fun sharedStoragePublicationPreservesIdentityAndNeverReplacesAnExistingFile() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(checkNotNull(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)),
            "publication-${System.nanoTime()}").apply { mkdirs() }.canonicalPath.toPath()
        val source = File(context.cacheDir, "download-${System.nanoTime()}").apply { writeText("verified payload") }
        try {
            val staged = UrlDownloadLocalPublication.prepare(
                source.path.toPath(), source.length(), source.readBytes().toByteString().sha256(), directory, "result.bin",
            )
            File((directory / "result.bin").toString()).writeText("existing file")
            assertFalse(staged.publish())
            assertEquals("existing file", File((directory / "result.bin").toString()).readText())
            val publication = staged.copy(destination = directory / "other.bin")
            assertTrue(publication.publish())
            assertTrue(publication.hasCommitted())
            publication.discardTemporaryFile()
            assertTrue(publication.hasCommitted())
        } finally {
            source.delete()
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }
}
