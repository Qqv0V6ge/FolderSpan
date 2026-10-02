package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import strings.AppStrings
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginCalendar(state: DatePickerState, modifier: Modifier = Modifier) {
    PluginCalendarContent(
        displayedMonthMillis = state.displayedMonthMillis,
        selectedStart = state.selectedDateMillis,
        selectedEnd = null,
        range = false,
        yearRange = state.yearRange,
        selectableDates = state.selectableDates,
        locale = state.locale,
        onDisplayedMonth = { state.displayedMonthMillis = it },
        onSelect = { state.selectedDateMillis = it },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginRangeCalendar(state: DateRangePickerState, modifier: Modifier = Modifier) {
    PluginCalendarContent(
        displayedMonthMillis = state.displayedMonthMillis,
        selectedStart = state.selectedStartDateMillis,
        selectedEnd = state.selectedEndDateMillis,
        range = true,
        yearRange = state.yearRange,
        selectableDates = state.selectableDates,
        locale = state.locale,
        onDisplayedMonth = { state.displayedMonthMillis = it },
        onSelect = { date ->
            val start = state.selectedStartDateMillis
            if (start == null || state.selectedEndDateMillis != null || date < start) state.setSelection(date, null)
            else state.setSelection(start, date)
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginCalendarContent(
    displayedMonthMillis: Long,
    selectedStart: Long?,
    selectedEnd: Long?,
    range: Boolean,
    yearRange: IntRange,
    selectableDates: SelectableDates,
    locale: CalendarLocale,
    onDisplayedMonth: (Long) -> Unit,
    onSelect: (Long) -> Unit,
    modifier: Modifier,
) {
    val month = remember(displayedMonthMillis) { calendarDate(displayedMonthMillis).let { LocalDate(it.year, it.month, 1) } }
    val firstYear = maxOf(1, yearRange.first)
    val lastYear = minOf(9999, yearRange.last)
    val formatter = remember { DatePickerDefaults.dateFormatter() }
    val colors = MaterialTheme.colorScheme
    val today = remember { Clock.System.now().toLocalDateTime(TimeZone.UTC).date }
    var yearsVisible by remember { mutableStateOf(false) }
    val years = remember(firstYear, lastYear) { (firstYear..lastYear).toList() }
    val yearList = rememberLazyGridState()
    LaunchedEffect(yearsVisible, month.year, firstYear) {
        if (yearsVisible) yearList.scrollToItem(((month.year - firstYear) / 3) * 3)
    }
    val weekdays = listOf(
        AppStrings.plugin_calendar_monday, AppStrings.plugin_calendar_tuesday, AppStrings.plugin_calendar_wednesday,
        AppStrings.plugin_calendar_thursday, AppStrings.plugin_calendar_friday, AppStrings.plugin_calendar_saturday,
        AppStrings.plugin_calendar_sunday,
    )
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
        Column(modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onDisplayedMonth(calendarMillis(month.plus(-1, DateTimeUnit.MONTH))) },
                    enabled = month.year > firstYear || month.month.ordinal > 0,
                    modifier = Modifier.size(40.dp),
                ) { Icon(Icons.AutoMirrored.Default.KeyboardArrowLeft, AppStrings.plugin_calendar_previous_month) }
                TextButton(onClick = { yearsVisible = !yearsVisible }, modifier = Modifier.weight(1f)
                    .semantics { contentDescription = AppStrings.plugin_calendar_select_year }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text(formatter.formatMonthYear(displayedMonthMillis, locale).orEmpty(), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(if (yearsVisible) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(18.dp))
                }
                IconButton(
                    onClick = { onDisplayedMonth(calendarMillis(month.plus(1, DateTimeUnit.MONTH))) },
                    enabled = month.year < lastYear || month.month.ordinal < 11,
                    modifier = Modifier.size(40.dp),
                ) { Icon(Icons.AutoMirrored.Default.KeyboardArrowRight, AppStrings.plugin_calendar_next_month) }
            }
            if (yearsVisible) {
                LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxWidth().height(240.dp).testTag("plugin-calendar-years"),
                    state = yearList, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(years, key = { it }) { year ->
                        TextButton(
                            onClick = { onDisplayedMonth(calendarMillis(LocalDate(year, month.month, 1))); yearsVisible = false },
                            modifier = Modifier.fillMaxWidth().height(40.dp).semantics { selected = year == month.year },
                            enabled = selectableDates.isSelectableYear(year),
                            shape = MaterialTheme.shapes.small,
                            colors = ButtonDefaults.textButtonColors(
                                containerColor = if (year == month.year) colors.primaryContainer else Color.Transparent,
                                contentColor = if (year == month.year) colors.onPrimaryContainer else colors.onSurface,
                            ),
                            contentPadding = PaddingValues(0.dp),
                        ) { Text(year.toString(), style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    weekdays.forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1) }
                }
                val leading = month.dayOfWeek.isoDayNumber - 1
                val dayCount = month.daysUntil(month.plus(1, DateTimeUnit.MONTH))
                // Six fixed rows keep month navigation from moving the picker action buttons.
                repeat(6) { row ->
                    Row(Modifier.fillMaxWidth().height(40.dp)) {
                        repeat(7) { column ->
                            val day = row * 7 + column - leading + 1
                            if (day !in 1..dayCount) Spacer(Modifier.weight(1f).height(40.dp)) else {
                                val date = LocalDate(month.year, month.month, day)
                                val millis = calendarMillis(date)
                                val endpoint = millis == selectedStart || millis == selectedEnd
                                val inRange = range && selectedStart != null && selectedEnd != null && millis in selectedStart..selectedEnd
                                val enabled = selectableDates.isSelectableYear(date.year) && selectableDates.isSelectableDate(millis)
                                val rangeShape = RoundedCornerShape(
                                    topStart = if (millis == selectedStart) 20.dp else 0.dp, bottomStart = if (millis == selectedStart) 20.dp else 0.dp,
                                    topEnd = if (millis == selectedEnd) 20.dp else 0.dp, bottomEnd = if (millis == selectedEnd) 20.dp else 0.dp,
                                )
                                Box(Modifier.weight(1f).height(40.dp).background(if (inRange) colors.primaryContainer else Color.Transparent, rangeShape),
                                    contentAlignment = Alignment.Center) {
                                    TextButton(
                                        onClick = { onSelect(millis) },
                                        modifier = Modifier.size(40.dp).testTag("plugin-calendar-day-$date").semantics {
                                            contentDescription = formatter.formatDate(millis, locale, forContentDescription = true) ?: date.toString()
                                            selected = endpoint
                                            if (range && endpoint) stateDescription = if (millis == selectedStart) AppStrings.plugin_date_range_start else AppStrings.plugin_date_range_end
                                        },
                                        enabled = enabled,
                                        shape = CircleShape,
                                        border = if (date == today && !endpoint) BorderStroke(1.dp, colors.primary) else null,
                                        colors = ButtonDefaults.textButtonColors(
                                            containerColor = if (endpoint) colors.primary else Color.Transparent,
                                            contentColor = if (endpoint) colors.onPrimary else if (inRange) colors.onPrimaryContainer else colors.onSurface,
                                        ),
                                        contentPadding = PaddingValues(0.dp),
                                    ) { Text(day.toString(), style = MaterialTheme.typography.bodyMedium) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun calendarDate(millis: Long) = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).date
private fun calendarMillis(date: LocalDate) = date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
