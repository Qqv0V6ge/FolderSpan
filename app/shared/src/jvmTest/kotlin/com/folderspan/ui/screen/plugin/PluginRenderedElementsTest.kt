package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class PluginRenderedElementsTest {
    @Test
    fun capturesMountedChildrenAcrossWidgetTypesAndSkipsSensitiveContent() = runDesktopComposeUiTest(width = 800, height = 900) {
        val capture = RenderedElementCapture()
        setContent {
            MaterialTheme {
                Column(capture.modifier()) {
                    LazyVerticalGrid(
                        GridCells.Fixed(2),
                        Modifier.height(120.dp).testTag("grid").inspectPublishedWidget("grid"),
                    ) {
                        items(100) { Text("Host item $it", Modifier.height(30.dp)) }
                    }
                    Box(Modifier.inspectPublishedWidget("date")) {
                        DatePicker(rememberDatePickerState())
                        Text("Private host data", Modifier.semantics { isSensitiveData = true })
                    }
                }
            }
        }
        val initial = runOnIdle { capture.read() }
        assertTrue(initial.getValue("grid").any { it.properties["text"] == JsonPrimitive("Host item 0") })
        assertTrue(initial.getValue("grid").none { it.properties["text"] == JsonPrimitive("Host item 60") })
        assertTrue(initial.getValue("date").any { it.type == "Button" })
        assertTrue(initial.getValue("date").none { it.properties["text"] == JsonPrimitive("Private host data") })
        onNodeWithTag("grid").performScrollToIndex(60)
        val scrolled = runOnIdle { capture.read().getValue("grid") }
        assertTrue(scrolled.any { it.properties["text"] == JsonPrimitive("Host item 60") })
        assertTrue(scrolled.none { it.properties["text"] == JsonPrimitive("Host item 0") })
    }
}
