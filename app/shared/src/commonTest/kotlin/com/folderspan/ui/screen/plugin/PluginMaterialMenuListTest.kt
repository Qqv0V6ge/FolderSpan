package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginMaterialMenuListTest : PlatformUiTest() {
    @Test
    fun interactiveListsExposeNativeSelectionDisabledAndLongClickSemantics() = runComposeUiTest {
        val tree =
            validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{"type":"Column","children":[
            {"type":"ListItem","key":"click","onClick":"click","onLongClick":"long","onLongClickLabel":"Details","slots":{"headlineContent":{"type":"Text","text":"Clickable"}}},
            {"type":"ListItem","key":"selected","selected":true,"onClick":"select","slots":{"headlineContent":{"type":"Text","text":"Selected"}}},
            {"type":"ListItem","key":"checked","checked":false,"onCheckedChange":"check","slots":{"headlineContent":{"type":"Text","text":"Checked"}}},
            {"type":"ListItem","key":"disabled","enabled":false,"checked":true,"onCheckedChange":"disabled","slots":{"headlineContent":{"type":"Text","text":"Disabled"}}}
        ]}"""
                    ),
                    emptySet(),
                )
                .copy(generation = 1)
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 600.dp)) {
                    PluginUiRenderer(tree, emptyMap(), events::add)
                }
            }
        }
        onNodeWithText("Clickable").performClick()
        onNodeWithText("Clickable").performTouchInput { longClick() }
        onNodeWithText("Selected").assertIsSelected().performClick()
        onNodeWithText("Checked").assertIsOff().performClick()
        onNodeWithText("Disabled").assertIsOn().assertIsNotEnabled().performClick()
        runOnIdle {
            assertEquals(listOf("click", "long", "select", "check"), events.map { it.handlerId })
            assertEquals(JsonPrimitive(true), events.last().value)
        }
    }

    @Test
    fun connectedButtonsAllocateNativeRowWeightsAtTheAvailableWidth() = runComposeUiTest {
        val tree =
            validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{"type":"ButtonGroup","connected":true,"modifier":[{"op":"fillMaxWidth","fraction":1}],"children":[
            {"type":"ButtonGroupItem","label":"One","checked":false,"onCheckedChange":"one","weight":1,"modifier":[{"op":"semantics","value":{"testTag":"one"}}]},
            {"type":"ButtonGroupItem","label":"Two","checked":false,"onCheckedChange":"two","weight":2,"modifier":[{"op":"semantics","value":{"testTag":"two"}}]}
        ]}"""
                    ),
                    emptySet(),
                )
                .copy(generation = 1)
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 120.dp)) { PluginUiRenderer(tree, emptyMap(), {}) }
            }
        }
        val first = onNodeWithTag("one").fetchSemanticsNode().boundsInRoot.width
        val second = onNodeWithTag("two").fetchSemanticsNode().boundsInRoot.width
        assertTrue(
            kotlin.math.abs(first * 2 - second) <= 1,
            "Weights must allocate the native available width: $first / $second",
        )
    }

    @Test
    fun groupedMenusKeepNativeCheckedSelectedSupportingAndDisabledBehavior() = runComposeUiTest {
        val tree =
            validatePluginUiTree(
                    Json.parseToJsonElement(
                        """{"type":"DropdownMenu","key":"menu","expanded":true,"onDismissRequest":"dismiss","slots":{"anchor":{"type":"Button","onClick":"open","slots":{"content":{"type":"Text","text":"Open"}}}},"children":[
            {"type":"DropdownMenuGroup","children":[
                {"type":"DropdownMenuLabel","slots":{"content":{"type":"Text","text":"Group label"}}},
                {"type":"DropdownMenuItem","key":"selected","selected":true,"onClick":"select","slots":{"text":{"type":"Text","text":"Selected"},"supportingText":{"type":"Text","text":"Supporting"}}},
                {"type":"DropdownMenuItem","key":"checked","checked":false,"onCheckedChange":"check","slots":{"text":{"type":"Text","text":"Checked"}}}
            ]},
            {"type":"DropdownMenuGroup","vibrant":true,"children":[
                {"type":"DropdownMenuItem","key":"disabled","enabled":false,"onClick":"disabled","slots":{"text":{"type":"Text","text":"Disabled"}}}
            ]}
        ]}"""
                    ),
                    emptySet(),
                )
                .copy(generation = 1)
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 600.dp)) {
                    PluginUiRenderer(tree, emptyMap(), events::add)
                }
            }
        }
        onNodeWithText("Group label").assertIsDisplayed()
        onNodeWithText("Supporting", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText("Selected").assertIsSelected().performClick()
        onNodeWithText("Checked").assertIsNotSelected().performClick()
        onNodeWithText("Disabled").assertIsNotEnabled().performClick()
        runOnIdle {
            assertEquals(listOf("select", "check"), events.map { it.handlerId })
            assertEquals(JsonPrimitive(true), events.last().value)
        }
    }
}
