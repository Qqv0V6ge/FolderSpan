package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DateRangePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import strings.AppStrings
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class PluginCalendarTest {
    @Test
    fun februaryUsesTheLeapYearRulesAndEveryDateFitsSevenColumnsAt320Dp() = runComposeUiTest {
        var state by mutableStateOf(single("2028-02-01"))
        setContent { MaterialTheme { Box(Modifier.size(320.dp, 360.dp)) { PluginCalendar(state) } } }
        for (day in 1..29) onNodeWithTag("plugin-calendar-day-2028-02-${day.toString().padStart(2, '0')}").assertIsDisplayed()
        onNodeWithTag("plugin-calendar-day-2028-02-30").assertDoesNotExist()
        onNodeWithTag("plugin-calendar-day-2028-02-29").performClick()
        assertEquals(millis("2028-02-29"), state.selectedDateMillis)
        runOnIdle { state = single("2027-02-01") }
        for (day in 1..28) onNodeWithTag("plugin-calendar-day-2027-02-${day.toString().padStart(2, '0')}").assertIsDisplayed()
        onNodeWithTag("plugin-calendar-day-2027-02-29").assertDoesNotExist()
        onNodeWithTag("plugin-calendar-day-2027-02-28").performClick()
        assertEquals(millis("2027-02-28"), state.selectedDateMillis)
    }

    @Test
    fun monthNavigationStopsAtTheSupportedYearBoundariesAndYearSelectionCanJumpAcrossTheFullRange() = runComposeUiTest {
        var state by mutableStateOf(single("9999-12-01"))
        setContent { MaterialTheme { Box(Modifier.size(320.dp, 360.dp)) { PluginCalendar(state) } } }
        onNodeWithContentDescription(AppStrings.plugin_calendar_next_month).assertIsNotEnabled().performTouchInput { click() }
        waitForIdle()
        assertEquals(millis("9999-12-01"), state.displayedMonthMillis)
        onNodeWithContentDescription(AppStrings.plugin_calendar_select_year).performClick()
        onNodeWithTag("plugin-calendar-years").performScrollToIndex(0)
        onNodeWithText("1").assertIsDisplayed().performClick()
        assertEquals(millis("0001-12-01"), state.displayedMonthMillis)
        onNodeWithContentDescription(AppStrings.plugin_calendar_select_year).performClick()
        onNodeWithTag("plugin-calendar-years").performScrollToIndex(9998)
        onNodeWithText("9999").assertIsDisplayed().performClick()
        assertEquals(millis("9999-12-01"), state.displayedMonthMillis)
        runOnIdle { state = single("0001-01-01") }
        onNodeWithContentDescription(AppStrings.plugin_calendar_previous_month).assertIsNotEnabled().performTouchInput { click() }
        waitForIdle()
        assertEquals(millis("0001-01-01"), state.displayedMonthMillis)
        onNodeWithContentDescription(AppStrings.plugin_calendar_next_month).assertIsEnabled().performClick()
        assertEquals(millis("0001-02-01"), state.displayedMonthMillis)
    }

    @Test
    fun rangeSelectionCrossesMonthsAndAnEarlierSecondDateStartsANewRange() = runComposeUiTest {
        val state = DateRangePickerState(Locale.US, initialDisplayedMonthMillis = millis("2028-01-01"), yearRange = 1..9999)
        setContent { MaterialTheme { Box(Modifier.size(320.dp, 360.dp)) { PluginRangeCalendar(state) } } }
        onNodeWithTag("plugin-calendar-day-2028-01-31").performClick()
        assertEquals(millis("2028-01-31"), state.selectedStartDateMillis)
        assertNull(state.selectedEndDateMillis)
        onNodeWithContentDescription(AppStrings.plugin_calendar_next_month).performClick()
        onNodeWithTag("plugin-calendar-day-2028-02-02").performClick()
        assertEquals(millis("2028-01-31"), state.selectedStartDateMillis)
        assertEquals(millis("2028-02-02"), state.selectedEndDateMillis)
        onNodeWithTag("plugin-calendar-day-2028-02-20").performClick()
        assertEquals(millis("2028-02-20"), state.selectedStartDateMillis)
        assertNull(state.selectedEndDateMillis)
        onNodeWithTag("plugin-calendar-day-2028-02-10").performClick()
        assertEquals(millis("2028-02-10"), state.selectedStartDateMillis)
        assertNull(state.selectedEndDateMillis)
        onNodeWithTag("plugin-calendar-day-2028-02-29").performClick()
        assertEquals(millis("2028-02-29"), state.selectedEndDateMillis)
    }

    @Test
    fun unselectableDatesAndYearsCannotChangeTheSelection() = runComposeUiTest {
        val selectable = object : SelectableDates {
            override fun isSelectableYear(year: Int) = year == 2028
            override fun isSelectableDate(utcTimeMillis: Long) = date(utcTimeMillis).day % 2 == 0
        }
        val state = DatePickerState(Locale.US, initialDisplayedMonthMillis = millis("2028-02-01"),
            yearRange = 1..9999, selectableDates = selectable)
        setContent { MaterialTheme { Box(Modifier.size(320.dp, 360.dp)) { PluginCalendar(state) } } }
        onNodeWithTag("plugin-calendar-day-2028-02-01").assertIsNotEnabled().performTouchInput { click() }
        waitForIdle()
        assertNull(state.selectedDateMillis)
        onNodeWithTag("plugin-calendar-day-2028-02-02").assertIsEnabled().performClick()
        assertEquals(millis("2028-02-02"), state.selectedDateMillis)
        onNodeWithContentDescription(AppStrings.plugin_calendar_select_year).performClick()
        onNodeWithText("2027").assertIsDisplayed().assertIsNotEnabled().performTouchInput { click() }
        waitForIdle()
        assertEquals(millis("2028-02-01"), state.displayedMonthMillis)
        onNodeWithContentDescription(AppStrings.plugin_calendar_select_year).performClick()
        runOnIdle { state.displayedMonthMillis = millis("2027-02-01") }
        onNodeWithTag("plugin-calendar-day-2027-02-02").assertIsNotEnabled().performTouchInput { click() }
        waitForIdle()
        assertEquals(millis("2028-02-02"), state.selectedDateMillis)
    }

    private fun single(month: String) = DatePickerState(Locale.US, initialDisplayedMonthMillis = millis(month), yearRange = 1..9999)
    private fun millis(value: String) = LocalDate.parse(value).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
    private fun date(value: Long) = Instant.fromEpochMilliseconds(value).toLocalDateTime(TimeZone.UTC).date
}
