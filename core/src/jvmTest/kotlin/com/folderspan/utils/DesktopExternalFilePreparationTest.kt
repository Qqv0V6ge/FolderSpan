package com.folderspan.utils

import com.folderspan.data.file.FileProtocol
import com.folderspan.ui.state.file.ExternalFileSkipReason
import java.nio.file.Files
import kotlin.io.path.createDirectory
import kotlin.io.path.createFile
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopExternalFilePreparationTest {
    @Test
    fun dragAndClipboardPreparationKeepsFilesDirectoriesAndDedupeSemantics() {
        val root = Files.createTempDirectory("folderspan-external-preparation")
        try {
            val file = root.resolve("report.txt").createFile().also { path -> path.writeText("report") }
            val directory = root.resolve("folder").createDirectory()
            val missing = root.resolve("missing.txt")

            val batch = prepareDesktopExternalFiles(
                listOf(file.toFile(), file.toFile(), directory.toFile(), missing.toFile())
            )

            assertEquals(listOf("report.txt", "folder"), batch.files.map { item -> item.name })
            assertTrue(batch.files.all { item -> item.protocol == FileProtocol.Local })
            assertEquals(4, batch.representedItemCount)
            assertEquals(
                setOf(ExternalFileSkipReason.Duplicate, ExternalFileSkipReason.Unreadable),
                batch.skipped.map { item -> item.reason }.toSet(),
            )
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
