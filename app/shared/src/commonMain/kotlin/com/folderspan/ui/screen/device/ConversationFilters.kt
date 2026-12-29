package com.folderspan.ui.screen.device

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.message.DeviceHistoryPeriod
import com.folderspan.service.message.DeviceHistoryRange
import com.folderspan.service.message.DeviceHistoryStatus
import com.folderspan.service.message.DeviceMessageDirection
import com.folderspan.service.message.DeviceMessageFilter
import com.folderspan.service.message.DeviceMessageKind
import com.folderspan.ui.components.filter.FilterOptionChip
import com.folderspan.ui.components.filter.FilterSectionCard
import com.folderspan.ui.components.filter.FilterSheetFrame
import com.folderspan.ui.components.filter.rememberFilterSheetState
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import strings.AppStrings
import kotlin.time.Clock
import kotlin.time.Instant

@Composable
private fun HistorySearchBar(
    query: String,
    onQuery: (String) -> Unit,
    activeCount: Int,
    onFilter: () -> Unit,
    onBack: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    TextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp).focusRequester(focus),
        placeholder = { Text(AppStrings.transfer_find_in_conversation, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh,
            unfocusedContainerColor = colors.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        leadingIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.ui_return) }
        },
        trailingIcon = {
            Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQuery(""); focus.requestFocus() }) {
                        Icon(Icons.Default.Close, AppStrings.ui_clear_search)
                    }
                }
                IconButton(onClick = { keyboard?.hide(); onFilter() }) {
                    BadgedBox(badge = { if (activeCount > 0) Badge(containerColor = colors.primary) { Text(activeCount.toString()) } }) {
                        Icon(Icons.Default.Tune, AppStrings.transfer_filter_history, tint = if (activeCount > 0) colors.primary else colors.onSurfaceVariant)
                    }
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransferFilterSheet(
    title: String,
    count: Int,
    onDismiss: () -> Unit,
    onReset: () -> Unit,
    onApply: () -> Unit,
    query: String = "",
    onQuery: ((String) -> Unit)? = null,
    applyEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberFilterSheetState(),
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        TransferSheetHeader(title, AppStrings.ui_cancel, onDismiss)
        FilterSheetFrame(
            activeFilterCount = count,
            applyEnabled = applyEnabled,
            showSearch = onQuery != null,
            searchQuery = query,
            searchPlaceholder = AppStrings.transfer_find_device,
            onSearchQueryChange = onQuery ?: {},
            onReset = onReset, onApply = { onApply(); onDismiss() },
            content = content,
        )
    }
}

@Composable
private fun <T> FilterChoices(
    title: String,
    icon: ImageVector,
    choices: List<Pair<T, String>>,
    selected: T,
    select: (T) -> Unit,
) {
    FilterSectionCard(title, icon, Modifier.semantics { heading() }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { (value, label) -> FilterOptionChip(value == selected, label) { select(value) } }
        }
    }
}

@Composable
internal fun SearchSummary(count: String, applied: List<String>, reset: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            (listOf(count) + applied).joinToString(" · "),
            Modifier.weight(1f).semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (applied.isNotEmpty()) {
            TextButton(onClick = reset) { Text(AppStrings.transfer_clear_filters) }
        }
    }
}

@Composable
internal fun NoSearchResults(label: String, clear: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = clear) { Text(AppStrings.transfer_reset_search) }
    }
}

internal enum class ConversationSort { Recent, Unread, Name }

internal data class ConversationFilter(
    val query: String = "",
    val online: Boolean? = null,
    val unread: Boolean = false,
    val platform: DeviceType? = null,
    val sort: ConversationSort = ConversationSort.Recent,
)

private fun ConversationFilter.labels() = listOfNotNull(
    query.takeIf { it.isNotBlank() },
    online?.let { if (it) AppStrings.device_message_online else AppStrings.device_message_offline },
    AppStrings.ui_notification_filter_unread.takeIf { unread },
    platform?.label(),
    sort.takeIf { it != ConversationSort.Recent }?.label(),
)

private fun DeviceType.label() = when (this) {
    DeviceType.Android -> AppStrings.ui_android_devices
    DeviceType.IOS -> AppStrings.ui_ios_devices
    DeviceType.JVM -> AppStrings.ui_pc_equipment
    DeviceType.JS -> AppStrings.ui_browser_device
}

private fun ConversationSort.label() = when (this) {
    ConversationSort.Recent -> AppStrings.transfer_sort_recent
    ConversationSort.Unread -> AppStrings.transfer_sort_unread
    ConversationSort.Name -> AppStrings.transfer_sort_name
}

private fun presenceChoices() = listOf(
    null to AppStrings.ui_all,
    true to AppStrings.device_message_online,
    false to AppStrings.device_message_offline,
)

@Composable
private fun ConversationTabs(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            val reveal = remember { BringIntoViewRequester() }
            LaunchedEffect(active) { if (active) reveal.bringIntoView() }
            Tab(
                selected = active,
                onClick = { onSelect(index) },
                modifier = Modifier.bringIntoViewRequester(reveal).sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape)
                    .background(if (active) colors.secondaryContainer else Color.Transparent),
                selectedContentColor = colors.onSecondaryContainer,
                unselectedContentColor = colors.onSurfaceVariant,
            ) {
                Text(
                    label, Modifier.padding(horizontal = 12.dp),
                    style = if (active) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun ConversationListSearch(
    filter: ConversationFilter,
    onFilter: (ConversationFilter) -> Unit,
    resultCount: Int?,
) {
    val choices = presenceChoices()
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ConversationTabs(
            labels = choices.map { it.second },
            selected = choices.indexOfFirst { it.first == filter.online && (it.first != null || !filter.unread) },
            onSelect = { index ->
                val online = choices[index].first
                onFilter(filter.copy(online = online.takeUnless { it == filter.online }, unread = online != null && filter.unread))
            },
        )
        FilterOptionChip(filter.unread, AppStrings.ui_notification_filter_unread) {
            onFilter(filter.copy(unread = !filter.unread))
        }
    }
    val count = resultCount?.let { AppStrings.transfer_device_count.format(arg0 = it.toString()) }
    val applied = filter.labels()
    if (applied.isNotEmpty() && resultCount != 0) {
        SearchSummary(count ?: AppStrings.ui_loading, applied) { onFilter(ConversationFilter()) }
    } else {
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal fun ConversationFilterAction(filter: ConversationFilter, onFilter: (ConversationFilter) -> Unit) {
    var showFilters by remember { mutableStateOf(false) }
    IconButton(onClick = { showFilters = true }) {
        BadgedBox(badge = { if (filter != ConversationFilter()) Badge() }) {
            Icon(Icons.Default.Search, AppStrings.ui_search_filter)
        }
    }
    if (showFilters) {
        var draft by remember { mutableStateOf(filter) }
        TransferFilterSheet(
            title = AppStrings.transfer_filter_devices,
            count = draft.labels().size,
            onDismiss = { showFilters = false },
            onReset = { draft = ConversationFilter() },
            onApply = { onFilter(draft.copy(query = draft.query.trim())) },
            query = draft.query,
            onQuery = { draft = draft.copy(query = it) },
        ) {
            FilterChoices(AppStrings.ui_status, Icons.Default.Wifi, presenceChoices(), draft.online) { draft = draft.copy(online = it) }
            FilterChoices(AppStrings.device_message_history, Icons.Default.Forum,
                listOf(false to AppStrings.ui_all, true to AppStrings.ui_notification_filter_unread), draft.unread) { draft = draft.copy(unread = it) }
            FilterChoices(AppStrings.ui_device_type, Icons.Default.Devices,
                listOf(null to AppStrings.ui_all) + DeviceType.entries.map { it to it.label() }, draft.platform) { draft = draft.copy(platform = it) }
            FilterChoices(AppStrings.ui_sort, Icons.AutoMirrored.Filled.Sort,
                ConversationSort.entries.map { it to it.label() }, draft.sort) { draft = draft.copy(sort = it) }
        }
    }
}

private fun DeviceHistoryPeriod.label() = when (this) {
    DeviceHistoryPeriod.All -> AppStrings.ui_all
    DeviceHistoryPeriod.Today -> AppStrings.ui_today
    DeviceHistoryPeriod.Last7Days -> AppStrings.ui_last_7_days
    DeviceHistoryPeriod.Last30Days -> AppStrings.ui_last_30_days
}

private fun DeviceHistoryRange.label(): String {
    val endDate = if (start.date == end.date) "" else "${end.date} "
    return "${start.date} ${start.time} – $endDate${end.time}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryTimeField(label: String, value: LocalDateTime, onChange: (LocalDateTime) -> Unit) {
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pickingDate = true }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(Icons.Default.DateRange, label, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(value.date.toString())
            }
            OutlinedButton(onClick = { pickingTime = true }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(Icons.Default.Schedule, label, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(value.time.toString())
            }
        }
    }
    if (pickingDate) {
        val window = LocalWindowInfo.current.containerSize
        val compact = with(LocalDensity.current) { window.width.toDp() < 360.dp || window.height.toDp() < 568.dp }
        // Material date pickers encode calendar dates at UTC midnight.
        val state = rememberDatePickerState(
            initialSelectedDateMillis = value.date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
            initialDisplayMode = if (compact) DisplayMode.Input else DisplayMode.Picker,
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(enabled = state.selectedDateMillis != null, onClick = {
                    val date = Instant.fromEpochMilliseconds(requireNotNull(state.selectedDateMillis)).toLocalDateTime(TimeZone.UTC).date
                    onChange(LocalDateTime(date, value.time))
                    pickingDate = false
                }) { Text(AppStrings.ui_confirm) }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text(AppStrings.ui_cancel) } },
        ) { DatePicker(state, showModeToggle = !compact) }
    }
    if (pickingTime) {
        val state = rememberTimePickerState(value.hour, value.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickingTime = false },
            title = { Text("$label  ${value.date}") },
            text = { TimeInput(state) },
            confirmButton = {
                TextButton(onClick = {
                    onChange(LocalDateTime(value.date, LocalTime(state.hour, state.minute)))
                    pickingTime = false
                }) { Text(AppStrings.ui_confirm) }
            },
            dismissButton = { TextButton(onClick = { pickingTime = false }) { Text(AppStrings.ui_cancel) } },
        )
    }
}

private fun DeviceMessageKind.label() = when (this) {
    DeviceMessageKind.All -> AppStrings.ui_all
    DeviceMessageKind.Text -> AppStrings.transfer_text
    DeviceMessageKind.Link -> AppStrings.transfer_link
    DeviceMessageKind.Image -> AppStrings.ui_file_filter_image
    DeviceMessageKind.File -> AppStrings.transfer_other_files
}

private fun DeviceHistoryStatus.label() = when (this) {
    DeviceHistoryStatus.All -> AppStrings.ui_all
    DeviceHistoryStatus.Waiting -> AppStrings.transfer_waiting_receive
    DeviceHistoryStatus.Active -> AppStrings.transfer_active
    DeviceHistoryStatus.Complete -> AppStrings.ui_completed
    DeviceHistoryStatus.Failed -> AppStrings.transfer_failed
    DeviceHistoryStatus.Cancelled -> AppStrings.transfer_cancelled
}

internal fun DeviceMessageDirection.label() =
    if (this == DeviceMessageDirection.Outgoing) AppStrings.transfer_sent else AppStrings.transfer_received

@Composable
internal fun HistorySearch(
    query: String,
    onQuery: (String) -> Unit,
    onBack: () -> Unit,
    filter: DeviceMessageFilter,
    onFilter: (DeviceMessageFilter) -> Unit,
    results: @Composable (List<String>) -> Unit,
) {
    var showFilters by remember { mutableStateOf(false) }
    fun DeviceMessageFilter.labels() = listOfNotNull(
        kind.takeIf { it != DeviceMessageKind.All }?.label(), direction?.label(),
        status.takeIf { it != DeviceHistoryStatus.All }?.label(),
        timeRange?.label() ?: period.takeIf { it != DeviceHistoryPeriod.All }?.label(),
        AppStrings.transfer_sort_oldest.takeIf { oldestFirst },
    )
    val labels = filter.labels()
    HistorySearchBar(query, onQuery, labels.size, { showFilters = true }, onBack)
    val kinds = DeviceMessageKind.entries.map { it to it.label() }
    ConversationTabs(
        labels = kinds.map { it.second },
        selected = filter.kind.ordinal,
        onSelect = { onFilter(filter.copy(kind = kinds[it].first)) },
        modifier = Modifier.padding(horizontal = 12.dp),
    )
    if (showFilters) {
        var draft by remember { mutableStateOf(filter) }
        val range = draft.timeRange
        val valid = range == null || range.millis() != null
        TransferFilterSheet(AppStrings.transfer_filter_history, draft.labels().size, { showFilters = false },
            { draft = DeviceMessageFilter() }, { onFilter(draft) }, applyEnabled = valid) {
            FilterChoices(AppStrings.transfer_kind, Icons.Default.Category, kinds, draft.kind) { draft = draft.copy(kind = it) }
            FilterChoices(AppStrings.transfer_direction, Icons.Default.SwapVert,
                listOf(null to AppStrings.ui_all) + DeviceMessageDirection.entries.map { it to it.label() }, draft.direction) {
                draft = draft.copy(direction = it)
            }
            FilterChoices(AppStrings.ui_time_range, Icons.Default.DateRange,
                DeviceHistoryPeriod.entries.map { it to it.label() } + (null to AppStrings.ui_file_filter_custom),
                draft.period.takeIf { range == null },
            ) { period ->
                if (period != null) {
                    draft = draft.copy(period = period, timeRange = null)
                } else if (range == null) {
                    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
                    draft = draft.copy(
                        period = DeviceHistoryPeriod.All,
                        timeRange = DeviceHistoryRange(LocalDateTime(today, LocalTime(0, 0)), LocalDateTime(today, LocalTime(23, 59))),
                    )
                }
            }
            if (range != null) {
                HistoryTimeField(AppStrings.transfer_range_start, range.start) { draft = draft.copy(timeRange = range.copy(start = it)) }
                HistoryTimeField(AppStrings.transfer_range_end, range.end) { draft = draft.copy(timeRange = range.copy(end = it)) }
                if (!valid) Text(
                    AppStrings.transfer_range_invalid, Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    color = MaterialTheme.colorScheme.error,
                )
            }
            FilterChoices(AppStrings.ui_status, Icons.Default.PendingActions,
                DeviceHistoryStatus.entries.map { it to it.label() }, draft.status) { draft = draft.copy(status = it) }
            FilterChoices(AppStrings.ui_sort, Icons.AutoMirrored.Filled.Sort,
                listOf(false to AppStrings.transfer_sort_newest, true to AppStrings.transfer_sort_oldest), draft.oldestFirst) {
                draft = draft.copy(oldestFirst = it)
            }
        }
    }
    results(labels)
}
