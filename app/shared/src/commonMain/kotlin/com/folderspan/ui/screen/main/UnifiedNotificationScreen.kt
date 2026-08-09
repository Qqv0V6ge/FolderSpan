package com.folderspan.ui.screen.main

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Markunread
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.extensions.timestampToAdaptiveDateTime
import com.folderspan.notification.DeviceConnectActionResult
import com.folderspan.notification.DeviceShareRequestAction
import com.folderspan.notification.RequestNotificationFactory
import com.folderspan.notification.RequestNotificationKind
import com.folderspan.notification.StartupPermissionReminderCoordinator
import com.folderspan.notification.handleDeviceConnectRequest
import com.folderspan.notification.handleDeviceShareRequest
import com.folderspan.notification.openAccountNotification
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.di.UserNotificationRuntime
import com.folderspan.pro.domain.model.AccountNotification
import com.folderspan.pro.domain.model.UnifiedNotificationKey
import com.folderspan.pro.domain.model.UserNotificationStatus
import com.folderspan.service.data.SocketDevice
import com.folderspan.ui.components.combinedClickableWithContextClick
import com.folderspan.ui.components.dialog.DeviceRoleSelectionDialog
import com.folderspan.ui.components.dialog.DeviceShareSavePathDialog
import com.folderspan.ui.components.model.buildDeviceRoleOptionsUiState
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.navigation.pushSafe
import com.folderspan.ui.notification.RequestNotificationInfo
import com.folderspan.ui.notification.toRequestInfo
import com.folderspan.ui.screen.settings.PermissionSettingsScreen
import com.folderspan.ui.state.device.DeviceRoleState
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.MainState
import com.folderspan.ui.state.main.Notification
import com.folderspan.ui.state.main.NotificationState
import com.folderspan.utils.WindowSizeClass
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private enum class NotificationSourceFilter { All, Device, Account }

private enum class NotificationReadFilter { All, Unread, Read }

private sealed interface TimelineNotification {
    val key: UnifiedNotificationKey
    val timestamp: Long
    val title: String
    val body: String
    val isRead: Boolean

    data class Local(val notification: Notification) : TimelineNotification {
        override val key = UnifiedNotificationKey.Local(notification.id)
        override val timestamp = notification.timestamp
        override val title = notification.displayTitle()
        override val body = notification.displayMessage()
        override val isRead = notification.isRead
    }

    data class Account(val notification: AccountNotification) : TimelineNotification {
        override val key = UnifiedNotificationKey.Account(notification.id)
        override val timestamp = notification.createdAtEpochMillis
        override val title = notification.title
        override val body = notification.content
        override val isRead = notification.status == UserNotificationStatus.Read
    }
}

class NotificationScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalTime::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val notificationState = koinInject<NotificationState>()
        val accountRuntime = koinInject<UserNotificationRuntime>()
        val deviceState = koinInject<DeviceState>()
        val fileShareState = koinInject<FileShareState>()
        val database = koinInject<FolderSpanDatabase>()
        val roleState = koinInject<DeviceRoleState>()
        val mainState = koinInject<MainState>()
        val scope = rememberCoroutineScope()
        val accountState by accountRuntime.state.collectAsState()
        val session by SessionManager.session.collectAsState()
        val loggedIn = session != null
        val revision = notificationState.revision
        val localNotifications = remember(revision) { notificationState.notifications.toList() }

        var sourceFilter by remember { mutableStateOf(NotificationSourceFilter.All) }
        var readFilter by remember { mutableStateOf(NotificationReadFilter.All) }
        var selectionMode by remember { mutableStateOf(false) }
        var selectedKeys by remember { mutableStateOf<Set<UnifiedNotificationKey>>(emptySet()) }
        var detailKey by remember { mutableStateOf<UnifiedNotificationKey?>(null) }
        var pendingRoleRequest by remember { mutableStateOf<PendingRoleRequest?>(null) }
        var pendingShareAutoApprove by remember { mutableStateOf<PendingShareAutoApprove?>(null) }

        val isWide = mainState.windowSize != WindowSizeClass.Compact
        LaunchedEffect(loggedIn) {
            if (!loggedIn && sourceFilter == NotificationSourceFilter.Account) {
                sourceFilter = NotificationSourceFilter.All
            }
        }
        LaunchedEffect(readFilter, loggedIn) {
            if (loggedIn) accountRuntime.setStatusFilter(readFilter.toAccountStatus())
        }

        val timelineItems by remember(localNotifications, accountState.items, sourceFilter, readFilter, loggedIn) {
            derivedStateOf {
                buildList {
                    if (sourceFilter != NotificationSourceFilter.Account) {
                        addAll(localNotifications.map(TimelineNotification::Local))
                    }
                    if (loggedIn && sourceFilter != NotificationSourceFilter.Device) {
                        addAll(accountState.items.map(TimelineNotification::Account))
                    }
                }.filter { readFilter.matches(it.isRead) }
                    .sortedByDescending(TimelineNotification::timestamp)
            }
        }
        val selectableItems = timelineItems.filter(TimelineNotification::isSelectable)
        val selectedItems = timelineItems.filter { it.key in selectedKeys }
        val detailItem = timelineItems.firstOrNull { it.key == detailKey }
        val localUnread = localNotifications.count { !it.isRead }
        val unreadTotal = localUnread + if (loggedIn) accountState.unreadTotal else 0
        val pendingOpenRequestId = notificationState.pendingOpenRequestId

        LaunchedEffect(pendingOpenRequestId, revision) {
            val requestId = pendingOpenRequestId ?: return@LaunchedEffect
            val target = notificationState.findByRequestId(requestId) ?: return@LaunchedEffect
            if (!target.isRead) notificationState.markAsRead(target.id)
            notificationState.consumePendingOpenRequestId(requestId)
            if (isWide) detailKey = UnifiedNotificationKey.Local(target.id)
            else openNotificationDetail(navigator, target)
        }

        LaunchedEffect(timelineItems.map(TimelineNotification::key), selectionMode) {
            selectedKeys = selectedKeys.intersect(selectableItems.map(TimelineNotification::key).toSet())
            if (selectionMode && selectableItems.isEmpty()) selectionMode = false
            if (detailKey != null && detailItem == null) detailKey = null
        }

        fun resolveSocketDevice(deviceId: String): SocketDevice? =
            deviceState.socketDevices.firstOrNull { it.id == deviceId }

        fun handleRequestAction(info: RequestNotificationInfo, action: RequestAction) {
            when (info.kind) {
                RequestNotificationKind.DeviceConnect -> {
                    if (action == RequestAction.Reject) {
                        deviceState.updateConnectionRequest(
                            deviceId = info.deviceId,
                            connectionType = DeviceConnectType.REJECTED,
                            requestedAt = deviceState.connectionRequest[info.deviceId]?.second
                                ?: Clock.System.now().toEpochMilliseconds(),
                            deviceName = info.deviceName,
                        )
                        return
                    }
                    val socketDevice = resolveSocketDevice(info.deviceId) ?: return
                    val connectType = action.toConnectType() ?: return
                    scope.launch {
                        when (
                            val result = handleDeviceConnectRequest(
                                socketDevice,
                                connectType,
                                database,
                                deviceState,
                            )
                        ) {
                            is DeviceConnectActionResult.RequiresRoleSelection ->
                                pendingRoleRequest = PendingRoleRequest(socketDevice, result.pendingType)
                            DeviceConnectActionResult.Completed -> Unit
                        }
                    }
                }

                RequestNotificationKind.DeviceShare -> {
                    val socketDevice = deviceState.resolveShareRequestDevice(info.deviceId) ?: return
                    if (action == RequestAction.AutoApprove) {
                        pendingShareAutoApprove = PendingShareAutoApprove(socketDevice)
                        return
                    }
                    val shareAction = action.toShareRequestAction() ?: return
                    scope.launch { handleDeviceShareRequest(socketDevice, shareAction, database, deviceState) }
                }

                RequestNotificationKind.LinkShare -> when (action) {
                    RequestAction.Approve -> fileShareState.approveLinkShareDevice(info.deviceId)
                    RequestAction.Reject -> fileShareState.rejectLinkShareDevice(info.deviceId)
                    else -> Unit
                }

                RequestNotificationKind.LinkShareUpload -> when (action) {
                    RequestAction.Approve -> fileShareState.approveLinkShareUploadDevice(info.deviceId)
                    RequestAction.Reject -> fileShareState.rejectLinkShareUploadDevice(info.deviceId)
                    else -> Unit
                }
            }
        }

        fun openItem(item: TimelineNotification) {
            when (item) {
                is TimelineNotification.Local -> {
                    val notification = item.notification
                    if (!notification.isRead) notificationState.markAsRead(notification.id)
                    if (RequestNotificationFactory.isPermissionReminderMetadata(notification.metadata)) {
                        StartupPermissionReminderCoordinator.markReminderHandled()
                        navigator.pushSafe(PermissionSettingsScreen())
                    } else if (isWide) {
                        detailKey = item.key
                    } else {
                        openNotificationDetail(navigator, notification)
                    }
                }

                is TimelineNotification.Account -> {
                    if (!item.isRead) scope.launch { accountRuntime.markRead(listOf(item.notification.id)) }
                    if (isWide) detailKey = item.key
                    else navigator.pushSafe(AccountNotificationDetailScreen(item.notification))
                }
            }
        }

        fun toggleSelection(item: TimelineNotification) {
            if (!item.isSelectable()) return
            selectedKeys = if (item.key in selectedKeys) selectedKeys - item.key else selectedKeys + item.key
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                if (selectionMode) {
                                    AppStrings.ui_arg0_items_selected.format(arg0 = selectedKeys.size.toString())
                                } else {
                                    AppStrings.ui_notification_center
                                },
                            )
                            if (!selectionMode && loggedIn) {
                                Text(
                                    if (accountState.isStreaming) {
                                        AppStrings.ui_notification_stream_connected
                                    } else {
                                        AppStrings.ui_notification_stream_disconnected
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (selectionMode) {
                                selectionMode = false
                                selectedKeys = emptySet()
                            } else navigator.pop()
                        }) {
                            Icon(
                                if (selectionMode) Icons.Default.Close else Icons.AutoMirrored.Default.ArrowBack,
                                contentDescription = AppStrings.ui_close,
                            )
                        }
                    },
                    actions = {
                        if (selectionMode) {
                            TextButton(onClick = {
                                val allKeys = selectableItems.map(TimelineNotification::key).toSet()
                                selectedKeys = if (selectedKeys == allKeys) emptySet() else allKeys
                            }) {
                                Text(if (selectedKeys.size == selectableItems.size) AppStrings.ui_deselect_all else AppStrings.ui_select_all)
                            }
                        } else {
                            if (unreadTotal > 0) {
                                IconButton(onClick = {
                                    scope.launch {
                                        notificationState.markAllAsRead()
                                        if (loggedIn) accountRuntime.markAllLoadedRead()
                                    }
                                }) {
                                    Icon(Icons.Default.DoneAll, AppStrings.ui_notification_loaded_all_read)
                                }
                            }
                            if (selectableItems.isNotEmpty()) {
                                IconButton(onClick = { selectionMode = true }) {
                                    Icon(Icons.Default.Checklist, AppStrings.ui_notification_select)
                                }
                            }
                            if (loggedIn) {
                                IconButton(onClick = { scope.launch { accountRuntime.refresh(reset = true) } }) {
                                    Icon(Icons.Default.Refresh, AppStrings.ui_notification_retry)
                                }
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (selectionMode && selectedItems.isNotEmpty()) {
                    NotificationSelectionBar(
                        selectedItems = selectedItems,
                        onMarkRead = {
                            val localIds = selectedItems.filterIsInstance<TimelineNotification.Local>()
                                .filter { !it.isRead }
                                .map { it.notification.id }
                                .toSet()
                            val accountIds = selectedItems.filterIsInstance<TimelineNotification.Account>()
                                .filter { !it.isRead }
                                .map { it.notification.id }
                            notificationState.markMultipleAsRead(localIds)
                            scope.launch { accountRuntime.markRead(accountIds) }
                            selectedKeys = emptySet()
                            selectionMode = false
                        },
                        onMarkUnread = {
                            notificationState.markMultipleAsUnread(
                                selectedItems.filterIsInstance<TimelineNotification.Local>()
                                    .map { it.notification.id }.toSet(),
                            )
                            selectedKeys = emptySet()
                            selectionMode = false
                        },
                        onDelete = {
                            val local = selectedItems.filterIsInstance<TimelineNotification.Local>()
                            local.forEach { item ->
                                if (RequestNotificationFactory.isPermissionReminderMetadata(item.notification.metadata)) {
                                    StartupPermissionReminderCoordinator.markReminderHandled()
                                }
                            }
                            notificationState.deleteMultiple(local.map { it.notification.id }.toSet())
                            selectedKeys = emptySet()
                            selectionMode = false
                        },
                    )
                }
            },
        ) { padding ->
            Column(Modifier.padding(padding).fillMaxSize()) {
                NotificationSummary(
                    unreadCount = unreadTotal,
                    totalCount = localNotifications.size + if (loggedIn) accountState.items.size else 0,
                )
                NotificationFilters(
                    loggedIn = loggedIn,
                    source = sourceFilter,
                    read = readFilter,
                    onSourceChange = { sourceFilter = it },
                    onReadChange = { readFilter = it },
                )
                if (accountState.errorMessage != null && loggedIn && sourceFilter != NotificationSourceFilter.Device) {
                    AccountNotificationError(
                        message = accountState.errorMessage.orEmpty(),
                        onRetry = { scope.launch { accountRuntime.refresh(reset = true) } },
                    )
                }
                if (isWide) {
                    Row(Modifier.fillMaxSize()) {
                        NotificationTimeline(
                            items = timelineItems,
                            selectedKeys = selectedKeys,
                            selectionMode = selectionMode,
                            selectedDetailKey = detailKey,
                            accountState = accountState,
                            onClick = { if (selectionMode) toggleSelection(it) else openItem(it) },
                            onLongClick = {
                                if (it.isSelectable()) {
                                    selectionMode = true
                                    toggleSelection(it)
                                }
                            },
                            onRequestAction = ::handleRequestAction,
                            onLoadMore = { scope.launch { accountRuntime.loadMore() } },
                            modifier = Modifier.width(380.dp).fillMaxHeight(),
                        )
                        VerticalDivider()
                        NotificationDetailPane(
                            item = detailItem,
                            mainState = mainState,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                } else {
                    NotificationTimeline(
                        items = timelineItems,
                        selectedKeys = selectedKeys,
                        selectionMode = selectionMode,
                        selectedDetailKey = null,
                        accountState = accountState,
                        onClick = { if (selectionMode) toggleSelection(it) else openItem(it) },
                        onLongClick = {
                            if (it.isSelectable()) {
                                selectionMode = true
                                toggleSelection(it)
                            }
                        },
                        onRequestAction = ::handleRequestAction,
                        onLoadMore = { scope.launch { accountRuntime.loadMore() } },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        pendingShareAutoApprove?.let { request ->
            DeviceShareSavePathDialog(
                onConfirm = { savePath ->
                    scope.launch {
                        handleDeviceShareRequest(
                            request.socketDevice,
                            DeviceShareRequestAction.AutoSave,
                            database,
                            deviceState,
                            savePath,
                        )
                        pendingShareAutoApprove = null
                    }
                },
                onCancel = { pendingShareAutoApprove = null },
                onDismissRequest = {},
            )
        }

        pendingRoleRequest?.let { request ->
            val roleOptions = buildDeviceRoleOptionsUiState(roleState.roles)
            var selectedRoleId by remember(request.socketDevice.id) { mutableStateOf<Long?>(null) }
            DeviceRoleSelectionDialog(
                prompt = AppStrings.dialog_choose_device_role.format(deviceName = request.socketDevice.name),
                roleOptions = roleOptions,
                selectedRoleId = selectedRoleId,
                onRoleSelect = { selectedRoleId = it },
                onConfirm = {
                    val roleId = selectedRoleId ?: return@DeviceRoleSelectionDialog
                    scope.launch {
                        handleDeviceConnectRequest(
                            request.socketDevice,
                            request.connectionType,
                            database,
                            deviceState,
                            roleId,
                        )
                        pendingRoleRequest = null
                    }
                },
                onCancel = { pendingRoleRequest = null },
                onDismissRequest = {},
            )
        }
    }
}

private fun NotificationReadFilter.toAccountStatus(): UserNotificationStatus? = when (this) {
    NotificationReadFilter.All -> null
    NotificationReadFilter.Unread -> UserNotificationStatus.Unread
    NotificationReadFilter.Read -> UserNotificationStatus.Read
}

private fun NotificationReadFilter.matches(isRead: Boolean): Boolean = when (this) {
    NotificationReadFilter.All -> true
    NotificationReadFilter.Unread -> !isRead
    NotificationReadFilter.Read -> isRead
}

private fun TimelineNotification.isSelectable(): Boolean = when (this) {
    is TimelineNotification.Local -> notification.toRequestInfo() == null
    is TimelineNotification.Account -> !isRead
}

@Composable
private fun NotificationSummary(unreadCount: Int, totalCount: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Default.Notifications, contentDescription = null)
            Column(Modifier.weight(1f)) {
                Text(AppStrings.ui_notification_center, style = MaterialTheme.typography.titleMedium)
                Text(
                    AppStrings.ui_unread_arg0.format(arg0 = unreadCount.toString()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Text(
                totalCount.toString(),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun NotificationFilters(
    loggedIn: Boolean,
    source: NotificationSourceFilter,
    read: NotificationReadFilter,
    onSourceChange: (NotificationSourceFilter) -> Unit,
    onReadChange: (NotificationReadFilter) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (loggedIn) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceChip(NotificationSourceFilter.All, AppStrings.ui_all, source, onSourceChange)
                SourceChip(NotificationSourceFilter.Device, AppStrings.ui_notification_source_device, source, onSourceChange)
                SourceChip(NotificationSourceFilter.Account, AppStrings.ui_notification_source_account, source, onSourceChange)
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ReadChip(NotificationReadFilter.All, AppStrings.ui_all, read, onReadChange)
            ReadChip(NotificationReadFilter.Unread, AppStrings.ui_notification_filter_unread, read, onReadChange)
            ReadChip(NotificationReadFilter.Read, AppStrings.ui_notification_filter_read, read, onReadChange)
        }
    }
}

@Composable
private fun SourceChip(
    value: NotificationSourceFilter,
    label: String,
    selected: NotificationSourceFilter,
    onChange: (NotificationSourceFilter) -> Unit,
) {
    FilterChip(selected = value == selected, onClick = { onChange(value) }, label = { Text(label) })
}

@Composable
private fun ReadChip(
    value: NotificationReadFilter,
    label: String,
    selected: NotificationReadFilter,
    onChange: (NotificationReadFilter) -> Unit,
) {
    FilterChip(selected = value == selected, onClick = { onChange(value) }, label = { Text(label) })
}

@Composable
private fun AccountNotificationError(message: String, onRetry: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Default.ErrorOutline, contentDescription = null)
            Text(message.ifBlank { AppStrings.ui_notification_account_unavailable }, Modifier.weight(1f))
            TextButton(onClick = onRetry) { Text(AppStrings.ui_notification_retry) }
        }
    }
}

@Composable
private fun NotificationTimeline(
    items: List<TimelineNotification>,
    selectedKeys: Set<UnifiedNotificationKey>,
    selectionMode: Boolean,
    selectedDetailKey: UnifiedNotificationKey?,
    accountState: com.folderspan.pro.domain.model.UserNotificationSnapshot,
    onClick: (TimelineNotification) -> Unit,
    onLongClick: (TimelineNotification) -> Unit,
    onRequestAction: (RequestNotificationInfo, RequestAction) -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(listState, accountState.hasMore, items.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { lastVisible ->
                if (accountState.hasMore && lastVisible >= items.lastIndex - 5) onLoadMore()
            }
    }
    if (items.isEmpty() && !accountState.isRefreshing) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    Icons.Default.Notifications,
                    contentDescription = null,
                    modifier = Modifier.size(56.dp),
                    tint = MaterialTheme.colorScheme.outline,
                )
                Text(AppStrings.ui_no_notification_yet, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(items, key = { it.key.toString() }) { item ->
            TimelineNotificationRow(
                item = item,
                selected = item.key in selectedKeys,
                detailSelected = item.key == selectedDetailKey,
                selectionMode = selectionMode,
                onClick = { onClick(item) },
                onLongClick = { onLongClick(item) },
                onRequestAction = onRequestAction,
            )
        }
        if (accountState.isLoadingMore || accountState.isRefreshing) {
            item("loading") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TimelineNotificationRow(
    item: TimelineNotification,
    selected: Boolean,
    detailSelected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRequestAction: (RequestNotificationInfo, RequestAction) -> Unit,
) {
    val container = when {
        selected -> MaterialTheme.colorScheme.primaryContainer
        detailSelected -> MaterialTheme.colorScheme.secondaryContainer
        !item.isRead -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val requestInfo = (item as? TimelineNotification.Local)?.notification?.toRequestInfo()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected || detailSelected }
            .combinedClickableWithContextClick(onClick = onClick, onLongClick = onLongClick),
        colors = CardDefaults.cardColors(containerColor = container),
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                if (selectionMode && item.isSelectable()) {
                    Checkbox(checked = selected, onCheckedChange = { onClick() })
                } else {
                    NotificationSourceIcon(item)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            item.title,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (item.isRead) FontWeight.Medium else FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!item.isRead) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                        }
                    }
                    Text(
                        item.body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (item is TimelineNotification.Account) {
                                AppStrings.ui_notification_account_label
                            } else {
                                AppStrings.ui_notification_device_label
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            item.timestamp.timestampToAdaptiveDateTime(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (!selectionMode && requestInfo != null) {
                RequestActionRow(requestInfo, onRequestAction, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun NotificationSourceIcon(item: TimelineNotification) {
    val (icon, tint) = when (item) {
        is TimelineNotification.Local -> item.notification.getIcon() to MaterialTheme.colorScheme.primary
        is TimelineNotification.Account -> accountIcon(item.notification.type) to accountIconColor(item.notification.type)
    }
    Surface(Modifier.size(42.dp), shape = CircleShape, color = tint.copy(alpha = 0.12f)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
    }
}

private fun accountIcon(type: String): ImageVector = when (type.lowercase()) {
    "support_case" -> Icons.Default.SupportAgent
    "system" -> Icons.Default.WarningAmber
    "error" -> Icons.Default.ErrorOutline
    else -> Icons.Default.AccountCircle
}

@Composable
private fun accountIconColor(type: String): Color = when (type.lowercase()) {
    "system" -> MaterialTheme.colorScheme.tertiary
    "error" -> MaterialTheme.colorScheme.error
    "support_case" -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.primary
}

@Composable
private fun NotificationDetailPane(
    item: TimelineNotification?,
    mainState: MainState,
    modifier: Modifier = Modifier,
) {
    if (item == null) {
        Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(48.dp))
                Text(AppStrings.ui_notification_detail_placeholder, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    Column(
        modifier.padding(24.dp).widthIn(max = 760.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        NotificationSourceIcon(item)
        Text(item.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(
            item.timestamp.timestampToAdaptiveDateTime(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()
        Text(item.body, style = MaterialTheme.typography.bodyLarge)
        val account = (item as? TimelineNotification.Account)?.notification
        if (account?.link.isActionableNotificationLink()) {
            Button(onClick = { openAccountNotification(mainState, account) }) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(AppStrings.ui_notification_related_content)
            }
        }
    }
}

@Composable
private fun NotificationSelectionBar(
    selectedItems: List<TimelineNotification>,
    onMarkRead: () -> Unit,
    onMarkUnread: () -> Unit,
    onDelete: () -> Unit,
) {
    val allLocal = selectedItems.all { it is TimelineNotification.Local }
    BottomAppBar {
        if (selectedItems.any { !it.isRead }) {
            TextButton(onClick = onMarkRead) {
                Icon(Icons.Default.Done, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(AppStrings.ui_mark_read)
            }
        }
        if (allLocal && selectedItems.any(TimelineNotification::isRead)) {
            TextButton(onClick = onMarkUnread) {
                Icon(Icons.Default.Markunread, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(AppStrings.ui_mark_unread)
            }
        }
        Spacer(Modifier.weight(1f))
        if (allLocal) {
            TextButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(6.dp))
                Text(AppStrings.ui_delete, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private class AccountNotificationDetailScreen(
    private val notification: AccountNotification,
) : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val runtime = koinInject<UserNotificationRuntime>()
        val mainState = koinInject<MainState>()
        LaunchedEffect(notification.id) {
            if (notification.status == UserNotificationStatus.Unread) runtime.markRead(listOf(notification.id))
        }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(AppStrings.ui_notification_details) },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = AppStrings.ui_close)
                        }
                    },
                )
            },
        ) { padding ->
            NotificationDetailPane(
                TimelineNotification.Account(notification),
                mainState,
                Modifier.padding(padding).fillMaxSize(),
            )
        }
    }
}

private fun String?.isActionableNotificationLink(): Boolean {
    val value = this?.trim().orEmpty()
    return value.startsWith("https://", true) ||
        value.startsWith("http://", true) ||
        value.startsWith("/support/reports/")
}
