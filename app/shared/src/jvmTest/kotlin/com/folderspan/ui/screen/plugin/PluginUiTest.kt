package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.ui.components.pagestate.*
import com.folderspan.utils.WindowSizeClass
import kotlinx.serialization.json.*
import strings.AppStrings
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PluginUiTest {
    @Test
    fun rendersControlsAndKeepsInputLocalUntilAuthoritativeRender() = runComposeUiTest {
        fun tree(value: String) = validatePluginUiTree(Json.parseToJsonElement("""{"type":"column","children":[
            {"type":"text","text":"Hello"},
            {"type":"textField","key":"input","label":"Name","value":"$value","onChange":"change"},
            {"type":"button","text":"Click","onClick":"click"},
            {"type":"switch","label":"Toggle","checked":false,"onToggle":"toggle"}
        ]}"""), emptySet())
        var current by mutableStateOf(tree(""))
        val events = mutableListOf<Pair<String, JsonElement>>()
        setContent { MaterialTheme { Box(Modifier.size(480.dp, 700.dp)) { PluginUiRenderer(current, emptyMap(), { id, value -> events += id to value }) } } }
        onNodeWithText("Hello").assertIsDisplayed()
        onNodeWithText("Click").performClick()
        assertEquals("click", events.last().first)
        onNodeWithText("Name").performTextInput("Ada")
        onNodeWithText("Ada").assertIsDisplayed()
        assertEquals("change" to JsonPrimitive("Ada"), events.last())
        runOnIdle { current = tree("Server") }
        onNodeWithText("Server").assertIsDisplayed()
        runOnIdle { assertFails { validatePluginUiTree(Json.parseToJsonElement("""{"type":"webview"}"""), emptySet()) } }
        onNodeWithText("Hello").assertIsDisplayed()
    }

    @Test
    fun pageStatesExposeCrashRetryAndDisabledHint() = runComposeUiTest {
        var state: PageViewState by mutableStateOf(PageViewState.Loading)
        var retries = 0
        setContent { MaterialTheme { PluginPageContent("Plugin", state, null, emptyMap(), remember { SnackbarHostState() }, {}, { retries++ }, { _, _ -> }) } }
        onNodeWithTag(PageStateTestTags.Loading).assertIsDisplayed()
        runOnIdle { state = PageViewState.Error(PageErrorState(PageErrorType.General, "Execution timed out")) }
        onNodeWithTag(PageStateTestTags.Error).assertIsDisplayed()
        onNodeWithText(AppStrings.plugin_reload).performClick()
        assertEquals(1, retries)
        runOnIdle { state = PageViewState.Empty(AppStrings.plugin_disabled) }
        onNodeWithText(AppStrings.plugin_disabled).assertIsDisplayed()
    }

    @Test
    fun managementUsesCompactNavigationAndTwoPanesAtAllWiderSizes() {
        WindowSizeClass.entries.forEach { assertEquals(it != WindowSizeClass.Compact, pluginUsesTwoPanes(it)) }
    }
}
