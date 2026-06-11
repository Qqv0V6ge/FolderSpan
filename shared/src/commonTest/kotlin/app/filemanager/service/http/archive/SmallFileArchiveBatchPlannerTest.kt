package app.filemanager.service.http.archive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SmallFileArchiveBatchPlannerTest {
    @Test
    fun keepsSingleSmallFileOnOriginalPath() {
        val selection = selectSmallFileArchiveBatches(
            items = listOf(TestItem("/src/a.txt", "a.txt", 12L)),
            sourcePath = { it.sourcePath },
            relativePath = { it.relativePath },
            size = { it.size },
        )

        assertTrue(selection.batches.isEmpty())
        assertEquals(listOf("a.txt"), selection.remainingItems.map { it.relativePath })
    }

    @Test
    fun groupsSmallFilesIntoArchiveBatch() {
        val selection = selectSmallFileArchiveBatches(
            items = listOf(
                TestItem("/src/a.txt", "a.txt", 12L),
                TestItem("/src/b.txt", "nested/b.txt", 32L),
            ),
            sourcePath = { it.sourcePath },
            relativePath = { it.relativePath },
            size = { it.size },
        )

        assertEquals(1, selection.batches.size)
        assertTrue(selection.remainingItems.isEmpty())
        assertEquals(listOf("a.txt", "nested/b.txt"), selection.batches.first().requestEntries.map { it.relativePath })
    }

    @Test
    fun leavesLargeFilesOnOriginalPathAndContinuesBatching() {
        val largeSize = FILE_MANAGER_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES + 1L
        val selection = selectSmallFileArchiveBatches(
            items = listOf(
                TestItem("/src/a.txt", "a.txt", 12L),
                TestItem("/src/large.bin", "large.bin", largeSize),
                TestItem("/src/b.txt", "b.txt", 32L),
                TestItem("/src/c.txt", "c.txt", 48L),
            ),
            sourcePath = { it.sourcePath },
            relativePath = { it.relativePath },
            size = { it.size },
        )

        assertEquals(listOf("a.txt", "large.bin"), selection.remainingItems.map { it.relativePath })
        assertEquals(listOf("b.txt", "c.txt"), selection.batches.single().requestEntries.map { it.relativePath })
    }

    @Test
    fun leavesZeroByteFilesOnOriginalPath() {
        val selection = selectSmallFileArchiveBatches(
            items = listOf(
                TestItem("/src/empty.txt", "empty.txt", 0L),
                TestItem("/src/a.txt", "a.txt", 12L),
                TestItem("/src/b.txt", "b.txt", 32L),
            ),
            sourcePath = { it.sourcePath },
            relativePath = { it.relativePath },
            size = { it.size },
        )

        assertEquals(listOf("empty.txt"), selection.remainingItems.map { it.relativePath })
        assertEquals(listOf("a.txt", "b.txt"), selection.batches.single().requestEntries.map { it.relativePath })
    }

    @Test
    fun splitsBatchesByEntryLimit() {
        val items = List(FILE_MANAGER_ARCHIVE_MAX_ENTRIES + 2) { index ->
            TestItem("/src/$index.txt", "$index.txt", 1L)
        }

        val selection = selectSmallFileArchiveBatches(
            items = items,
            sourcePath = { it.sourcePath },
            relativePath = { it.relativePath },
            size = { it.size },
        )

        assertEquals(2, selection.batches.size)
        assertEquals(FILE_MANAGER_ARCHIVE_MAX_ENTRIES, selection.batches.first().items.size)
        assertEquals(2, selection.batches.last().items.size)
        assertTrue(selection.remainingItems.isEmpty())
    }

    private data class TestItem(
        val sourcePath: String,
        val relativePath: String,
        val size: Long,
    )
}
