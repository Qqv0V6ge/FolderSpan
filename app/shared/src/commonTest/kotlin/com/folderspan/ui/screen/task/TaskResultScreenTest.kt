package com.folderspan.ui.screen.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class TaskResultScreenTest {
    @Test
    fun buildTaskResultListItems_assignsDistinctKeysToDuplicatePaths() {
        val items = buildTaskResultListItems(
            listOf(
                "/duplicate" to "第一条",
                "/duplicate" to "第二条",
            )
        )

        assertNotEquals(items[0].stableKey, items[1].stableKey)
    }

    @Test
    fun filterTaskResultListItems_preservesStableKeyAcrossFilters() {
        val items = buildTaskResultListItems(
            listOf(
                "/duplicate" to "成功",
                "/duplicate" to "失败",
            )
        )

        val filtered = filterTaskResultListItems(
            items = items,
            searchText = "duplicate",
            useRegex = false,
            searchRegex = null,
            selectedMessageTypes = setOf("失败"),
        )

        assertEquals(listOf(items[1].stableKey), filtered.map { item -> item.stableKey })
    }

    @Test
    fun filterTaskResultListItems_appliesRegexAndMessageTypeTogether() {
        val items = buildTaskResultListItems(
            listOf(
                "/photos/2026.jpg" to "失败",
                "/photos/readme.txt" to "失败",
                "/photos/2025.jpg" to "成功",
            )
        )

        val filtered = filterTaskResultListItems(
            items = items,
            searchText = "2026\\.jpg$",
            useRegex = true,
            searchRegex = Regex("2026\\.jpg$", RegexOption.IGNORE_CASE),
            selectedMessageTypes = setOf("失败"),
        )

        assertEquals(listOf("/photos/2026.jpg"), filtered.map { item -> item.path })
    }
}
