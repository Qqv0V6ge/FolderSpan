package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.image.ImageFormat
import com.folderspan.image.encodeImage
import com.folderspan.plugin.PluginUiNode
import com.folderspan.plugin.validatePluginUiTree
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import io.github.skeptick.libres.LibresSettings
import strings.AppStrings
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class PluginDateTimePickerTest {
    @Test
    fun singleDateFitsNarrowAndWidePagesAndConfirmsSelectedDateBeyondDefaultYearRange() = runComposeUiTest {
        var width by mutableStateOf(320.dp)
        var dark by mutableStateOf(false)
        val values = mutableListOf<JsonElement>()
        val node = pickerNode("""{"type":"datePicker","label":"日期","value":"2101-01-01"}""")
        setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.size(width, 400.dp).testTag("picker-page")) {
                    PluginDateTimePicker(node, values::add, {})
                }
            }
        }
        onNodeWithText("2101-01-01").assertIsDisplayed()
        assertActionsAndBounds()
        savePickerScreenshot("date-320-light")
        onNodeWithText(AppStrings.ui_confirm).performClick()
        assertEquals(JsonPrimitive("2101-01-01"), values.last())
        onNodeWithTag("plugin-calendar-day-2101-01-07").assertIsDisplayed().performClick()
        onNodeWithText(AppStrings.ui_confirm).performClick()
        assertEquals(JsonPrimitive("2101-01-07"), values.last())
        runOnIdle { width = 600.dp; dark = true }
        assertActionsAndBounds()
        savePickerScreenshot("date-600-dark")
    }

    @Test
    fun rangeRequiresBothDatesAndConfirmsChronologicalIsoValues() = runComposeUiTest {
        val values = mutableListOf<JsonElement>()
        var node by mutableStateOf(pickerNode("""{"type":"dateRangePicker","label":"日期范围","value":{"start":"2026-10-02","end":""}}"""))
        var width by mutableStateOf(320.dp)
        setContent {
            MaterialTheme {
                Surface(Modifier.size(width, 400.dp).testTag("picker-page")) {
                    key(node) { PluginDateTimePicker(node, values::add, {}) }
                }
            }
        }
        onNodeWithText("2026-10-02").assertIsDisplayed()
        onNodeWithText(AppStrings.ui_confirm).assertIsDisplayed().assertIsNotEnabled()
        assertActionsAndBounds()
        savePickerScreenshot("range-320-light")
        onNodeWithTag("plugin-calendar-day-2026-10-07").assertIsDisplayed().performClick()
        onNodeWithText(AppStrings.ui_confirm).assertIsEnabled().performClick()
        assertEquals("2026-10-02", values.last().jsonObject["start"]!!.jsonPrimitive.content)
        assertEquals("2026-10-07", values.last().jsonObject["end"]!!.jsonPrimitive.content)
        runOnIdle {
            width = 600.dp
            node = pickerNode("""{"type":"dateRangePicker","label":"日期范围","value":{"start":"2026-10-02","end":"2026-10-17"}}""")
        }
        assertActionsAndBounds()
        onNodeWithText("2026-10-17").assertIsDisplayed()
        savePickerScreenshot("range-600-light")
        onNodeWithText(AppStrings.ui_confirm).performClick()
        assertEquals("2026-10-17", values.last().jsonObject["end"]!!.jsonPrimitive.content)
    }

    @Test
    fun digitalTimeInputFitsThePageAndRejectsInvalidInput() = runComposeUiTest {
        val values = mutableListOf<JsonElement>()
        var width by mutableStateOf(320.dp)
        var cancelled = 0
        val node = pickerNode("""{"type":"timePicker","label":"时间","value":"00:00"}""")
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.size(width, 400.dp).testTag("picker-page")) {
                    PluginDateTimePicker(node, values::add, { cancelled++ })
                }
            }
        }
        assertActionsAndBounds()
        savePickerScreenshot("time-320-dark")
        onAllNodes(hasSetTextAction())[0].performTextReplacement("23")
        onAllNodes(hasSetTextAction())[1].performTextReplacement("59")
        onNodeWithText(AppStrings.ui_confirm).assertIsEnabled().performClick()
        assertEquals(JsonPrimitive("23:59"), values.last())
        onAllNodes(hasSetTextAction())[0].performTextReplacement("24")
        onNodeWithText(AppStrings.ui_confirm).assertIsNotEnabled()
        onAllNodes(hasSetTextAction())[0].performTextReplacement("12")
        onNodeWithText(AppStrings.ui_confirm).assertIsEnabled()
        runOnIdle { width = 600.dp }
        assertActionsAndBounds()
        savePickerScreenshot("time-600-dark")
        onNodeWithText(AppStrings.ui_cancel).performClick()
        assertEquals(1, cancelled)
        assertEquals(1, values.size)
    }

    @Test
    fun narrowerPagesKeepInputModeAndTheInitialDateRangeUsable() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            runComposeUiTest {
                val values = mutableListOf<JsonElement>()
                val node = pickerNode("""{"type":"dateRangePicker","label":"日期范围","value":{"start":"2026-10-02","end":"2026-10-17"}}""")
                setContent {
                    MaterialTheme {
                        Surface(Modifier.size(288.dp, 400.dp).testTag("picker-page")) {
                            PluginDateTimePicker(node, values::add, {})
                        }
                    }
                }
                onAllNodes(hasSetTextAction()).assertCountEquals(2)
                onAllNodes(hasSetTextAction())[0].assertIsDisplayed()
                onAllNodes(hasSetTextAction())[1].assertIsDisplayed()
                assertActionsAndBounds()
                savePickerScreenshot("range-288-input")
                onNodeWithText(AppStrings.ui_confirm).assertIsEnabled().performClick()
                assertEquals("2026-10-02", values.single().jsonObject["start"]!!.jsonPrimitive.content)
                assertEquals("2026-10-17", values.single().jsonObject["end"]!!.jsonPrimitive.content)
                onAllNodes(hasSetTextAction())[1].performTextReplacement("10012026")
                onNodeWithText(AppStrings.ui_confirm).assertIsNotEnabled()
                onAllNodes(hasSetTextAction())[1].performTextReplacement("10182026")
                onNodeWithText(AppStrings.ui_confirm).assertIsEnabled().performClick()
                assertEquals("2026-10-18", values.last().jsonObject["end"]!!.jsonPrimitive.content)
                onAllNodes(hasSetTextAction())[0].performTextReplacement("10202026")
                onNodeWithText(AppStrings.ui_confirm).assertIsNotEnabled()
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun chineseDarkPickersKeepDateLabelsAndControlsReadableAcrossNarrowWidths() {
        val previousLocale = Locale.getDefault()
        val previousLanguage = LibresSettings.languageCode
        try {
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            LibresSettings.languageCode = "zhHans"
            runComposeUiTest {
                var width by mutableStateOf(320.dp)
                var node by mutableStateOf(pickerNode("""{"type":"datePicker","label":"日期","value":"2026-10-02"}"""))
                val values = mutableListOf<JsonElement>()
                setContent {
                    MaterialTheme(colorScheme = darkColorScheme()) {
                        Surface(Modifier.size(width, 400.dp).testTag("picker-page")) {
                            key(node, width) { PluginDateTimePicker(node, values::add, {}) }
                        }
                    }
                }
                for (size in listOf(320.dp, 400.dp)) {
                    runOnIdle {
                        width = size
                        node = pickerNode("""{"type":"datePicker","label":"日期","value":"2026-10-02"}""")
                    }
                    assertActionsAndBounds()
                    savePickerScreenshot("zh-date-${size.value.toInt()}-dark")
                    onNodeWithTag("plugin-calendar-day-2026-10-06").assertIsDisplayed().performClick()
                    onNodeWithText(AppStrings.ui_confirm).performClick()
                    assertEquals(JsonPrimitive("2026-10-06"), values.last())
                    runOnIdle { node = pickerNode("""{"type":"dateRangePicker","label":"日期范围","value":{"start":"2026-10-02","end":""}}""") }
                    assertActionsAndBounds()
                    savePickerScreenshot("zh-range-${size.value.toInt()}-dark")
                    onNodeWithText(AppStrings.ui_confirm).assertIsNotEnabled()
                    onNodeWithTag("plugin-calendar-day-2026-10-07").assertIsDisplayed().performClick()
                    onNodeWithText(AppStrings.ui_confirm).performClick()
                    assertEquals("2026-10-07", values.last().jsonObject["end"]!!.jsonPrimitive.content)
                    runOnIdle { node = pickerNode("""{"type":"timePicker","label":"时间","value":"00:00"}""") }
                    assertActionsAndBounds()
                    savePickerScreenshot("zh-time-${size.value.toInt()}-dark")
                    onAllNodes(hasSetTextAction())[0].performTextReplacement("23")
                    onAllNodes(hasSetTextAction())[1].performTextReplacement("59")
                    onNodeWithText(AppStrings.ui_confirm).performClick()
                    assertEquals(JsonPrimitive("23:59"), values.last())
                }
                runOnIdle {
                    width = 288.dp
                    node = pickerNode("""{"type":"dateRangePicker","label":"日期范围","value":{"start":"2026-10-02","end":"2026-10-17"}}""")
                }
                onAllNodes(hasSetTextAction()).assertCountEquals(2)
                onAllNodes(hasSetTextAction())[0].assertIsDisplayed()
                onAllNodes(hasSetTextAction())[1].assertIsDisplayed()
                assertActionsAndBounds()
                savePickerScreenshot("zh-range-288-input-dark")
                onNodeWithText(AppStrings.ui_confirm).assertIsEnabled().performClick()
                assertEquals("2026-10-17", values.last().jsonObject["end"]!!.jsonPrimitive.content)
            }
        } finally {
            Locale.setDefault(previousLocale)
            LibresSettings.languageCode = previousLanguage
        }
    }

    @Test
    fun calendarNavigationAndModeControlsNeverCreateWindowPopupsOnHoverOrFocus() = runComposeUiTest {
        val values = mutableListOf<JsonElement>()
        val node = pickerNode("""{"type":"datePicker","label":"日期","value":"2026-10-02"}""")
        setContent {
            MaterialTheme {
                Surface(Modifier.size(400.dp, 600.dp).testTag("picker-page")) {
                    PluginDateTimePicker(node, values::add, {})
                }
            }
        }
        for (description in listOf(AppStrings.plugin_calendar_previous_month, AppStrings.plugin_calendar_next_month, AppStrings.plugin_calendar_input_mode)) {
            onNodeWithContentDescription(description).performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(1200)
            onAllNodes(isPopup()).assertCountEquals(0)
            onNodeWithContentDescription(description).performSemanticsAction(SemanticsActions.RequestFocus)
            mainClock.advanceTimeBy(1200)
            onAllNodes(isPopup()).assertCountEquals(0)
        }
        onNodeWithContentDescription(AppStrings.plugin_calendar_next_month).performClick()
        onNodeWithTag("plugin-calendar-day-2026-11-01").assertIsDisplayed()
        onNodeWithContentDescription(AppStrings.plugin_calendar_select_year).performClick()
        onNodeWithTag("plugin-calendar-years").assertIsDisplayed()
        onNodeWithText("2027", substring = false).performClick()
        onNodeWithTag("plugin-calendar-day-2027-11-01").assertIsDisplayed().performClick()
        onNodeWithContentDescription(AppStrings.plugin_calendar_input_mode).performClick()
        onAllNodes(hasSetTextAction()).assertCountEquals(1)
        onNodeWithContentDescription(AppStrings.plugin_calendar_picker_mode).performClick()
        onNodeWithTag("plugin-calendar-day-2027-11-01").assertIsDisplayed()
        onNodeWithText(AppStrings.ui_confirm).performClick()
        assertEquals(JsonPrimitive("2027-11-01"), values.single())
        assertActionsAndBounds()
    }

    private fun pickerNode(json: String): PluginUiNode = validatePluginUiTree(Json.parseToJsonElement(json), emptySet())

    private fun ComposeUiTest.assertActionsAndBounds() {
        onNodeWithText(AppStrings.ui_cancel).assertIsDisplayed()
        onNodeWithText(AppStrings.ui_confirm).assertIsDisplayed()
        onAllNodes(isDialog()).assertCountEquals(0)
        onAllNodes(isPopup()).assertCountEquals(0)
        val page = onNodeWithTag("picker-page").fetchSemanticsNode().boundsInRoot
        onAllNodes(hasClickAction() or hasSetTextAction()).fetchSemanticsNodes().forEach { node ->
            val bounds = node.boundsInRoot
            if (bounds.height > 0f) {
                assertTrue(bounds.left >= page.left - 1f, "Control left edge ${bounds.left} exceeds page ${page.left}")
                assertTrue(bounds.right <= page.right + 1f, "Control right edge ${bounds.right} exceeds page ${page.right}")
            }
        }
    }

    private fun ComposeUiTest.savePickerScreenshot(name: String) {
        val directory = Path.of("build", "reports", "plugin-pickers")
        Files.createDirectories(directory)
        Files.write(directory.resolve("$name.png"), encodeImage(onNodeWithTag("picker-page").captureToImage(), ImageFormat.Png).getOrThrow().bytes)
    }
}
