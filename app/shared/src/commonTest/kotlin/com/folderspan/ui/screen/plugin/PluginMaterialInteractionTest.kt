package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginMaterialInteractionTest : PlatformUiTest() {
    @Test
    fun everyTabRowAndTabVariantKeepsNativeSelectionAndDisabledBehavior() =
        runMaterialCases(
            listOf(
                "PrimaryTabRow",
                "SecondaryTabRow",
                "PrimaryScrollableTabRow",
                "SecondaryScrollableTabRow",
            )
        ) { row ->
            runMaterialCases(listOf("Tab", "LeadingIconTab")) { tab ->
                runComposeUiTest {
                    val selected = mutableStateOf(0)
                    fun tree() =
                        validatePluginUiTree(
                                buildJsonObject {
                                    put("type", row)
                                    put("selectedTabIndex", selected.value)
                                    putJsonArray("children") {
                                        repeat(3) { index ->
                                            add(
                                                buildJsonObject {
                                                    put("type", tab)
                                                    put("key", "tab-$index")
                                                    put("selected", selected.value == index)
                                                    put("enabled", index != 2)
                                                    put("onClick", "choose-$index")
                                                    putJsonArray("modifier") {
                                                        add(
                                                            buildJsonObject {
                                                                put("op", "semantics")
                                                                putJsonObject("value") {
                                                                    put("testTag", "tab-$index")
                                                                }
                                                            }
                                                        )
                                                    }
                                                    putJsonObject("slots") {
                                                        putJsonObject("text") {
                                                            put("type", "Text")
                                                            put("text", "Tab $index")
                                                        }
                                                        if (tab == "LeadingIconTab")
                                                            putJsonObject("icon") {
                                                                put("type", "Text")
                                                                put("text", "Icon")
                                                            }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                },
                                emptySet(),
                            )
                            .copy(generation = 1)
                    val events = mutableListOf<PluginNodeEvent>()
                    setContent {
                        MaterialTheme {
                            Box(Modifier.size(600.dp, 400.dp)) {
                                PluginUiRenderer(tree(), emptyMap(), events::add)
                            }
                        }
                    }
                    onNodeWithTag("tab-0").assertIsSelected()
                    onNodeWithTag("tab-1").assertIsNotSelected().performClick()
                    assertEquals("choose-1", events.single().handlerId, "$row/$tab")
                    assertEquals(JsonNull, events.single().value)
                    runOnIdle { selected.value = 1 }
                    onNodeWithTag("tab-0").assertIsNotSelected()
                    onNodeWithTag("tab-1").assertIsSelected()
                    onNodeWithTag("tab-2").assertIsNotEnabled().performClick()
                    assertEquals(1, events.size, "$row/$tab disabled tab")
                }
            }
        }

    @Test
    fun everyNavigationItemKeepsNativeSelectionAndDisabledBehavior() =
        runMaterialCases(
            listOf(
                "NavigationBar" to "NavigationBarItem",
                "ShortNavigationBar" to "ShortNavigationBarItem",
                "NavigationRail" to "NavigationRailItem",
                "WideNavigationRail" to "WideNavigationRailItem",
                "Column" to "NavigationDrawerItem",
            )
        ) { (parent, child) ->
            runComposeUiTest {
                fun tree() =
                    validatePluginUiTree(
                            buildJsonObject {
                                put("type", parent)
                                putJsonArray("children") {
                                    repeat(2) { index ->
                                        add(
                                            buildJsonObject {
                                                put("type", child)
                                                put("key", "item-$index")
                                                put("selected", index == 0)
                                                if (child != "NavigationDrawerItem")
                                                    put("enabled", index == 0)
                                                put("onClick", "choose-$index")
                                                putJsonArray("modifier") {
                                                    add(
                                                        buildJsonObject {
                                                            put("op", "semantics")
                                                            putJsonObject("value") {
                                                                put("testTag", "item-$index")
                                                            }
                                                        }
                                                    )
                                                }
                                                putJsonObject("slots") {
                                                    putJsonObject("label") {
                                                        put("type", "Text")
                                                        put("text", "Item $index")
                                                    }
                                                    putJsonObject("icon") {
                                                        put("type", "Text")
                                                        put("text", "Icon")
                                                    }
                                                }
                                            }
                                        )
                                    }
                                }
                            },
                            emptySet(),
                        )
                        .copy(generation = 1)
                val events = mutableListOf<PluginNodeEvent>()
                setContent {
                    MaterialTheme {
                        Box(Modifier.size(600.dp, 600.dp)) {
                            PluginUiRenderer(tree(), emptyMap(), events::add)
                        }
                    }
                }
                onNodeWithTag("item-0").assertIsSelected().performClick()
                assertEquals("choose-0", events.single().handlerId, child)
                if (child != "NavigationDrawerItem") {
                    onNodeWithTag("item-1")
                        .assertIsNotEnabled()
                        .assertIsNotSelected()
                        .performClick()
                    assertEquals(1, events.size, "$child disabled item")
                } else {
                    onNodeWithTag("item-1").assertIsNotSelected().performClick()
                    assertEquals("choose-1", events.last().handlerId)
                }
            }
        }
}
