package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DateRangePickerDefaults
import androidx.compose.material3.DateRangePickerState
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.isInputValid
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.PluginUiNode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import strings.AppStrings
import kotlin.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginDateTimePicker(
    node: PluginUiNode,
    onConfirm: (JsonElement) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val properties = node.properties
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            val label = properties.string("label")
            if (label.isNotEmpty()) {
                Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else {
                when (node.type) {
                    "timePicker" -> Text(AppStrings.ui_time, style = MaterialTheme.typography.titleMedium)
                    "dateRangePicker" -> DateRangePickerDefaults.DateRangePickerTitle(DisplayMode.Picker)
                    else -> DatePickerDefaults.DatePickerTitle(DisplayMode.Picker)
                }
            }
        }
        when (node.type) {
            "timePicker" -> {
                val initial = remember { runCatching { LocalTime.parse(properties.string("value")) }.getOrNull() }
                val state = rememberTimePickerState(initial?.hour ?: 0, initial?.minute ?: 0, is24Hour = true)
                Box(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    TimeInput(state)
                }
                PickerActions(state.isInputValid, onCancel) {
                    onConfirm(JsonPrimitive("${state.hour.toString().padStart(2, '0')}:${state.minute.toString().padStart(2, '0')}"))
                }
            }
            "dateRangePicker" -> {
                val range = properties["value"] as? JsonObject
                val start = remember { pickerDateMillis(range?.string("start")) }
                val end = remember { pickerDateMillis(range?.string("end"))?.takeIf { start != null && it >= start } }
                val state = rememberDateRangePickerState(start, end, yearRange = 1..9999)
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 480.dp)) {
                    val compact = maxWidth < 304.dp
                    LaunchedEffect(compact) { if (compact) state.displayMode = DisplayMode.Input }
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        if (!compact) {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    DateSummary(state.selectedStartDateMillis)
                                    DateSummary(state.selectedEndDateMillis)
                                }
                                PickerModeToggle(state.displayMode) {
                                    state.displayMode = if (state.displayMode == DisplayMode.Input) DisplayMode.Picker else DisplayMode.Input
                                }
                            }
                        }
                        if (compact || state.displayMode == DisplayMode.Input) {
                            DateRangeInput(state, Modifier.fillMaxWidth())
                        } else PluginRangeCalendar(state)
                    }
                }
                PickerActions(state.selectedStartDateMillis != null && state.selectedEndDateMillis != null, onCancel) {
                    onConfirm(buildJsonObject {
                        put("start", pickerDate(state.selectedStartDateMillis!!))
                        put("end", pickerDate(state.selectedEndDateMillis!!))
                    })
                }
            }
            else -> {
                val initial = remember { pickerDateMillis(properties.string("value")) }
                val state = rememberDatePickerState(initial, yearRange = 1..9999)
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    val compact = maxWidth < 304.dp
                    LaunchedEffect(compact) { if (compact) state.displayMode = DisplayMode.Input }
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            DateSummary(state.selectedDateMillis, Modifier.weight(1f))
                            if (!compact) PickerModeToggle(state.displayMode) {
                                state.displayMode = if (state.displayMode == DisplayMode.Input) DisplayMode.Picker else DisplayMode.Input
                            }
                        }
                        if (compact || state.displayMode == DisplayMode.Input) {
                            DatePicker(state, Modifier.fillMaxWidth(), title = null, headline = null, showModeToggle = false, focusRequester = null)
                        } else PluginCalendar(state)
                    }
                }
                PickerActions(state.selectedDateMillis != null, onCancel) {
                    onConfirm(JsonPrimitive(pickerDate(state.selectedDateMillis!!)))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRangeInput(range: DateRangePickerState, modifier: Modifier) {
    var endBound by remember { mutableStateOf(range.selectedEndDateMillis) }
    val startSelectableDates = remember {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = endBound?.let { utcTimeMillis <= it } ?: true
        }
    }
    val start = rememberDatePickerState(
        range.selectedStartDateMillis,
        yearRange = 1..9999,
        initialDisplayMode = DisplayMode.Input,
        selectableDates = startSelectableDates,
    )
    val endSelectableDates = remember(start) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = start.selectedDateMillis?.let { utcTimeMillis >= it } ?: true
        }
    }
    val end = rememberDatePickerState(
        range.selectedEndDateMillis,
        yearRange = 1..9999,
        initialDisplayMode = DisplayMode.Input,
        selectableDates = endSelectableDates,
    )
    LaunchedEffect(start.selectedDateMillis, end.selectedDateMillis) {
        endBound = end.selectedDateMillis
        val startMillis = start.selectedDateMillis
        range.setSelection(startMillis, end.selectedDateMillis?.takeIf { startMillis != null && it >= startMillis })
    }
    Column(modifier) {
        DatePicker(
            start,
            Modifier.fillMaxWidth(),
            title = null,
            headline = {
                Text(AppStrings.plugin_date_range_start, Modifier.padding(start = 24.dp, end = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.labelLarge)
            },
            showModeToggle = false,
            focusRequester = null,
        )
        DatePicker(
            end,
            Modifier.fillMaxWidth(),
            title = null,
            headline = {
                Text(AppStrings.plugin_date_range_end, Modifier.padding(start = 24.dp, end = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.labelLarge)
            },
            showModeToggle = false,
            focusRequester = null,
        )
    }
}

@Composable
private fun PickerModeToggle(mode: DisplayMode, onClick: () -> Unit) {
    IconButton(onClick) {
        Icon(
            if (mode == DisplayMode.Input) Icons.Default.CalendarMonth else Icons.Default.EditCalendar,
            if (mode == DisplayMode.Input) AppStrings.plugin_calendar_picker_mode else AppStrings.plugin_calendar_input_mode,
        )
    }
}

@Composable
private fun DateSummary(value: Long?, modifier: Modifier = Modifier) {
    Text(
        value?.let(::pickerDate) ?: "yyyy-MM-dd",
        modifier,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PickerActions(enabled: Boolean, onCancel: () -> Unit, onConfirm: () -> Unit) {
    HorizontalDivider()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onCancel) { Text(AppStrings.ui_cancel) }
        TextButton(onConfirm, enabled = enabled) { Text(AppStrings.ui_confirm) }
    }
}

private fun pickerDateMillis(value: String?): Long? = value?.takeIf { it.isNotEmpty() }?.let {
    runCatching { LocalDate.parse(it).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds() }.getOrNull()
}

private fun pickerDate(value: Long): String = Instant.fromEpochMilliseconds(value).toLocalDateTime(TimeZone.UTC).date.toString()
