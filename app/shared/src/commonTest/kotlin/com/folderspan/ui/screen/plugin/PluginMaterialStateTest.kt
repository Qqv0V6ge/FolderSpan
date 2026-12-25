package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.validatePluginUiTree
import com.folderspan.test.PlatformUiTest
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginMaterialStateTest : PlatformUiTest() {
    @Test
    fun dateAndTimeControllersReportNativeSelectionMonthModeAndTime() =
        runMaterialCases(listOf("DatePicker", "DateRangePicker", "TimePicker", "TimeInput")) {
            component ->
            val january = 1704067200000L
            val february = 1706745600000L
            val time = component.startsWith("Time")
            val range = component == "DateRangePicker"
            val initial =
                if (time) """{"hour":0,"minute":0,"is24Hour":true}"""
                else if (range)
                    """{"selectedStartDateMillis":null,"selectedEndDateMillis":null,"displayedMonthMillis":$january,"displayMode":"picker"}"""
                else
                    """{"selectedDateMillis":null,"displayedMonthMillis":$january,"displayMode":"picker"}"""
            val commands =
                if (time) listOf(command(1, "setTime", """{"hour":9,"minute":30}"""))
                else
                    listOf(
                        if (range)
                            command(
                                1,
                                "setSelection",
                                """{"start":$january,"end":${january + 86400000}}""",
                            )
                        else command(1, "select", """{"millis":$january}"""),
                        command(2, "displayMonth", """{"millis":$february}"""),
                        command(3, "setDisplayMode", """{"value":"input"}"""),
                    )
            verify(
                component,
                if (time) "time" else if (range) "dateRange" else "date",
                initial,
                commands,
            ) { states ->
                val last = states.last()
                if (time) {
                    assertEquals(JsonPrimitive(9), last["hour"])
                    assertEquals(JsonPrimitive(30), last["minute"])
                    assertEquals(JsonPrimitive(true), last["is24Hour"])
                } else {
                    assertEquals(
                        JsonPrimitive(january),
                        last[if (range) "selectedStartDateMillis" else "selectedDateMillis"],
                    )
                    if (range)
                        assertEquals(
                            JsonPrimitive(january + 86400000),
                            last["selectedEndDateMillis"],
                        )
                    assertEquals(JsonPrimitive(february), states[1]["displayedMonthMillis"])
                    // Native input-mode switching returns the calendar to the selected month.
                    assertEquals(JsonPrimitive(january), last["displayedMonthMillis"])
                    assertEquals(JsonPrimitive("input"), last["displayMode"])
                }
            }
        }

    @Test
    fun lazyLayoutsAndAllCarouselsAcknowledgeActualNativeScrollPositions() =
        runMaterialCases(
            listOf(
                "LazyColumn",
                "LazyRow",
                "LazyVerticalGrid",
                "LazyHorizontalGrid",
                "HorizontalMultiBrowseCarousel",
                "HorizontalUncontainedCarousel",
                "HorizontalCenteredHeroCarousel",
            )
        ) { component ->
            val carousel = component.endsWith("Carousel")
            val commands =
                if (carousel)
                    listOf(
                        command(1, "scrollToItem", """{"index":3}"""),
                        command(2, "animateScrollToItem", """{"index":6}"""),
                    )
                else
                    listOf(
                        command(1, "scrollTo", """{"index":30,"offset":0}"""),
                        command(2, "animateScrollTo", """{"index":60,"offset":0}"""),
                    )
            val initial = if (carousel) """{"currentItem":0}""" else """{"index":0,"offset":0}"""
            verify(component, if (carousel) "carousel" else "scroll", initial, commands) { states ->
                assertEquals(
                    JsonPrimitive(if (carousel) 6 else 60),
                    states.last()[if (carousel) "currentItem" else "index"],
                    component,
                )
            }
        }

    @Test
    fun drawerAndSearchVariantsAcknowledgeNativeOpenAndCloseAnimations() =
        runMaterialCases(
            listOf(
                "ModalNavigationDrawer",
                "DismissibleNavigationDrawer",
                "SearchBar",
                "DockedSearchBar",
                "TopSearchBar",
                "ExpandedFullScreenSearchBar",
                "ExpandedFullScreenContainedSearchBar",
                "ExpandedDockedSearchBar",
                "ExpandedDockedSearchBarWithGap",
            )
        ) { component ->
            val drawer = component.endsWith("Drawer")
            verify(
                component,
                if (drawer) "drawer" else "search",
                if (drawer) """{"value":"closed"}""" else """{"expanded":false}""",
                listOf(
                    command(1, if (drawer) "open" else "expand"),
                    command(2, if (drawer) "close" else "collapse"),
                ),
            ) { states ->
                assertEquals(
                    if (drawer) JsonPrimitive("open") else JsonPrimitive(true),
                    states.first()[if (drawer) "value" else "expanded"],
                    component,
                )
                assertEquals(
                    if (drawer) JsonPrimitive("closed") else JsonPrimitive(false),
                    states.last()[if (drawer) "value" else "expanded"],
                    component,
                )
            }
        }

    private fun command(id: Int, method: String, args: String = "null") =
        Json.parseToJsonElement("""{"id":$id,"method":"$method","args":$args}""")

    private fun verify(
        component: String,
        kind: String,
        initial: String,
        commands: List<JsonElement>,
        check: (List<JsonObject>) -> Unit,
    ) = runComposeUiTest {
        fun text(value: String) = buildJsonObject {
            put("type", "Text")
            put("text", value)
        }
        val source = buildJsonObject {
            put("type", component)
            put("key", "controller")
            put("onStateChange", "state")
            putJsonObject("controller") {
                put("kind", kind)
                put("initial", Json.parseToJsonElement(initial))
                put("commands", JsonArray(commands))
            }
            when (kind) {
                "scroll",
                "carousel" -> {
                    if (kind == "carousel") put("itemWidth", 180)
                    if (component == "LazyVerticalGrid") put("columns", 2)
                    if (component == "LazyHorizontalGrid") put("rows", 2)
                    putJsonArray("children") {
                        repeat(if (kind == "carousel") 15 else 100) { index ->
                            add(
                                buildJsonObject {
                                    put("type", "Text")
                                    put("key", "item-$index")
                                    put("text", "Item $index")
                                    putJsonArray("modifier") {
                                        add(
                                            buildJsonObject {
                                                put("op", "size")
                                                put("value", if (kind == "carousel") 180 else 48)
                                            }
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
                "drawer" ->
                    putJsonObject("slots") {
                        put("content", text("Page"))
                        putJsonObject("drawerContent") {
                            put(
                                "type",
                                if (component.startsWith("Modal")) "ModalDrawerSheet"
                                else "DismissibleDrawerSheet",
                            )
                            putJsonObject("slots") { put("content", text("Drawer")) }
                        }
                    }
                "search" -> {
                    put("query", "")
                    put("onQueryChange", "query")
                    put("onSearch", "search")
                    putJsonObject("slots") { put("content", text("Suggestion")) }
                }
            }
        }
        val tree = validatePluginUiTree(source, emptySet()).copy(generation = 1)
        val events = mutableListOf<PluginNodeEvent>()
        setContent {
            MaterialTheme {
                Box(Modifier.size(480.dp, 600.dp)) {
                    PluginUiRenderer(tree, emptyMap(), events::add)
                }
            }
        }
        waitUntil(timeoutMillis = 8000) {
            events.count { it.value.jsonObject["commandId"] != null } == commands.size
        }
        runOnIdle {
            val responses =
                events
                    .filter { it.value.jsonObject["commandId"] != null }
                    .sortedBy { it.value.jsonObject.getValue("commandId").jsonPrimitive.int }
            assertEquals(commands.size, responses.size, component)
            responses.forEach {
                assertNull(it.value.jsonObject["error"], "$component: ${it.value}")
            }
            check(responses.map { it.value.jsonObject.getValue("state").jsonObject })
        }
    }
}
