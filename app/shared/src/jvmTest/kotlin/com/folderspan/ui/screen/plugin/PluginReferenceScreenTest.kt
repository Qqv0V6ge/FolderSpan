package com.folderspan.ui.screen.plugin

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.PluginReferenceEntry
import java.nio.file.Files
import java.nio.file.Path
import strings.AppStrings
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginReferenceScreenTest {
    @Test
    fun realCatalogSearchAndDetailWorkInCompactAndWideWindows() {
        for (width in listOf(360, 1000)) runDesktopComposeUiTest(width = width, height = 800) {
            val controller = PluginReferenceController()
            var query by mutableStateOf("")
            var page by mutableIntStateOf(0)
            var selected by mutableStateOf<PluginReferenceEntry?>(null)
            setContent {
                val state by controller.state.collectAsState()
                LaunchedEffect(query, page) { controller.loadPage(query, page) }
                LaunchedEffect(selected) { controller.loadDetail(selected) }
                MaterialTheme {
                    PluginReferenceContent(state, query, page, selected,
                        onQuery = { query = it; page = 0; selected = null },
                        onPage = { page = it; selected = null }, onSelect = { selected = it },
                        onBack = {}, onRetry = {})
                }
            }
            waitUntil(timeoutMillis = 10_000) { !controller.state.value.loading }
            assertEquals(24, controller.state.value.entries.size)
            assertTrue(controller.state.value.hasMore)
            onNodeWithText(AppStrings.plugin_reference_search).performTextInput("getSegment")
            waitUntil(timeoutMillis = 10_000) {
                !controller.state.value.loading && controller.state.value.entries.any { it.name == "getSegment" }
            }
            onAllNodes(hasText("getSegment") and !hasSetTextAction()).onFirst().assertIsDisplayed().performClick()
            assertNotNull(selected)
            waitUntil(timeoutMillis = 10_000) { controller.state.value.detail != null || controller.state.value.detailError != null }
            assertNull(controller.state.value.detailError)
            val detail = assertNotNull(controller.state.value.detail)
            assertEquals("getSegment", detail.entry.name)
            assertTrue(detail.codeParts.isNotEmpty())
            onNodeWithText(AppStrings.plugin_reference_runtime_note, substring = true).assertIsDisplayed()
            if (width == 360) {
                onNodeWithText(AppStrings.plugin_reference_search).assertDoesNotExist()
                onNodeWithContentDescription(AppStrings.plugin_back).performClick()
                onNodeWithText(AppStrings.plugin_reference_search).assertIsDisplayed()
                assertNull(selected)
            } else {
                onNodeWithText(AppStrings.plugin_reference_search).assertIsDisplayed()
            }
            val output = Path.of("build/reports/plugin-reference")
            Files.createDirectories(output)
            Files.write(output.resolve("reference-$width.png"),
                encodeImage(onRoot().captureToImage(), ImageFormat.Png).getOrThrow().bytes)
        }
    }
}
