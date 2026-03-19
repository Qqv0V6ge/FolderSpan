package app.filemanager.ui.state.main

import app.filemanager.data.file.FileSimpleInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncStateTest {
    @Test
    fun parseSyncFilterPatternsSplitsAndTrims() {
        val patterns = parseSyncFilterPatterns("*.tmp, *.log;cache/*\n  .DS_Store  ")
        assertEquals(listOf("*.tmp", "*.log", "cache/*", ".DS_Store"), patterns)
    }

    @Test
    fun syncFilterMatchesSupportsNameAndRelativePath() {
        val patterns = listOf("*.tmp", "cache/*")

        assertTrue(syncFilterMatches("cache/a.txt", "a.txt", patterns))
        assertTrue(syncFilterMatches("foo/bar.tmp", "bar.tmp", patterns))
        assertFalse(syncFilterMatches("docs/readme.md", "readme.md", patterns))
    }

    @Test
    fun syncFileChangedUsesSizeAndMtime() {
        val source = FileSimpleInfo.pathFileSimpleInfo("/a.txt").withCopy(
            isDirectory = false,
            name = "a.txt",
            size = 100,
            updatedDate = 200,
        )
        val sameTarget = source.withCopy(path = "/b.txt")
        val largerTarget = source.withCopy(path = "/b.txt", size = 120)
        val newerTarget = source.withCopy(path = "/b.txt", updatedDate = 300)

        assertFalse(syncFileChanged(source, sameTarget))
        assertTrue(syncFileChanged(source, largerTarget))
        assertFalse(syncFileChanged(source, newerTarget))
        assertTrue(syncFileChanged(newerTarget, source))
    }

    @Test
    fun buildSyncRenamePathFindsNextAvailableIndex() {
        val occupied = setOf(
            "/target/a.txt",
            "/target/a(1).txt",
            "/target/a(2).txt",
        )

        val renamed = buildSyncRenamePath(
            path = "/target/a.txt",
            isDirectory = false,
            occupied = occupied,
            separator = "/",
        )

        assertEquals("/target/a(3).txt", renamed)
    }

    @Test
    fun syncTargetInsideSourcePathDetectsNestedPath() {
        assertTrue(
            syncTargetInsideSourcePath(
                sourcePath = "/remote/source",
                targetPath = "/remote/source/backup",
                separator = "/",
            )
        )
    }

    @Test
    fun syncTargetInsideSourcePathIgnoresSiblingPath() {
        assertFalse(
            syncTargetInsideSourcePath(
                sourcePath = "/remote/source",
                targetPath = "/remote/source-copy",
                separator = "/",
            )
        )
    }
}
