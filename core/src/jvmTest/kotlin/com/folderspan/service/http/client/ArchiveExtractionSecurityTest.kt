package com.folderspan.service.http.client

import com.folderspan.service.http.archive.FolderSpanArchiveCodec
import com.folderspan.service.http.archive.FolderSpanArchiveEntry
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.io.path.absolutePathString
import kotlin.io.path.exists
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class ArchiveExtractionSecurityTest {
    @Test
    fun extractionRejectsPreExistingSymlinkAncestor() = runBlocking {
        val destinationRoot = Files.createTempDirectory("archive-contained-root")
        val outsideRoot = Files.createTempDirectory("archive-outside-root")
        Files.createSymbolicLink(destinationRoot.resolve("escape"), outsideRoot)
        val archive = FolderSpanArchiveCodec.encodeForTests(
            listOf(
                FolderSpanArchiveEntry.file("escape/pwned.txt", "blocked".encodeToByteArray()),
            ),
        )

        assertFailsWith<FolderSpanArchiveTransferException> {
            extractFolderSpanArchiveToLocal(
                channel = ByteReadChannel(archive),
                destinationRootPath = destinationRoot.absolutePathString(),
            )
        }
        assertFalse(outsideRoot.resolve("pwned.txt").exists())
    }
}
