package com.folderspan.ui.screen.file

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileEditorScreenTest {
    @Test
    fun modeSwitcherIsHiddenForHexOnlyPageUntilTextIsForced() {
        assertFalse(
            shouldShowFileEditorModeSwitcher(
                supportsTextMode = false,
                isTextModeForced = false,
            )
        )
        assertTrue(
            shouldShowFileEditorModeSwitcher(
                supportsTextMode = false,
                isTextModeForced = true,
            )
        )
    }

    @Test
    fun pageNavigationIsHiddenForSinglePage() {
        assertFalse(shouldShowFileEditorPageNavigation(1L))
        assertTrue(shouldShowFileEditorPageNavigation(2L))
    }

    @Test
    fun currentPageTextSearchIsCaseInsensitive() {
        assertEquals(
            listOf(EditorSearchMatch(start = 0, length = 4), EditorSearchMatch(start = 5, length = 4)),
            findTextMatches("Test test", "test"),
        )
    }

    @Test
    fun explicitHexSearchQueryFindsByteOffsets() {
        val query = "0xFF0A".toSearchBytes()

        assertContentEquals(byteArrayOf(0xFF.toByte(), 0x0A), query)
        assertEquals(
            listOf(EditorSearchMatch(start = 1, length = 2)),
            findByteMatches(byteArrayOf(0, 0xFF.toByte(), 0x0A, 1), query),
        )
    }
}
