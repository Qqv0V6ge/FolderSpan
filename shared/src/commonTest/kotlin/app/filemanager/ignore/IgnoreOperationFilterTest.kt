package app.filemanager.ignore

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.test.runSuspendTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IgnoreOperationFilterTest {
    @Test
    fun filtersIgnoredDirectorySubtreesAndProtectsSourceAncestors() {
        val root = file("/project", isDirectory = true)
        val matcher = matcher(
            basePath = root.path,
            lines = listOf(
                "build/",
                "*.tmp",
            )
        )

        val result = filterIgnoredOperationEntries(
            root = root,
            entries = listOf(
                file("/project/build", isDirectory = true),
                file("/project/build/generated.bin"),
                file("/project/cache.tmp"),
                file("/project/src", isDirectory = true),
                file("/project/src/main.kt"),
            ),
            matcher = matcher,
            separator = "/",
        )

        assertEquals(
            setOf("/project/src", "/project/src/main.kt"),
            result.entries.map { item -> item.path }.toSet(),
        )
        assertEquals(setOf("/project"), result.protectedSourceDirectories)
        assertEquals(3, result.skippedCount)
    }

    @Test
    fun preservesLaterNegationRulesForNonSkippedSubtrees() {
        val root = file("/project", isDirectory = true)
        val matcher = matcher(
            basePath = root.path,
            lines = listOf(
                "*.log",
                "!keep.log",
            )
        )

        val result = filterIgnoredOperationEntries(
            root = root,
            entries = listOf(
                file("/project/error.log"),
                file("/project/keep.log"),
            ),
            matcher = matcher,
            separator = "/",
        )

        assertEquals(listOf("/project/keep.log"), result.entries.map { item -> item.path })
        assertEquals(setOf("/project"), result.protectedSourceDirectories)
        assertEquals(1, result.skippedCount)
    }

    @Test
    fun skipsEnabledIgnoreFileItselfDuringOperations() {
        val root = file("/project", isDirectory = true)
        val matcher = matcher(
            basePath = root.path,
            lines = emptyList(),
        )

        val result = filterIgnoredOperationEntries(
            root = root,
            entries = listOf(
                file("/project/.gitignore"),
                file("/project/src", isDirectory = true),
                file("/project/src/main.kt"),
            ),
            matcher = matcher,
            separator = "/",
        )

        assertEquals(
            setOf("/project/src", "/project/src/main.kt"),
            result.entries.map { item -> item.path }.toSet(),
        )
        assertEquals(setOf("/project"), result.protectedSourceDirectories)
        assertEquals(1, result.skippedCount)
        assertTrue(matcher.matchesOperationSkip("/project/.gitignore", isDirectory = false))
        assertFalse(matcher.matchesOperationSkip("/project/src/main.kt", isDirectory = false))
    }

    @Test
    fun detectsExplicitlySelectedIgnoredRoot() {
        val selectedRoot = file("/project/build", isDirectory = true)
        val matcher = matcher(
            basePath = "/project",
            lines = listOf("build/"),
        )

        assertTrue(matcher.matches(selectedRoot.path, selectedRoot.isDirectory))
        assertFalse(matcher.matches("/project/src", isDirectory = true))
    }

    @Test
    fun loadsRulesForRemoteProtocolScopesWithFakeReaders() = runSuspendTest {
        listOf(FileProtocol.Share, FileProtocol.Device, FileProtocol.Network).forEach { protocol ->
            val readPaths = mutableListOf<String>()
            val resolved = loadResolvedIgnoreMatcher(
                preference = IgnorePreferenceScope(
                    protocol = protocol,
                    protocolId = "source-id",
                    basePath = "/source",
                    ignoreFiles = listOf(".gitignore"),
                    separator = "/",
                )
            ) { path ->
                readPaths += path
                Result.success(listOf("ignored.txt"))
            }

            assertEquals(listOf("/source/.gitignore"), readPaths)
            assertTrue(resolved.matches("/source/ignored.txt", isDirectory = false))
            assertFalse(resolved.matches("/source/visible.txt", isDirectory = false))
        }
    }

    private fun matcher(
        basePath: String,
        lines: List<String>,
    ): ResolvedIgnoreMatcher {
        return ResolvedIgnoreMatcher(
            preference = IgnorePreferenceScope(
                protocol = FileProtocol.Local,
                protocolId = "",
                basePath = basePath,
                ignoreFiles = listOf(".gitignore"),
                separator = "/",
            ),
            matcher = IgnoreMatcher(IgnoreMatcher.parse(lines)),
        )
    }

    private fun file(
        path: String,
        isDirectory: Boolean = false,
    ): FileSimpleInfo {
        return FileSimpleInfo(
            name = path.substringAfterLast('/'),
            isDirectory = isDirectory,
            isHidden = false,
            path = path,
            mineType = "",
            size = if (isDirectory) 0L else 1L,
            createdDate = 1L,
            updatedDate = 1L,
        )
    }
}
