package com.folderspan.ui.screen.device

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.folderspan.extensions.formatFileSize
import com.folderspan.extensions.timestampToAdaptiveDateTime
import com.folderspan.service.message.DeviceHistoryPeriod
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageFilter
import com.folderspan.service.message.DeviceStoredMessage
import com.folderspan.ui.components.layout.groupedListItemShape
import com.folderspan.ui.components.pagestate.*
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import strings.AppStrings

internal fun conversationPanelWidth(width: Dp, height: Dp): Dp = when (calculateWindowSizeClass(width, height)) {
    WindowSizeClass.Compact, WindowSizeClass.Medium -> 0.dp
    WindowSizeClass.Expanded -> 304.dp
    WindowSizeClass.Large -> 352.dp
    WindowSizeClass.ExtraLarge -> 400.dp
}

@Composable
internal fun ConversationLayout(
    searching: Boolean,
    initialSearch: String,
    version: Pair<Long, Set<DeviceMessageEndpointIdentity>>,
    statusLabel: (DeviceStoredMessage) -> String?,
    recent: List<DeviceStoredMessage>,
    selectedId: Long?,
    search: suspend (String, Long, DeviceMessageFilter) -> List<DeviceStoredMessage>,
    onDismiss: () -> Unit,
    onSelect: (DeviceStoredMessage) -> Unit,
    modifier: Modifier = Modifier,
    separatingPaneGap: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    var query by remember { mutableStateOf(initialSearch) }
    var filter by remember { mutableStateOf(DeviceMessageFilter()) }
    val files = remember(recent) { recent.filter { it.attachment != null } }
    BoxWithConstraints(modifier) {
        val usableWidth = maxWidth - separatingPaneGap
        val panelWidth = if (separatingPaneGap > 0.dp) usableWidth / 2 else conversationPanelWidth(usableWidth, maxHeight)
        val split = panelWidth > 0.dp
        val close = {
            query = ""
            filter = DeviceMessageFilter()
            onDismiss()
        }
        val panel: @Composable () -> Unit = {
            ConversationHistory(
                searching, files, selectedId, query, { query = it }, filter, { filter = it }, version, statusLabel, search, close,
                onSelect = {
                    onSelect(it)
                    if (!split) onDismiss()
                },
            )
        }
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) { content() }
            if (split && (searching || files.isNotEmpty())) {
                if (separatingPaneGap > 0.dp) Spacer(Modifier.width(separatingPaneGap)) else VerticalDivider()
                Surface(Modifier.width(panelWidth).fillMaxHeight(), content = panel)
            } else if (separatingPaneGap > 0.dp) {
                Spacer(Modifier.width(panelWidth + separatingPaneGap))
            }
        }
        if (searching && !split) {
            Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize().safeDrawingPadding(), content = panel)
            }
        }
    }
}

@Composable
private fun ConversationHistory(
    searching: Boolean,
    files: List<DeviceStoredMessage>,
    selectedId: Long?,
    query: String,
    onQuery: (String) -> Unit,
    filter: DeviceMessageFilter,
    onFilter: (DeviceMessageFilter) -> Unit,
    version: Pair<Long, Set<DeviceMessageEndpointIdentity>>,
    statusLabel: (DeviceStoredMessage) -> String?,
    search: suspend (String, Long, DeviceMessageFilter) -> List<DeviceStoredMessage>,
    onDismiss: () -> Unit,
    onSelect: (DeviceStoredMessage) -> Unit,
) {
    Column(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (searching && it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
            onDismiss()
            true
        } else false
    }) {
        if (searching) {
            HistorySearch(query, onQuery, onDismiss, filter, onFilter) { labels ->
                val keyword = query.trim()
                key(keyword, filter) {
                    ConversationResults(
                        keyword, filter, version, statusLabel, selectedId, search, onSelect, labels,
                        resetFilters = { onFilter(DeviceMessageFilter()) },
                        clear = { onQuery(""); onFilter(DeviceMessageFilter()) },
                    )
                }
            }
        } else {
            Text(
                AppStrings.transfer_recent_files,
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            HistoryRows(files, "", selectedId, statusLabel, onSelect)
        }
    }
}

@Composable
private fun ConversationResults(
    query: String,
    filter: DeviceMessageFilter,
    version: Pair<Long, Set<DeviceMessageEndpointIdentity>>,
    statusLabel: (DeviceStoredMessage) -> String?,
    selectedId: Long?,
    search: suspend (String, Long, DeviceMessageFilter) -> List<DeviceStoredMessage>,
    onSelect: (DeviceStoredMessage) -> Unit,
    labels: List<String>,
    resetFilters: () -> Unit,
    clear: () -> Unit,
) {
    var results by remember { mutableStateOf(emptyList<DeviceStoredMessage>()) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var offset by remember { mutableLongStateOf(0L) }
    var retry by remember { mutableIntStateOf(0) }
    val currentVersion by rememberUpdatedState(version)
    var loadedVersion by remember { mutableStateOf(version) }
    if (filter.period != DeviceHistoryPeriod.All) {
        LaunchedEffect(filter.period) {
            while (true) {
                val zone = TimeZone.currentSystemDefault()
                val now = Clock.System.now()
                val tomorrow = now.toLocalDateTime(zone).date.plus(1, DateTimeUnit.DAY)
                delay(tomorrow.atStartOfDayIn(zone) - now)
                retry++
            }
        }
    }
    LaunchedEffect(offset, retry) {
        if (query.isNotEmpty() && results.isEmpty()) delay(180)
        snapshotFlow { currentVersion }.collect { current ->
            loading = true
            failure = null
            try {
                // A changed history can shift every offset. Replace loaded pages together, keeping list keys.
                val append = loadedVersion == current && offset == results.size.toLong()
                val rows = if (append) results.toMutableList() else mutableListOf()
                var hasMore: Boolean
                do {
                    val page = search(query, rows.size.toLong(), filter)
                    rows.addAll(page.take(DEVICE_MESSAGE_PAGE_SIZE.toInt()))
                    hasMore = page.size > DEVICE_MESSAGE_PAGE_SIZE
                } while (hasMore && rows.size <= offset)
                results = rows.distinctBy { it.localId }
                more = hasMore
                loadedVersion = current
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = error
            } finally {
                loading = false
            }
        }
    }
    if (results.isNotEmpty()) {
        val count = results.size.toString() + if (more) "+" else ""
        SearchSummary(AppStrings.transfer_record_count.format(arg0 = count), labels, resetFilters)
    }
    PageStateLayout(
        state = resolvePageViewState(
            isLoading = loading && results.isEmpty(),
            errorState = failure?.takeIf { results.isEmpty() }?.toPageErrorState(),
            isEmpty = results.isEmpty(), emptyMessage = AppStrings.transfer_no_results,
        ),
        onRetry = if (failure == null) null else ({ retry++ }),
        empty = {
            if (labels.isEmpty() && query.isBlank()) {
                Text(AppStrings.device_message_no_history, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else NoSearchResults(AppStrings.transfer_no_results, clear)
        },
    ) {
        HistoryRows(results, query, selectedId, statusLabel, onSelect) {
            if (more || failure != null) item {
                when {
                    loading -> PageAppendFooter(PageAppendState.Loading)
                    failure != null -> PageAppendFooter(PageAppendState.Error(), onRetry = { retry++ })
                    else -> TextButton(onClick = { offset += DEVICE_MESSAGE_PAGE_SIZE }, modifier = Modifier.fillMaxWidth()) {
                        Text(AppStrings.ui_load_more)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRows(
    rows: List<DeviceStoredMessage>,
    query: String,
    selectedId: Long?,
    statusLabel: (DeviceStoredMessage) -> String?,
    onSelect: (DeviceStoredMessage) -> Unit,
    footer: LazyListScope.() -> Unit = {},
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        itemsIndexed(rows, key = { _, item -> item.localId }) { index, message ->
            ConversationResult(
                message, query, selectedId == message.localId, statusLabel(message), onSelect,
                Modifier.clip(groupedListItemShape(index, rows.size)),
            )
        }
        footer()
    }
}

@Composable
private fun ConversationResult(
    message: DeviceStoredMessage,
    query: String,
    selected: Boolean,
    status: String?,
    onSelect: (DeviceStoredMessage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val item = message.attachment
    val colors = MaterialTheme.colorScheme
    val highlight = colors.tertiaryContainer
    val text = remember(message.body, item?.name, query, highlight, colors.onTertiaryContainer) {
        val body = item?.name ?: message.body
        val start = if (query.isBlank()) -1 else body.indexOf(query, ignoreCase = true)
        val from = (start - 16).coerceAtLeast(0)
        val to = (from + 160).coerceAtMost(body.length)
        buildAnnotatedString {
            if (from > 0) append("…")
            val shift = length - from
            append(body.substring(from, to).replace('\n', ' '))
            if (start >= 0) addStyle(
                SpanStyle(background = highlight, color = colors.onTertiaryContainer),
                start + shift, (start + query.length).coerceAtMost(to) + shift,
            )
            if (to < body.length) append("…")
        }
    }
    ListItem(
        modifier = modifier.clickable(role = Role.Button) { onSelect(message) }.semantics { this.selected = selected },
        colors = ListItemDefaults.colors(containerColor = if (selected) colors.conversationContainer() else colors.surfaceContainerLowest),
        leadingContent = {
            if (item != null) AttachmentIcon(item.name)
            else {
                val link = remember(message.body) {
                    message.body.contains("https://", ignoreCase = true) || message.body.contains("http://", ignoreCase = true)
                }
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(if (link) Icons.Default.Link else Icons.AutoMirrored.Filled.Notes, null, tint = colors.primary)
                }
            }
        },
        headlineContent = {
            Text(
                text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = if (selected) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            )
        },
        supportingContent = {
            val details = listOfNotNull(
                message.direction.label(),
                item?.size?.formatFileSize(),
                status,
                message.sentAtMillis.timestampToAdaptiveDateTime().substringBeforeLast(':'),
            )
            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        },
    )
}
