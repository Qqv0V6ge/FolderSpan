package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import com.folderspan.plugin.validatePluginUiTree
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class)
class PluginDateConfigurationTest {
    private fun millis(year: Int, month: Int = 1, day: Int = 1): Long =
        LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun selection(type: String, id: Int, year: Int?): JsonObject = buildJsonObject {
        put("id", id)
        put("method", if (type == "DatePicker") "select" else "setSelection")
        putJsonObject("args") {
            if (type == "DatePicker") put("millis", year?.let { JsonPrimitive(millis(it)) } ?: JsonNull)
            else {
                put("start", year?.let { JsonPrimitive(millis(it)) } ?: JsonNull)
                put("end", year?.let { JsonPrimitive(millis(it, 1, 2)) } ?: JsonNull)
            }
        }
    }

    private fun command(id: Int, method: String, args: JsonObject) = buildJsonObject {
        put("id", id); put("method", method); put("args", args)
    }

    private fun frame(type: String, years: IntRange, vararg commands: JsonObject): PluginUiNode =
        validatePluginUiTree(buildJsonObject {
            put("type", type); put("key", "picker"); put("onStateChange", "state")
            putJsonArray("yearRange") { add(years.first); add(years.last) }
            put("showModeToggle", false)
            putJsonObject("controller") {
                put("kind", if (type == "DatePicker") "date" else "dateRange")
                putJsonObject("initial") {
                    if (type == "DatePicker") put("selectedDateMillis", JsonNull)
                    else { put("selectedStartDateMillis", JsonNull); put("selectedEndDateMillis", JsonNull) }
                    put("displayedMonthMillis", millis(years.first)); put("displayMode", "picker")
                }
                put("commands", JsonArray(commands.toList()))
            }
        }, emptySet())

    private fun checkDynamicRange(type: String) = runDesktopComposeUiTest {
        var node by mutableStateOf(frame(type, 2020..2021,
            selection(type, 1, 2021),
            command(2, "setDisplayMode", buildJsonObject { put("value", "input") }),
            command(3, "displayMonth", buildJsonObject { put("millis", millis(2021, 8)) }),
        ))
        val events = mutableListOf<PluginNodeEvent>()
        val selected = if (type == "DatePicker") "selectedDateMillis" else "selectedStartDateMillis"
        fun state(id: Int): JsonObject {
            val ack = events.single { (it.value as? JsonObject)?.get("commandId") == JsonPrimitive(id) }.value.jsonObject
            assertFalse("error" in ack, ack.toString())
            return ack.getValue("state").jsonObject
        }
        setContent { MaterialTheme { Box(Modifier.size(600.dp)) { PluginUiRenderer(node, emptyMap(), { events += it }) } } }
        runOnIdle {
            assertEquals(JsonPrimitive(millis(2021)), state(3)[selected])
            node = frame(type, 2020..2022,
                command(4, "displayMonth", buildJsonObject { put("millis", millis(2021, 8)) }))
        }
        runOnIdle {
            val retained = state(4)
            assertEquals(JsonPrimitive(millis(2021)), retained[selected])
            assertEquals(JsonPrimitive(millis(2021, 8)), retained["displayedMonthMillis"])
            assertEquals(JsonPrimitive("input"), retained["displayMode"])
            node = frame(type, 2020..2022, selection(type, 5, 2022))
        }
        runOnIdle {
            assertEquals(JsonPrimitive(millis(2022)), state(5)[selected])
            node = frame(type, 2023..2024, selection(type, 6, null))
        }
        runOnIdle {
            val narrowed = state(6)
            assertEquals(JsonNull, narrowed[selected])
            assertEquals(JsonPrimitive(millis(2023, 8)), narrowed["displayedMonthMillis"])
            assertEquals(JsonPrimitive("input"), narrowed["displayMode"])
        }
    }

    @Test fun datePickerRangeUpdatesRetainLiveStateAndEnableNewYears() = checkDynamicRange("DatePicker")
    @Test fun dateRangePickerRangeUpdatesRetainLiveStateAndEnableNewYears() = checkDynamicRange("DateRangePicker")
}
