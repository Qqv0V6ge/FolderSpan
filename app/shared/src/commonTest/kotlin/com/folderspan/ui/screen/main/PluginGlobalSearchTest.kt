package com.folderspan.ui.screen.main

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

class PluginGlobalSearchTest {
    @Test
    fun parsesBoundedProviderItemsAndFallsBackToUsefulLabels() {
        val result = parsePluginGlobalSearchItems(
            pluginId = "com.example.search",
            providerId = "documents",
            value = Json.parseToJsonElement(
                """{"items":[{"title":"First","description":"A"},{"name":"Second"},{"path":"/third"},{"token":"hidden"}]}"""
            ),
        )

        assertEquals(3, result.size)
        assertEquals("First", result[0].title)
        assertEquals("A", result[0].subtitle)
        assertEquals("Second", result[1].title)
        assertEquals("/third", result[2].title)
        assertEquals("com.example.search", result[2].pluginId)
    }

    @Test
    fun ignoresNonObjectItemsAndCapsResults() {
        val items = (0 until 80).joinToString(",") { "{\"title\":\"$it\"}" }
        val result = parsePluginGlobalSearchItems(
            pluginId = "p",
            providerId = "s",
            value = Json.parseToJsonElement("[{\"title\":\"ok\"},null,$items]"),
        )

        assertEquals(64, result.size)
        assertEquals("ok", result.first().title)
    }

    @Test
    fun preservesOnlyTheBoundedNextCursor() {
        val page = parsePluginGlobalSearchPage(
            pluginId = "p",
            providerId = "s",
            value = Json.parseToJsonElement("""{"items":[{"title":"one"}],"nextCursor":"page-2"}"""),
        )
        assertEquals("page-2", page.nextCursor)
        assertEquals("one", page.items.single().title)
    }

    @Test
    fun rejectsOversizedOrControlCursor() {
        val oversized = "x".repeat(257)
        val page = parsePluginGlobalSearchPage(
            pluginId = "p",
            providerId = "s",
            value = Json.parseToJsonElement("""{"items":[],"nextCursor":"$oversized"}"""),
        )
        assertEquals(null, page.nextCursor)
    }
}
