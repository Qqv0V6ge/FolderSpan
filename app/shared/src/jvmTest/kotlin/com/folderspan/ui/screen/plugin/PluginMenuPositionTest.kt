package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import com.folderspan.plugin.validatePluginUiTree
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginMenuPositionTest {
    private class Comparisons { var count = 0 }

    private class CountedProperties(
        private val backing: Map<String, JsonElement>,
        private val comparisons: Comparisons,
    ) : Map<String, JsonElement> by backing {
        override fun equals(other: Any?): Boolean {
            comparisons.count++
            return backing == other
        }
        override fun hashCode(): Int = backing.hashCode()
    }

    @Test
    fun mixedMenuItemsAndGroupsUseLinearPositionWorkAndKeepLatestActions() {
        for (groups in listOf(false, true)) runDesktopComposeUiTest {
            val count = 64
            val comparisons = Comparisons()
            fun text(key: String, value: String) = buildJsonObject {
                put("type", "Text"); put("key", key); put("text", value)
            }
            fun item(index: Int) = buildJsonObject {
                put("type", "DropdownMenuItem"); put("key", "item-$index")
                put("onClick", "click-$index")
                putJsonObject("slots") { put("text", text("text-$index", "Item $index")) }
            }
            fun header() = buildJsonObject {
                put("type", "DropdownMenuLabel"); put("key", "header")
                putJsonObject("slots") { put("content", text("header-text", "Header")) }
            }
            val root = validatePluginUiTree(buildJsonObject {
                put("type", "DropdownMenu"); put("key", "menu")
                put("expanded", true); put("onDismissRequest", "dismiss")
                putJsonObject("slots") { put("anchor", text("anchor", "Open")) }
                putJsonArray("children") {
                    if (groups) {
                        add(header())
                        repeat(count) { index ->
                            if (index > 0 && index % 8 == 0) add(buildJsonObject {
                                put("type", "HorizontalDivider"); put("key", "divider-$index")
                            })
                            add(buildJsonObject {
                                put("type", "DropdownMenuGroup"); put("key", "group-$index")
                                putJsonArray("children") { add(item(index)) }
                            })
                        }
                    } else add(buildJsonObject {
                        put("type", "DropdownMenuGroup"); put("key", "group")
                        putJsonArray("children") {
                            add(header())
                            repeat(count) { index ->
                                if (index > 0 && index % 8 == 0) add(buildJsonObject {
                                    put("type", "HorizontalDivider"); put("key", "divider-$index")
                                })
                                add(item(index))
                            }
                        }
                    })
                }
            }, emptySet()).copy(generation = 1)
            fun counted(node: PluginUiNode) = node.copy(
                properties = JsonObject(CountedProperties(node.properties.toMap(), comparisons)),
            )
            val watched = root.copy(children = root.children.map { group ->
                if (groups && group.type == "DropdownMenuGroup") counted(group)
                else if (group.type == "DropdownMenuGroup") group.copy(children = group.children.map {
                    if (it.type == "DropdownMenuItem") counted(it) else it
                }) else group
            })
            val frame = mutableStateOf(watched, referentialEqualityPolicy())
            val events = mutableListOf<String>()
            setContent { MaterialTheme { Box(Modifier.requiredSize(480.dp, 600.dp)) {
                PluginUiRenderer(frame.value, emptyMap(), { events += it.handlerId })
            } } }
            waitForIdle()
            runOnIdle {
                assertTrue(comparisons.count <= count * 12,
                    "Position work must stay linear for groups=$groups: ${comparisons.count}")
                println("PLUGIN_MENU_POSITION:groups=$groups:initialComparisons=${comparisons.count}")
            }
            onNodeWithText("Header").assertIsDisplayed()
            onNodeWithText("Item 0").performClick()
            runOnIdle {
                val group = frame.value.children.first { it.type == "DropdownMenuGroup" }
                val changed = group.copy(children = group.children.map { child ->
                    if (child.text("key") == "item-0") child.copy(properties = JsonObject(
                        CountedProperties(child.properties.toMap() + ("onClick" to JsonPrimitive("latest")), comparisons),
                    )) else child
                })
                comparisons.count = 0
                frame.value = frame.value.copy(children = frame.value.children.map {
                    if (it === group) changed else it
                })
            }
            waitForIdle()
            runOnIdle {
                assertTrue(comparisons.count <= count * 12,
                    "Updating one item must not restore quadratic position work: ${comparisons.count}")
                println("PLUGIN_MENU_POSITION:groups=$groups:updatedComparisons=${comparisons.count}")
            }
            onNodeWithText("Item 0").performClick()
            runOnIdle { assertEquals(listOf("click-0", "latest"), events) }
        }
    }
}
