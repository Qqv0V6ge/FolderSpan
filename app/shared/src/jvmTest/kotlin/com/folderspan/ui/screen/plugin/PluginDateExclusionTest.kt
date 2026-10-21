package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import com.folderspan.plugin.validatePluginUiTree
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class PluginDateExclusionTest {
    private class DateReads(private val values: List<JsonElement>) : AbstractList<JsonElement>() {
        var reads = 0
        override val size: Int get() = values.size
        override fun get(index: Int): JsonElement = values[index].also { reads++ }
    }

    private fun millis(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun frame(dates: JsonObject?): PluginUiNode {
        val validated = validatePluginUiTree(buildJsonObject {
            put("type", "DatePicker"); put("key", "date"); put("onStateChange", "state")
            put("showModeToggle", false)
            putJsonArray("yearRange") { add(2026); add(2026) }
            if (dates != null) put("selectableDates", dates)
            putJsonObject("controller") {
                put("kind", "date")
                putJsonObject("initial") {
                    put("selectedDateMillis", JsonNull)
                    put("displayedMonthMillis", millis(2026, 4, 1))
                    put("displayMode", "picker")
                }
                put("commands", JsonArray(emptyList()))
            }
        }, emptySet()).copy(generation = 1)
        return validated
    }

    @Test
    fun exclusionDatesParseOnceAndUpdatedBoundsKeepUtcInclusiveSelection() = runDesktopComposeUiTest {
        val formatter = DatePickerDefaults.dateFormatter()
        val locale = Locale.getDefault()
        fun day(value: Int) = onNodeWithText(requireNotNull(formatter.formatDate(
            millis(2026, 4, value), locale, forContentDescription = true,
        )), substring = true)
        val firstExcluded = millis(2026, 4, 15)
        val days = DateReads(List(3650) { JsonPrimitive(millis(2000, 1, 1) + it * 86_400_000L) } +
            listOf(JsonPrimitive(firstExcluded), JsonPrimitive(firstExcluded)))
        fun dates(min: Int, max: Int, excluded: DateReads) = buildJsonObject {
            put("min", millis(2026, 4, min)); put("max", millis(2026, 4, max))
            put("excluded", JsonArray(excluded))
        }
        val first = frame(dates(10, 20, days))
        days.reads = 0 // Validation/byte accounting is outside the renderer cost under test.
        val current = mutableStateOf(first, referentialEqualityPolicy())
        val events = mutableListOf<PluginNodeEvent>()
        setContent { MaterialTheme { Box(Modifier.requiredSize(600.dp)) {
            PluginUiRenderer(current.value, emptyMap(), { events += it })
        } } }
        waitForIdle()
        runOnIdle {
            assertTrue(days.reads in days.size..days.size + 16,
                "The entire exclusion input must be parsed once, not once per visible date: ${days.reads}")
            println("PLUGIN_DATE_EXCLUSIONS:firstReads=${days.reads}:entries=${days.size}")
        }
        day(9).assertIsNotEnabled()
        day(10).assertIsEnabled()
        day(15).assertIsNotEnabled()
        day(20).assertIsEnabled()
        day(21).assertIsNotEnabled()
        val next = DateReads(listOf(JsonPrimitive(millis(2026, 4, 16)), JsonPrimitive(millis(2026, 4, 16))))
        runOnIdle {
            current.value = frame(dates(11, 19, next))
            next.reads = 0
        }
        day(10).assertIsNotEnabled()
        day(15).assertIsEnabled().performClick()
        day(16).assertIsNotEnabled()
        day(20).assertIsNotEnabled()
        runOnIdle {
            assertTrue(next.reads in next.size..next.size + 16, "New configuration must be parsed once")
            assertTrue(events.any { it.value.jsonObject["state"]?.jsonObject?.get("selectedDateMillis") == JsonPrimitive(firstExcluded) },
                "Selection must retain the exact UTC midnight millis")
            current.value = frame(null)
        }
        day(9).assertIsEnabled()
        day(16).assertIsEnabled()
        day(21).assertIsEnabled()
    }
}
